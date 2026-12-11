/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.function;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.core.InfiniteCentroids;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.eventbus.EventBus;
import org.binclass.algorithms.events.AbstractEvent;
import org.binclass.algorithms.events.FunctionCompleted;
import org.binclass.algorithms.events.FunctionError;
import org.binclass.algorithms.events.FunctionProgress;
import org.binclass.algorithms.info.InfoFunctions;
import org.binclass.algorithms.info.InfoFunctions.FunctionResult;
import org.binclass.algorithms.io.CentroidReader;
import org.binclass.algorithms.io.FormatParser;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.UploadedDataLoader;

/**
 * UI-free view model for the Function Plot display. Hosts all state as
 * {@link ValueSignal}s, scores the uploaded centroid records against the
 * vectors on a single-threaded virtual-thread executor and implements
 * {@link EventBus.EventBusListener} so it can react to the progress and
 * completion events the run posts.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §13: the view binds
 * its components to these signals once and forwards user actions as commands;
 * updating a signal here rebuilds the bound component automatically. No Vaadin
 * component is referenced inside, so it stays unit-testable in plain JUnit 6.
 * </p>
 */
@NullMarked
public final class FunctionViewModel implements EventBus.EventBusListener {

    /** Display name used for all events posted by this view model. */
    private static final String DISPLAY = "function";

    /**
     * Result of parsing the three buffered files against the shared header.
     * Carries the data vectors and every centroid record on success, or a
     * human-readable error message so callers can react to parse failures
     * without catching exceptions — mirrors {@code IdentifyViewModel}'s parse
     * state.
     */
    private static final class ParseState {
        final @Nullable VectorSet vectors;
        final @Nullable List<InfiniteCentroids> records;
        final String error;

        ParseState(@Nullable VectorSet vectors,
                @Nullable List<InfiniteCentroids> records,
                @Nullable String error) {
            this.vectors = vectors;
            this.records = records;
            this.error = error == null ? "" : error;
        }

        static ParseState failure(String message) {
            return new ParseState(null, null, message);
        }
    }

    /** Buffered uploads for the header, data and centroid log files. */
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();

    /** Upload validation state for the three-file function set. */
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid = new ValueSignal<>(
            new MultiFileMemoryBuffer.UploadValidation(false, ""));

    /** The {@code -w} class-weights checkbox; false by default. */
    private final ValueSignal<Boolean> classWeights = new ValueSignal<>(false);

    /**
     * The {@code -f} distance type bound two-way to the select; defaults to the
     * CLI's {@code DT_L1_CL} hybrid (code 5).
     */
    private final ValueSignal<FunctionDistanceType> distanceType = new ValueSignal<>(
            FunctionDistanceType.CODELENGTH_L1_HYBRID);

    /** Whether a function computation is currently running. */
    private final ValueSignal<Boolean> running = new ValueSignal<>(false);

    /** Fraction of centroid records scored so far, in {@code [0, 1]}. */
    private final ValueSignal<Double> progress = new ValueSignal<>(0.0);

    /** Human-readable status text for the running state. */
    private final ValueSignal<String> statusText = new ValueSignal<>("");

    /**
     * Parse error from the last parse, shown as a notification when non-empty.
     */
    private final ValueSignal<String> parseError = new ValueSignal<>("");

    /** Structured FUNCTION curve rows from the most recent run. */
    private final ValueSignal<FunctionResult> result = new ValueSignal<>(null);

    /**
     * Whether the current computation has finished or been cancelled, so late
     * events are ignored. Volatile because the worker thread and the event bus
     * consumer read it while the UI thread writes it in {@link #cancel()}.
     */
    private volatile boolean finished;

    @SuppressWarnings("null")
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().factory());

    /**
     * The in-flight computation as a plain executor {@link Future}, so
     * {@link #cancel()} can interrupt the worker thread. A
     * {@code CompletableFuture} created with {@code supplyAsync} cannot be used
     * here: {@code
     * cancel(true)} on it ignores {@code mayInterruptIfRunning}.
     */
    @Nullable
    private Future<?> task;

    /**
     * Returns the buffer that holds the uploaded header, data and centroid
     * files.
     */
    public MultiFileMemoryBuffer memoryBuffer() {
        return memoryBuffer;
    }

    /**
     * Returns the signal holding upload validation for the three-file function
     * set, updated by the view after every file finishes uploading.
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /** Returns the signal bound to the {@code -w} class-weights checkbox. */
    public ValueSignal<Boolean> classWeights() {
        return classWeights;
    }

    /** Returns the signal bound to the {@code -f} distance-type select. */
    public ValueSignal<FunctionDistanceType> distanceType() {
        return distanceType;
    }

    /** Returns the signal tracking whether a computation is running. */
    public ValueSignal<Boolean> running() {
        return running;
    }

    /** Returns the signal tracking progress as a fraction in {@code [0, 1]}. */
    public ValueSignal<Double> progress() {
        return progress;
    }

    /** Returns the signal holding human-readable status text. */
    public ValueSignal<String> statusText() {
        return statusText;
    }

    /** Returns the signal holding the last parse error, empty when none. */
    public ValueSignal<String> parseError() {
        return parseError;
    }

    /**
     * Returns the signal holding the structured FUNCTION curve rows from the
     * most recent run, or {@code null} before the first successful run.
     */
    public ValueSignal<FunctionResult> result() {
        return result;
    }

    /**
     * Re-validates the buffered upload set. Called by the view after every file
     * finishes uploading: it updates the {@code uploadValid} signal, which
     * gates the Run button.
     */
    public void refreshUpload() {
        uploadValid.set(memoryBuffer.validateFunction());
    }

    /**
     * Derives whether a computation can start: three valid files are uploaded,
     * everything parses against the shared header and no run is currently in
     * flight. Bound to the Run button's enabled state by the view.
     */
    public Signal<Boolean> canRun() {
        return Signal.computed(() -> runBlockReason().isEmpty());
    }

    /**
     * Returns the reason a computation cannot start yet — an empty string when
     * {@link #canRun()} is true. The view surfaces it as the Run button
     * tooltip.
     */
    public Signal<String> canRunReason() {
        return Signal.computed(this::runBlockReason);
    }

    /**
     * Shared run-gate evaluation behind {@link #canRun()} and
     * {@link #canRunReason()}. Tracked reads make the computation re-evaluate
     * when the upload or the form changes.
     */
    private String runBlockReason() {
        MultiFileMemoryBuffer.UploadValidation validation = uploadValid.get();
        if (!validation.valid()) {
            return validation.reason().isBlank()
                    ? "Upload your .centroids, .header and .data files."
                    : validation.reason();
        }
        if (running.get()) {
            return "A computation is already running.";
        }
        ParseState state = tryParse();
        return state.error;
    }

    /**
     * Derives whether the CSV download is enabled: a result exists and no
     * computation is running.
     */
    public Signal<Boolean> canDownload() {
        return Signal.computed(() -> result.get() != null && !running.get());
    }

    /**
     * Parses the buffered files and runs the function computation on the
     * single-threaded executor, posting {@link FunctionProgress} events while
     * records are scored and a {@link FunctionCompleted} or
     * {@link FunctionError} event on completion — the same event-driven flow
     * the classifier displays use. A parse failure records its reason in
     * {@code parseError} for the view to surface and leaves prior state
     * untouched.
     */
    @SuppressWarnings("null")
    public void run() {
        ParseState state = tryParse();
        if (!state.error.isEmpty()) {
            parseError.set(state.error);
            return;
        }
        List<InfiniteCentroids> records = state.records;
        VectorSet vectors = state.vectors;
        if (records == null || vectors == null || records.isEmpty()) {
            parseError.set("The uploaded files did not parse.");
            return;
        }
        parseError.set("");

        int distanceCode = distanceType.peek().code();
        boolean weights = classWeights.peek();
        int total = records.size();

        finished = false;
        running.set(true);
        progress.set(0.0);
        statusText.set("Computing functions for " + total
                + " centroid record(s)…");

        AtomicInteger scored = new AtomicInteger();
        // Submit as a plain Future so cancel() can interrupt the worker
        // thread: the scoring loop checks
        // Thread.currentThread().isInterrupted() and stops early, which a
        // CompletableFuture.cancel(true) never achieves.
        task = executor.submit(() -> {
            try {
                FunctionResult computed = InfoFunctions
                        .calculateFunctionValues(records, vectors,
                                distanceCode, weights,
                                _ -> EventBus.get().post(
                                        new FunctionProgress(DISPLAY,
                                                scored.incrementAndGet(),
                                                total)));
                if (!finished) {
                    EventBus.get().post(
                            new FunctionCompleted(DISPLAY, computed));
                }
                return computed;
            } catch (RuntimeException failure) {
                if (!finished) {
                    EventBus.get().post(new FunctionError(DISPLAY,
                            failure.getMessage()));
                }
                return null;
            } finally {
                running.set(false);
                progress.set(1.0);
            }
        });
    }

    /**
     * Registers this view model as an event-bus listener. Called by the view on
     * attach.
     */
    public void register() {
        EventBus.get().registerEventBusListener(this);
    }

    /** Unregisters the listener. Called by the view on detach. */
    public void unregister() {
        EventBus.get().unregisterEventBusListener(this);
    }

    @Override
    public void eventFired(AbstractEvent event) {
        if (finished) {
            return;
        }
        if (event instanceof FunctionProgress(String display, int scored, int total)) {
            if (DISPLAY.equals(display)) {
                progress.set(total > 0 ? (double) scored / total : 1.0);
                statusText.set("Scored " + scored + " of " + total
                        + " centroid record(s)…");
            }
        } else if (event instanceof FunctionCompleted(String display, FunctionResult completed)) {
            if (DISPLAY.equals(display)) {
                result.set(completed);
                statusText.set("Computation complete.");
                finished = true;
            }
        } else if (event instanceof FunctionError(String display, String message)) {
            if (DISPLAY.equals(display)) {
                statusText.set("Computation failed: " + message);
                finished = true;
            }
        }
    }

    /**
     * Produces the CSV bytes for the download control. Returns the empty array
     * when no result exists yet, so the anchor stays safe to click.
     */
    public byte[] csvBytes() {
        FunctionResult current = result.peek();
        return current == null ? new byte[0]
                : FunctionViewTranslator.toCsvBytes(current);
    }

    /**
     * Produces the CSV bytes for the download control using the given locale's
     * decimal and list separators, so the file matches the end user's
     * spreadsheet conventions regardless of the server JVM's default locale.
     * Returns the empty array when no result exists yet.
     */
    public byte[] csvBytes(Locale locale) {
        FunctionResult current = result.peek();
        return current == null ? new byte[0]
                : FunctionViewTranslator.toCsvBytes(current, locale);
    }

    /**
     * Cancels the in-flight computation and resets the running state. Called by
     * the view's onDetach.
     */
    public void cancel() {
        finished = true;
        if (task != null) {
            task.cancel(true);
            task = null;
        }
        running.set(false);
    }

    /**
     * Clears the buffered uploads, form fields and result so a fresh run can
     * start from an empty state. Called by the view's New search action.
     */
    @SuppressWarnings("null")
    public void reset() {
        memoryBuffer.clear();
        uploadValid.set(new MultiFileMemoryBuffer.UploadValidation(false, ""));
        classWeights.set(false);
        distanceType.set(FunctionDistanceType.CODELENGTH_L1_HYBRID);
        running.set(false);
        progress.set(0.0);
        statusText.set("");
        parseError.set("");
        result.update(_ -> null);
        finished = false;
    }

    /**
     * Parses the buffered header, data lines and centroid log content against
     * each other. Returns a {@link ParseState} carrying the parsed
     * {@link VectorSet} and every centroid record on success, or a
     * human-readable error message — mirrors {@code IdentifyViewModel}'s
     * three-file parse so the same failure feedback applies.
     */
    private ParseState tryParse() {
        String headerText = memoryBuffer.getHeader();
        if (headerText.isBlank()) {
            return ParseState.failure("No header uploaded.");
        }
        FormatParser.Header header;
        try {
            header = FormatParser.parseHeader(headerText);
        } catch (RuntimeException e) {
            return ParseState.failure(
                    "Header failed to parse: " + e.getMessage());
        }

        int length = header.getLength();

        List<String> lines = memoryBuffer.getDataLines();
        VectorSet vectors;
        try {
            vectors = UploadedDataLoader.load(headerText, lines);
        } catch (RuntimeException _) {
            return ParseState.failure(
                    "data file does not parse with the shared header.");
        }
        if (vectors.size() < 1) {
            return ParseState.failure("The data file yielded no vectors.");
        }

        String centroidText = memoryBuffer.getContent(".centroids.log");
        if (centroidText.isBlank()) {
            centroidText = memoryBuffer.getContent(".centroids");
        }
        if (centroidText.isBlank()) {
            return ParseState.failure("No centroid log uploaded.");
        }
        List<InfiniteCentroids> records;
        try {
            records = CentroidReader.loadAllFromContent(centroidText);
        } catch (IOException | RuntimeException e) {
            return ParseState.failure(
                    "centroid log failed to parse: " + e.getMessage());
        }
        if (records.isEmpty()) {
            return ParseState.failure(
                    "The centroid log holds no centroid sets.");
        }

        for (InfiniteCentroids candidate : records) {
            int declared = candidate.size();
            int centroidLength = candidate.get(0).getLength();
            if (declared < 1) {
                return ParseState.failure(
                        "a centroid record declares no clusters.");
            }
            if (length > 0 && centroidLength > 0 && centroidLength != length) {
                return ParseState.failure("centroid set declares length "
                        + centroidLength + " but header declares " + length);
            }
        }
        return new ParseState(vectors, records, "");
    }
}
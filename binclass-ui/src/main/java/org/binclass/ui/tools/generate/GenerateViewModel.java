/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.generate;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.jsoup.Jsoup;
import org.binclass.algorithms.core.BinaryVector;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.generate.DataGenerator;
import org.binclass.algorithms.io.FormatParser;
import org.binclass.algorithms.io.VectorWriter;
import org.binclass.ui.MultiFileMemoryBuffer;
import org.binclass.ui.UploadedDataLoader;

/**
 * UI-free view model for the Data Generator display. Hosts all state as
 * {@link ValueSignal}s and runs the fast, synchronous {@link DataGenerator}
 * methods on the UI thread — no EventBus wiring or background executor is
 * needed because generating vectors from a small reference set completes
 * inline, mirroring {@code CentroidViewModel} (§11.5) and
 * {@code CompareViewModel} (§12.6).
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRID.md} §14.5: the view
 * binds its components to these signals once and forwards user actions as
 * commands; updating a signal here rebuilds the bound component automatically.
 * No Vaadin component is referenced inside, so it stays unit-testable in plain
 * JUnit 6.
 * </p>
 */
@NullMarked
public final class GenerateViewModel {

    /**
     * Result of parsing the buffered header/data pair against each other.
     * Carries the reference set on success or an empty error message describes
     * the failure so callers can react without catching exceptions.
     */
    private static final class ParseState {
        final @Nullable VectorSet reference;
        final String error;

        ParseState(@Nullable VectorSet reference, @Nullable String error) {
            this.reference = reference;
            this.error = error == null ? "" : error;
        }
    }

    /** Buffered uploads for the reference header and data files. */
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();

    /**
     * Upload validation state for the two-file set, updated by the view after
     * every file finishes uploading.
     */
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid = new ValueSignal<>(
            new MultiFileMemoryBuffer.UploadValidation(false, ""));

    /**
     * Vector count to generate ({@code -v}); starts at 0 (invalid) so the Run
     * button stays disabled until the user enters a value in
     * {@code [1, 10000]}.
     */
    private final ValueSignal<Integer> vecsToGen = new ValueSignal<>(0);

    /** Unique-vectors flag ({@code -u}) bound two-way to the checkbox. */
    private final ValueSignal<Boolean> uniqueVectors = new ValueSignal<>(
            false);

    /** Generator type ({@code -G}) bound two-way to the radio button group. */
    private final ValueSignal<Integer> dataGenType = new ValueSignal<>(
            GenerateParametersForm.GENERATOR_RAND);

    /**
     * Generated vector set, set synchronously by {@link #run()} or {@code null}
     * when no run has succeeded yet.
     */
    private final ValueSignal<VectorSet> result = new ValueSignal<>(null);

    /**
     * JSoup-sanitized summary line ("Generator: … — Generated … vectors of
     * length …"), set by {@link #run()} and empty when no run has succeeded
     * yet.
     */
    private final ValueSignal<String> summary = new ValueSignal<>("");

    /**
     * Parse error from the last run, shown as a notification when non-empty.
     */
    private final ValueSignal<String> parseError = new ValueSignal<>("");

    /** Returns the signal holding upload validation for the two-file set. */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /** Returns the signal bound to the {@code -v} vector-count field. */
    public ValueSignal<Integer> vecsToGen() {
        return vecsToGen;
    }

    /** Returns the signal bound to the {@code -u} unique-vectors checkbox. */
    public ValueSignal<Boolean> uniqueVectors() {
        return uniqueVectors;
    }

    /** Returns the signal bound to the {@code -G} generator radio group. */
    public ValueSignal<Integer> dataGenType() {
        return dataGenType;
    }

    /**
     * Returns the signal holding the generated vector set, or {@code null} when
     * no run has succeeded yet.
     */
    public ValueSignal<VectorSet> result() {
        return result;
    }

    /**
     * Returns the signal holding the sanitized summary line, empty when no run
     * has succeeded yet.
     */
    public ValueSignal<String> summary() {
        return summary;
    }

    /** Returns the signal holding the last parse error, empty when none. */
    public ValueSignal<String> parseError() {
        return parseError;
    }

    /**
     * Returns the buffer that holds the uploaded reference header and data
     * files.
     */
    public MultiFileMemoryBuffer memoryBuffer() {
        return memoryBuffer;
    }

    /**
     * Builds the current form snapshot from the bound parameter signals.
     */
    public Signal<GenerateParametersForm> parameters() {
        return Signal.computed(() -> new GenerateParametersForm(
                vecsToGen.get(), uniqueVectors.get(), dataGenType.get()));
    }

    /**
     * Derives whether generation can run: the two-file upload validates, the
     * form is valid ({@link GenerateParametersForm#isValid()}) and the
     * reference set parses with at least one vector. Bound to the Run button's
     * enabled state by the view.
     */
    public Signal<Boolean> canRun() {
        return Signal.computed(() -> runBlockReason().isEmpty());
    }

    /**
     * Returns the reason generation cannot run yet — an empty string when
     * {@link #canRun()} is true. The view surfaces it as the Run button tooltip
     * so the user learns why Run is disabled (missing files, invalid count,
     * empty reference set, …).
     */
    public Signal<String> canRunReason() {
        return Signal.computed(this::runBlockReason);
    }

    /**
     * Shared run-gate evaluation behind {@link #canRun()} and
     * {@link #canRunReason()}. Reads the buffer contents directly, so it must
     * only be invoked from inside a signal computation or outside a reactive
     * context, never while a signal effect is rebuilding the UI tree.
     *
     * @return an empty string when the run can proceed, otherwise a
     *         human-readable reason
     */
    private String runBlockReason() {
        // Tracked reads: this method runs inside Signal.computed for
        // canRun()/canRunReason(), so uploading or editing any field must
        // invalidate the cached computation.
        MultiFileMemoryBuffer.UploadValidation validation = uploadValid.get();
        if (!validation.valid()) {
            return validation.reason().isBlank()
                    ? "Upload your .data and .header files."
                    : validation.reason();
        }
        GenerateParametersForm form = parameters().get();
        if (!form.isValid()) {
            return "Enter a vector count between "
                    + GenerateParametersForm.MIN_VECS + " and "
                    + GenerateParametersForm.MAX_VECS
                    + " and pick a generator type (RAND, MARKOV or BERN).";
        }
        ParseState state = tryParse();
        if (!state.error.isEmpty()) {
            return state.error;
        }
        return "";
    }

    /**
     * Derives whether the generated-data download is enabled: a result exists.
     */
    public Signal<Boolean> canDownload() {
        return Signal.computed(() -> result.get() != null);
    }

    /**
     * Parses the buffered header/data pair, generates the requested synthetic
     * vectors with the chosen generator and {@code -u} flag, and updates the
     * {@link #result()} and {@link #summary()} signals. A parse failure records
     * its reason in {@link #parseError()} for the view to surface as a
     * notification.
     */
    public void run() {
        ParseState state = tryParse();
        if (!state.error.isEmpty()) {
            parseError.set(state.error);
            return;
        }
        parseError.set("");
        VectorSet reference = state.reference;
        if (reference == null) {
            // tryParse() never returns a null reference alongside a blank
            // error, but the guard keeps run() total.
            return;
        }
        GenerateParametersForm form = Signal.untracked(() -> parameters()
                .get());

        VectorSet generated;
        switch (form.dataGenType()) {
        case GenerateParametersForm.GENERATOR_MARKOV:
            generated = DataGenerator.markovGen(reference,
                    form.vecsToGen(), form.uniqueVectors());
            break;
        case GenerateParametersForm.GENERATOR_BERN:
            // Mirror the CLI: wrap the reference set in a single-cluster
            // Partition(1) for Bernoulli generation (§14.3).
            generated = DataGenerator.bernoulliGen(singleCluster(reference),
                    form.vecsToGen(), form.uniqueVectors());
            break;
        default:
            generated = DataGenerator.vectorGen(reference,
                    form.vecsToGen(), form.uniqueVectors());
            break;
        }

        int length = !generated.isEmpty() ? generated.getVectorLength()
                : reference.getVectorLength();
        String text = "Generator: " + form.generatorName()
                + " \u2014 Generated " + generated.size()
                + " vectors of length " + length;
        // JSoup-sanitized (Agents.md, §18.3) so any markup carried by the
        // formatted text is stripped before rendering.
        summary.set(Jsoup.parseBodyFragment(text).body().text());
        result.set(generated);
    }

    /**
     * Produces the bytes for the generated-data download control: the full file
     * text rendered in memory with {@link VectorWriter#writeAligned} against
     * the uploaded reference header and encoded as UTF-8, so every row carries
     * the name and id columns and the bit strip aligned exactly like the input
     * data file (§14.6). Returns the empty array when no result exists yet, so
     * the anchor stays safe to click.
     */
    public byte[] generatedBytes() {
        VectorSet current = result.peek();
        if (current == null) {
            return new byte[0];
        }
        BinaryVector[] vectors = current.toArray(new BinaryVector[0]);
        return VectorWriter.writeAligned(vectors, headerForOutput())
                .getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Returns the format header the generated rows must align with. The
     * uploaded reference header declares the column offsets (id/name/vector),
     * so generated data stays usable as input elsewhere with the same header.
     * Falls back to the C default offsets (id at 15, vector at 23) when the
     * buffer holds no parsable header — the same fallback
     * {@link UploadedDataLoader} applies when reading.
     *
     * @return the parsed header, never {@code null}
     */
    private FormatParser.Header headerForOutput() {
        try {
            return FormatParser.parseHeader(memoryBuffer.getHeader());
        } catch (RuntimeException e) {
            return new FormatParser.Header(-1, -1, null, 23, 15, 0);
        }
    }

    /**
     * Wraps the reference vectors in a single-cluster {@code Partition(1)},
     * exactly as the CLI {@code GenerateCommand} does for Bernoulli generation.
     */
    private static Partition singleCluster(VectorSet reference) {
        Partition partition = new Partition(1);
        for (BinaryVector bv : reference) {
            partition.getElements(1).add(bv);
        }
        return partition;
    }

    /**
     * Parses the buffered header and data lines against each other with the
     * shared in-memory loader. Returns a {@link ParseState} carrying the
     * reference set on success or a human-readable error message describing why
     * parsing failed, so callers can react without catching exceptions.
     */
    private ParseState tryParse() {
        String headerText = memoryBuffer.getHeader();
        List<String> dataLines = memoryBuffer.getDataLines();
        VectorSet reference;
        try {
            reference = UploadedDataLoader.load(headerText, dataLines);
        } catch (RuntimeException e) {
            return new ParseState(null,
                    "Reference data failed to parse: " + e.getMessage());
        }
        if (reference.size() < 1) {
            return new ParseState(null,
                    "The reference data file has no vectors.");
        }
        return new ParseState(reference, "");
    }

    /**
     * Clears the buffered uploads, form fields and result so a fresh generation
     * can start from an empty state.
     */
    public void reset() {
        memoryBuffer.clear();
        vecsToGen.set(0);
        uniqueVectors.set(false);
        dataGenType.set(GenerateParametersForm.GENERATOR_RAND);
        result.set(null);
        summary.set("");
        parseError.set("");
        uploadValid.set(new MultiFileMemoryBuffer.UploadValidation(false, ""));
    }
}
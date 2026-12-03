/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.compare;

import com.vaadin.flow.signals.Signal;
import com.vaadin.flow.signals.local.ValueSignal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.binclass.algorithms.compare.ComparisonResult;
import org.binclass.algorithms.compare.PartitionComparator;
import org.binclass.algorithms.core.Partition;
import org.binclass.algorithms.core.VectorSet;
import org.binclass.algorithms.io.FormatParser;
import org.binclass.algorithms.io.PartitionReader;
import org.binclass.ui.MultiFileMemoryBuffer;

/**
 * UI-free view model for the Compare Partitions display. Hosts all state as
 * {@link ValueSignal}s and runs the fast, synchronous
 * {@link PartitionComparator#comparePartitions} on the UI thread — no
 * {@link com.vaadin.flow.events.EventBus} wiring or background executor is
 * needed because comparing two partitions is quick enough to complete inline.
 * <p>
 * Follows the MVVM pattern from {@code docs/WebUI.PRD.md} §12.6: the view binds
 * its components to these signals once and forwards user actions as commands;
 * updating a signal here rebuilds the bound component automatically. No Vaadin
 * component is referenced inside, so it stays unit-testable in plain JUnit 6.
 * </p>
 */
@NullMarked
public final class CompareViewModel {

    /**
     * Result of parsing both buffered partitions against the shared header.
     * Carries the two partitions on success or a human-readable error message
     * (empty when {@code partition1} and {@code partition2} are non-null) so
     * callers can react to parse failures without catching exceptions.
     */
    private static final class ParseState {
        final Partition partition1;
        final Partition partition2;
        final String error;

        ParseState(@Nullable Partition p1, @Nullable Partition p2,
                @Nullable String error) {
            this.partition1 = p1;
            this.partition2 = p2;
            this.error = error == null ? "" : error;
        }
    }

    /** Buffered uploads for the two partitions and their shared header. */
    private final MultiFileMemoryBuffer memoryBuffer = new MultiFileMemoryBuffer();

    /** Upload validation state for the three-file compare set. */
    private final ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid = new ValueSignal<>(
            new MultiFileMemoryBuffer.UploadValidation(false, ""));

    /**
     * Print mode bound two-way to the {@code -V} select (1=nearness,
     * 2=totalfreq, 3=partition).
     */
    private final ValueSignal<Integer> printMode = new ValueSignal<>(1);

    /** Exact-match flag bound two-way to the {@code -M} checkbox. */
    private final ValueSignal<Boolean> exactMatches = new ValueSignal<>(false);

    /**
     * Result of the most recent comparison, set synchronously by
     * {@link #run()}.
     */
    private final ValueSignal<ComparisonResult> result = new ValueSignal<>(
            null);

    /**
     * Parse error from the last parse, shown as a notification when non-empty.
     */
    private final ValueSignal<String> parseError = new ValueSignal<>("");

    /**
     * The most recently parsed partition 1, kept so the view can feed it to the
     * matrix for tooltips.
     */
    @Nullable
    private Partition partition1;

    /**
     * The most recently parsed partition 2, kept so the view can feed it to the
     * matrix for tooltips.
     */
    @Nullable
    private Partition partition2;

    /**
     * Returns the signal holding upload validation for the three-file compare
     * set, updated by the view after every file finishes uploading.
     */
    public ValueSignal<MultiFileMemoryBuffer.UploadValidation> uploadValid() {
        return uploadValid;
    }

    /** Returns the signal bound to the print-mode select field. */
    public ValueSignal<Integer> printMode() {
        return printMode;
    }

    /** Returns the signal bound to the exact-matches checkbox. */
    public ValueSignal<Boolean> exactMatches() {
        return exactMatches;
    }

    /**
     * Returns the signal holding the latest comparison result, or {@code null}.
     */
    public ValueSignal<ComparisonResult> result() {
        return result;
    }

    /** Returns the signal holding the last parse error, empty when none. */
    public ValueSignal<String> parseError() {
        return parseError;
    }

    /**
     * Returns the buffer that holds the uploaded partition and header files.
     */
    public MultiFileMemoryBuffer memoryBuffer() {
        return memoryBuffer;
    }

    /**
     * Returns the most recently parsed partition 1, or {@code null} when no
     * successful parse has happened yet. Kept so the view can feed it to the
     * matrix component for class-name tooltips.
     */
    public @Nullable Partition partition1() {
        return partition1;
    }

    /**
     * Returns the most recently parsed partition 2, or {@code null} when no
     * successful parse has happened yet. Kept so the view can feed it to the
     * matrix component for class-name tooltips.
     */
    public @Nullable Partition partition2() {
        return partition2;
    }

    /**
     * Derives whether a comparison can run: three files are uploaded, the print
     * mode is in range, both partitions parse cleanly with at least one class
     * and vector, and they share the same vector length. Bound to the Run
     * button's enabled state by the view.
     */
    public Signal<Boolean> canRun() {
        return Signal.computed(() -> {
            if (!uploadValid.get().valid()) {
                return false;
            }
            int mode = printMode.get();
            if (mode < 1 || mode > 3) {
                return false;
            }
            ParseState state = tryParse();
            if (!state.error.isEmpty()) {
                return false;
            }
            Partition p1 = state.partition1;
            Partition p2 = state.partition2;
            if (p1 == null || p2 == null) {
                return false;
            }
            if (p1.size() < 1 || p2.size() < 1) {
                return false;
            }
            if (p1.getNumberOfVectors() < 1 || p2.getNumberOfVectors() < 1) {
                return false;
            }
            int length1 = partitionLength(p1);
            int length2 = partitionLength(p2);
            return length1 == length2 && length1 > 0;
        });
    }

    /**
     * Parses both buffered partitions against the shared header and updates the
     * parse-error signal, then computes the comparison result with the current
     * print mode and exact-match flag. A parse failure leaves the previous
     * result in place and records its reason for the view to surface.
     */
    public void run() {
        ParseState state = tryParse();
        if (!state.error.isEmpty()) {
            parseError.set(state.error);
            return;
        }
        parseError.set("");
        this.partition1 = state.partition1;
        this.partition2 = state.partition2;
        ComparisonResult comparison = PartitionComparator.comparePartitions(
                state.partition1, state.partition2, printMode.peek(),
                exactMatches.peek());
        result.set(comparison);
    }

    /**
     * Parses the buffered header and both partitions against it. Returns a
     * {@link ParseState} carrying the two partitions on success or a
     * human-readable error message describing which partition failed and why,
     * so callers can react without catching exceptions.
     */
    private ParseState tryParse() {
        String headerText = memoryBuffer.getHeader();
        if (headerText.isBlank()) {
            return new ParseState(null, null, "No header uploaded.");
        }
        FormatParser.Header header;
        try {
            header = FormatParser.parseHeader(headerText);
        } catch (RuntimeException e) {
            return new ParseState(null, null,
                    "Header failed to parse: " + e.getMessage());
        }

        int vecOffs = header.getVecOffs();
        int idOffs = header.getIdOffs();
        int nameLen = header.getNameLen();
        int length = header.getLength();

        Partition partition1 = readPartition("partition1", vecOffs, idOffs,
                nameLen, length);
        if (partition1 == null) {
            return new ParseState(null, null,
                    "partition1 does not parse with the shared header.");
        }
        Partition partition2 = readPartition("partition2", vecOffs, idOffs,
                nameLen, length);
        if (partition2 == null) {
            return new ParseState(null, null,
                    "partition2 does not parse with the shared header.");
        }

        int length1 = partitionLength(partition1);
        int length2 = partitionLength(partition2);
        if (length1 > 0 && length2 > 0 && length1 != length2) {
            return new ParseState(null, null, "partition1 has length " + length1
                    + " but partition2 has length " + length2);
        }
        return new ParseState(partition1, partition2, "");
    }

    /**
     * Reads one buffered partition at the shared header's offsets, returning
     * {@code null} when it fails to parse so the caller can report which file
     * was at fault.
     */
    private @Nullable Partition readPartition(String suffix, int vecOffs,
            int idOffs, int nameLen, int length) {
        String content = memoryBuffer.getContent(suffix);
        if (content.isBlank()) {
            return null;
        }
        try {
            return PartitionReader.readPartition(content, vecOffs, idOffs,
                    nameLen, length);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Returns the bit-length of vectors stored in a partition's first non-empty
     * cluster, or {@code 0} when every cluster is empty. Mirrors the lookup
     * used by {@link PartitionComparator}.
     */
    private static int partitionLength(Partition partition) {
        for (int i = 1; i <= partition.size(); i++) {
            VectorSet cluster = partition.getElements(i);
            if (!cluster.isEmpty()) {
                return cluster.getVectorLength();
            }
        }
        return 0;
    }

    /**
     * Clears the buffered uploads, form fields and result so a fresh compare
     * can start from an empty state. Called by the view's New search action.
     */
    public void reset() {
        memoryBuffer.clear();
        printMode.set(1);
        exactMatches.set(false);
        result.set(null);
        parseError.set("");
        uploadValid.set(new MultiFileMemoryBuffer.UploadValidation(false, ""));
    }
}

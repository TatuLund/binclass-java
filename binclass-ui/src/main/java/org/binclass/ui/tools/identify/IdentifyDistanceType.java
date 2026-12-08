/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.identify;

import org.jspecify.annotations.NullMarked;

/**
 * The distance metrics offered by the Identify nearest centroid display. The
 * view owns this mapping (unlike the CLI's numeric {@code -f} flag) because
 * only the three metrics that the classification entry points actually accept
 * ship for now — see {@code docs/WebUI.PRD.md} §8.2. Each entry's display text
 * is its {@link #toString()}.
 */
@NullMarked
public enum IdentifyDistanceType {

    /**
     * Shannon codelength — routed to
     * {@code Classifier.identifyVectors(vectors, partition, centroids, epsilon)}.
     */
    SHANNON("Shannon"),

    /**
     * Hamming — routed to
     * {@code Classifier.identifyVectorsFast(vectors, partition, centroids)}.
     */
    HAMMING("Hamming"),

    /**
     * Mean squared distance — routed to
     * {@code NearestNeighbor.mseNearestNeighbor(vectors, partition, centroids)}.
     */
    MSE("Mean squared distance");

    private final String label;

    IdentifyDistanceType(String label) {
        this.label = label;
    }

    /**
     * Returns the human-readable label shown for this metric in the select.
     */
    @Override
    public String toString() {
        return label;
    }
}
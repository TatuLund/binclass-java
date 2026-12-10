package org.binclass.algorithms.bootstrap;

import org.binclass.algorithms.gla.GLAConfig;

/**
 * Immutable configuration for a bootstrap analysis run.
 *
 * @param k
 *            fixed number of clusters (the user's {@code -K} value; unlike the
 *            C parser, no extra slot is reserved for a trashcan)
 * @param numTrials
 *            number of bootstrap trials (clamped to at least one)
 * @param resampleCount
 *            number of -I resampling iterations for the correlation analysis;
 *            zero disables the resampling summary
 * @param glaConfig
 *            the per-trial GLA configuration (heuristic pinned to standard GLA,
 *            alternateMode=1, alternateWorstMatch=true)
 */
public record BootstrapConfig(int k, int numTrials, int resampleCount,
        GLAConfig glaConfig) {
}
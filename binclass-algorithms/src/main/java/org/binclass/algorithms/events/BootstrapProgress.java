package org.binclass.algorithms.events;

import org.jspecify.annotations.NullMarked;

/**
 * A bootstrap trial progress sample, posted after every completed GLA trial so
 * the determinate ProgressBar can advance to {@code trial / totalTrials}. The
 * finished best partition and the full statistical summary ride on
 * {@link SearchCompleted} /
 * {@link org.binclass.algorithms.bootstrap.BootstrapResult}.
 * <p>
 * Mirrors the lightweight, algorithms-module event posting GLA and cumulative
 * classification already use; the view model only listens.
 * </p>
 *
 * @param display
 *            keys the event to the view that produced it (e.g.
 *            {@code "bootstrap"})
 * @param trial
 *            the 1-indexed number of the trial that just completed
 * @param totalTrials
 *            total number of trials in the run
 * @param sc
 *            stochastic complexity scored by the trial that just completed
 */
@NullMarked
public record BootstrapProgress(String display, int trial, int totalTrials,
        double sc) implements AbstractEvent {
}
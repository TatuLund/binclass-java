/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui;

import com.vaadin.flow.component.confirmdialog.ConfirmDialog;
import com.vaadin.flow.signals.Signal;

import org.jspecify.annotations.NullMarked;

/**
 * Centralises the confirmation step of the shared New search action used by the
 * views that start a long-running search. Mirrors the affordance the
 * {@code beforeLeave} guard already provides for navigation: cancelling an
 * in-flight run is destructive, so it must be confirmed; resetting an idle form
 * loses nothing and must <em>not</em> prompt.
 */
@NullMarked
public final class NewSearchSupport {

    /** Stable id of the confirmation dialog; the test anchor. */
    public static final String DIALOG_ID = "new-search-confirm";

    private NewSearchSupport() {
        // Static utility; no instances.
    }

    /**
     * Runs {@code resetAction} straight away when nothing is running; while a
     * run is in flight it opens a confirmation dialog first and runs the action
     * only once the user has confirmed cancelling it. Cancelling the dialog (or
     * pressing Escape) keeps the run going.
     *
     * @param running
     *            signal tracking whether the view's long-running task is
     *            currently in flight
     * @param activity
     *            human-readable name of the running task used in the dialog
     *            message, e.g. {@code "The GLA search"}
     * @param resetAction
     *            the reset flow to run (or to run after confirmation)
     */
    public static void confirmNewSearch(Signal<Boolean> running,
            String activity, Runnable resetAction) {
        if (!Boolean.TRUE.equals(running.peek())) {
            resetAction.run();
            return;
        }

        ConfirmDialog dialog = new ConfirmDialog();
        dialog.setId(DIALOG_ID);
        dialog.setHeader("Search in progress");
        dialog.setText(activity + " is still running. Starting a new search "
                + "cancels it.");
        dialog.setConfirmText("New search");
        dialog.setCancelText("Keep running");
        dialog.setConfirmButtonTheme("error primary");
        dialog.setCancelable(true);
        dialog.addConfirmListener(_ -> resetAction.run());
        dialog.open();
    }
}
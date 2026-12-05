/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.ui.tools.identify;

import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.router.Menu;
import com.vaadin.flow.router.Route;
import org.binclass.ui.help.HelpSupport;

/**
 * Identify nearest centroid display — classifies a fresh set of vectors against
 * an existing centroid model.
 */
@Route("identify")
@Menu(title = "Identify", order = 6, icon = "vaadin:eye")
public class RouteIdentifyView extends VerticalLayout {

    public RouteIdentifyView() {
        add(HelpSupport.headerRow("identify", "Identify"));
        Span body = new Span("Identify display goes here.");
        body.setId("identify-body");
        add(body);
    }
}

/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.binclass.components.download;

import java.io.ByteArrayInputStream;

import com.vaadin.flow.component.dependency.JsModule;
import com.vaadin.flow.component.dependency.StyleSheet;
import com.vaadin.flow.component.html.Anchor;
import com.vaadin.flow.component.html.AttachmentType;
import com.vaadin.flow.server.streams.DownloadHandler;
import com.vaadin.flow.server.streams.DownloadResponse;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * An {@link Anchor} pre-wired for an in-memory server-to-client download,
 * styled to look like a button through the Aura theme tokens.
 * <p>
 * The GLA and local-search views each expose two near-identical download links
 * (best partition and logged centroids). This component centralises that logic:
 * it binds a {@link DownloadHandler} that streams bytes produced by a caller
 * supplied {@link ByteProducer}, fixes the {@code text/plain; charset=UTF-8}
 * content type, and carries the {@link #CLASS_NAME} hook so all styling lives
 * in {@code downloadanchor.css} (imported via {@code @StyleSheet}). Callers
 * only supply a label, a file name and a byte supplier.
 * </p>
 */
@NullMarked
@StyleSheet("/downloadanchor.css")
@JsModule("./src/saveas.js")
public class DownloadAnchor extends Anchor {

    /** CSS class applied to every instance for styling and test selection. */
    public static final String CLASS_NAME = "download-anchor";

    /**
     * Content type shared by every download produced through this component.
     */
    private static final String CONTENT_TYPE = "text/plain; charset=UTF-8";

    @Nullable
    private String downloadFileName;

    private boolean allowUserLocation;

    /**
     * Supplies the bytes to stream when the anchor is clicked. The producer
     * runs on the server at click time, so it may read live view-model state.
     */
    @FunctionalInterface
    public interface ByteProducer {

        /**
         * Produces the raw bytes to download.
         *
         * @return the bytes to stream to the client; never {@code null}
         */
        byte[] produce();
    }

    /**
     * Builds a styled download anchor.
     *
     * @param label
     *            the link text shown to the user (for example
     *            {@code "Download partition"})
     * @param producer
     *            a supplier of the bytes to stream on click; runs server-side
     *            at click time
     */
    public DownloadAnchor(String label, ByteProducer producer) {
        super();
        setHref(DownloadHandler.fromInputStream(event -> {
            event.setContentType(CONTENT_TYPE);
            byte[] bytes = producer.produce();
            return new DownloadResponse(new ByteArrayInputStream(bytes),
                    fileName(), CONTENT_TYPE, bytes.length);
        }), AttachmentType.DOWNLOAD);
        addClassName(CLASS_NAME);
        setText(label);
        getElement().setAttribute("data-download-fileName", "");
    }

    /**
     * * Mirrors the enabled state onto the element as a {@code disabled}
     * attribute so {@code downloadanchor.css} can grey the link out and block
     * clicks while it is disabled. A plain anchor stays clickable and navigable
     * even when only the server-side component state is disabled, so without
     * this mirror the user could still download (empty data) before a result
     * exists.
     */
    @Override
    public void onEnabledStateChanged(boolean enabled) {
        super.onEnabledStateChanged(enabled);
        if (enabled) {
            getElement().removeAttribute("disabled");
        } else {
            getElement().setAttribute("disabled", true);
        }
    }

    /**
     * * Sets the file name offered to the client on download. Applied to both
     * the {@code setFileName} call and the returned response so the two stay in
     * sync.
     *
     * @param fileName
     *            the full file name, including extension (for example
     *            {@code "entero.partition"})
     */
    public void setDownloadFileName(String fileName) {
        this.downloadFileName = fileName;
        getElement().setAttribute("data-download-fileName", fileName);
    }

    /**
     * When enabled, every click opens the browser's native save-as dialog so
     * the user can pick the destination folder and rename the file before it
     * lands on disk. The anchor's click is intercepted client-side: the
     * streamed response is fetched and handed to the
     * {@code File System Access API}'s {@code showSaveFilePicker} when
     * available (Chromium), which pre-fills the configured file name and
     * suggests the last-used folder. Browsers without that API fall back to the
     * plain anchor navigation.
     *
     * @param allow
     *            {@code true} to intercept clicks with a save-as dialog
     */
    public void setSaveDialog(boolean allow) {
        this.allowUserLocation = allow;
        if (allow) {
            getElement().executeJs(
                    "$0.addEventListener('click', function (e) {"
                            + "e.preventDefault();"
                            + "window.binclassSaveAs($0.href, $0.getAttribute('data-download-fileName') || '');"
                            + "});",
                    this);
        }
    }

    /**
     * Returns whether clicks are intercepted with the native save-as dialog.
     *
     * @return {@code true} when the save-dialog interception is active
     */
    public boolean saveDialog() {
        return allowUserLocation;
    }

    /**
     * Returns the file name previously set with {@link #setDownloadFileName},
     * or an empty string when none has been set yet.
     *
     * @return the configured download file name, never {@code null}
     */
    String fileName() {
        return downloadFileName == null ? "" : downloadFileName;
    }
}

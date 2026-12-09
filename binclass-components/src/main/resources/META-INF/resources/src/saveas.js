/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

/**
 * Save-as bridge used by {@code DownloadAnchor.setSaveDialog(true)}. Fetches
 * the anchor's streamed response and hands it to the File System Access API's
 * {@code showSaveFilePicker}, which opens the browser's native save dialog
 * pre-filled with the suggested file name so the user can choose the destination
 * folder and rename the file. Browsers without the API fall back to the plain
 * anchor navigation.
 *
 * @param {string} url the anchor's href pointing at the download handler
 * @param {string} suggestedName the name pre-filled in the save dialog
 */
window.binclassSaveAs = async function (url, suggestedName) {
    if (!("showSaveFilePicker" in window)) {
        // No File System Access API: navigate so the browser downloads the
        // file the normal way.
        window.location.assign(url);
        return;
    }
    let handle;
    try {
        handle = await window.showSaveFilePicker({
            suggestedName: suggestedName || undefined,
        });
    } catch (e) {
        // The user dismissed the dialog; abort silently.
        return;
    }
    const response = await fetch(url);
    const stream = await response.body.getReader();
    const writable = await handle.createWritable();
    for (;;) {
        const chunk = await stream.read();
        if (chunk.done) {
            break;
        }
        await writable.write(chunk.value);
    }
    await writable.close();
};
/*
 * Copyright (c) 2024 BinClass Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

/**
 * Crosshair hover helper used by {@code AffinityMatrix}. Darkens the cell of
 * every row that shares the column under the pointer by toggling the
 * {@code matrix-crosshair-col} class; the hovered row itself is darkened by
 * CSS (see affinitymatrix.css). Listeners are delegated on the table element,
 * so they survive re-renders of the table body and cost nothing per cell.
 *
 * @param {HTMLTableElement} table the matrix table to observe
 */
window.binclassMatrixCrosshair = function (table) {
    if (!table || table.__binclassCrosshair) {
        // Already wired (the helper is idempotent across re-attachments).
        return;
    }
    table.__binclassCrosshair = true;
    let highlighted = [];

    const clear = () => {
        for (const cell of highlighted) {
            cell.classList.remove("matrix-crosshair-col");
        }
        highlighted = [];
    };

    table.addEventListener("mouseover", (event) => {
        const cell = event.target instanceof Element
            ? event.target.closest("td, th")
            : null;
        if (!cell || !table.contains(cell) || cell.cellIndex < 0) {
            return;
        }
        clear();
        for (const row of table.rows) {
            const columnCell = row.cells[cell.cellIndex];
            if (columnCell && columnCell !== cell) {
                columnCell.classList.add("matrix-crosshair-col");
                highlighted.push(columnCell);
            }
        }
    });

    table.addEventListener("mouseleave", clear);
};
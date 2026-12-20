// SPDX-License-Identifier: AGPL-3.0-or-later
// Cam Depot — an ATAK plugin
// Copyright (C) 2026 Andreas Johansson (TAKWERX)
package com.atakmap.android.camdepot.ui;

/**
 * Pure arithmetic for the Wall: how many tiles to show, how many columns to lay
 * them in, and how big one tile may be. It has no Android types so a plain JVM
 * unit test can run it.
 */
final class WallLayout {

    /** Most tiles the Wall shows. Each live tile is a timer and a fetch. */
    static final int MAX_TILES = 16;

    static final int TILE_ASPECT_W = 16;
    static final int TILE_ASPECT_H = 9;

    private WallLayout() {
    }

    /** How many of {@code favorites} the Wall draws. */
    static int visibleTiles(int favorites) {
        if (favorites <= 0)
            return 0;
        return Math.min(favorites, MAX_TILES);
    }

    /** Rows needed for {@code n} tiles in {@code cols} columns. */
    static int rowsFor(int n, int cols) {
        if (n <= 0 || cols <= 0)
            return 0;
        return (n + cols - 1) / cols;
    }

    /**
     * The outer cell width to use for {@code n} tiles in {@code cols} columns
     * inside a {@code w} x {@code h} box.
     *
     * <p><b>Why the height matters.</b> Sizing on width alone is what left the
     * wall short: four tiles in two columns took half the width each and then
     * stopped at whatever height 16:9 implied, so a tall pane showed four small
     * pictures and a band of empty space underneath. Taking the smaller of what
     * the width allows and what the height allows lets the tiles grow into that
     * space instead, which is what makes four fill the box as quadrants and nine
     * fill it as a 3x3.
     *
     * <p>The aspect never changes -- a tile grows in both directions at once or
     * not at all. Widening without heightening is the trick that crops the
     * picture, and {@code cell} explains why that is not acceptable.
     *
     * @param w       grid width in px
     * @param h       grid height in px, or 0 if not measured yet
     * @param n       number of tiles
     * @param cols    columns to lay them in
     * @param margin  per-side tile margin in px
     */
    static int tileWidth(int w, int h, int n, int cols, int margin) {
        if (w <= 0 || n <= 0 || cols <= 0)
            return 0;
        final int byWidth = w / cols;
        if (h <= 0)
            return byWidth;
        final int rows = rowsFor(n, cols);
        // What one row may occupy, less the margins above and below the picture.
        final int rowBox = h / rows - margin * 2;
        if (rowBox <= 0)
            return byWidth;
        final int byHeight =
                rowBox * TILE_ASPECT_W / TILE_ASPECT_H + margin * 2;
        return Math.min(byWidth, byHeight);
    }

    /** As {@link #chooseColumns(int, int, int, int, int, int)} with no margin. */
    static int chooseColumns(int w, int h, int n, int maxCols, int minTileW) {
        return chooseColumns(w, h, n, maxCols, minTileW, 0);
    }

    /**
     * Pick the column count that makes each tile as large as possible.
     *
     * <p>Every count from one up is costed at the size it would actually yield
     * once both the width and the height are taken into account, and the biggest
     * tile wins; a tie goes to the fewer columns. That is what turns four tiles
     * into quadrants on a landscape pane and nine into a 3x3, without either
     * being special-cased -- a square-ish grid simply measures bigger than a
     * long row once the height is allowed to constrain it.
     *
     * <p>Counts whose tiles would fall under {@code minTileW} do not fit the box
     * at a legible size. If none fit, the wall scrolls, and the answer is then
     * the widest count that is still legible on width alone -- the old
     * behaviour, which is still the right one when the box is simply too short.
     *
     * @param w         grid width in px
     * @param h         grid height in px, or 0 if not measured yet
     * @param n         number of tiles
     * @param maxCols   most columns allowed
     * @param minTileW  narrowest legible tile in px
     * @param margin    per-side tile margin in px
     */
    static int chooseColumns(int w, int h, int n, int maxCols, int minTileW,
            int margin) {
        if (n <= 0 || w <= 0)
            return 1;
        // Not measured yet: one column is the safe guess, and the layout
        // listener calls back with a real box in a moment.
        if (h <= 0)
            return 1;

        final int max = Math.min(n, maxCols);
        int best = 1;
        int bestW = 0;
        boolean bestFits = false;

        for (int c = 1; c <= max; c++) {
            final int byWidth = w / c;
            if (byWidth < minTileW)
                // Narrower than legible, and every further count is narrower.
                break;

            final int cw = tileWidth(w, h, n, c, margin);
            if (cw >= minTileW) {
                // Fits the box without scrolling, and can still be read.
                if (!bestFits || cw > bestW) {
                    best = c;
                    bestW = cw;
                    bestFits = true;
                }
            } else if (!bestFits) {
                // Nothing fits yet: keep the widest legible count as the
                // scrolling fallback.
                best = c;
                bestW = byWidth;
            }
        }
        return best;
    }
}

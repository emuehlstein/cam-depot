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
     * <p>This keeps the tile at 16:9 and is now only used when the wall has to
     * scroll -- see {@link #fills}. A 16:9 tile can only match a box of some
     * other shape by leaving a band of empty space on one axis, which is
     * precisely the complaint {@link #cellHeight} exists to answer.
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

    /**
     * The outer cell height for {@code n} tiles in {@code cols} columns inside a
     * box {@code h} tall: simply the box divided by the rows.
     *
     * <p>This is the whole of the fill. A 16:9 cell in a box of any other shape
     * has to leave the difference somewhere, and the wall used to hand that
     * difference back as padding -- a band above the tiles on a narrow pane,
     * bands either side on a wide one. Letting the cell take the shape of the
     * box instead means there is no difference left over to park anywhere.
     *
     * <p>The picture is not distorted by this. The tile's ImageView is
     * {@code centerCrop}, so it fills a cell of any shape at its true aspect and
     * loses the overflow off the edges. Cropping a little off a camera is the
     * price of the operator getting the whole pane, and
     * {@link #chooseColumns} spends that price as carefully as it can.
     */
    static int cellHeight(int h, int n, int cols, int margin) {
        if (h <= 0 || n <= 0 || cols <= 0)
            return 0;
        return h / rowsFor(n, cols);
    }

    /**
     * Whether {@code cols} columns of legible tiles fit the box without
     * scrolling. When nothing fits, the wall scrolls and goes back to 16:9
     * tiles sized on width -- stretching a cell to fill a box the content has
     * already overflowed would only squash it.
     */
    static boolean fills(int w, int h, int n, int cols, int minTileW) {
        if (w <= 0 || h <= 0 || n <= 0 || cols <= 0)
            return false;
        return w / cols >= minTileW;
    }

    /**
     * Which column the tile at {@code index} sits in.
     *
     * <p>Every tile is one column wide. A short last row is centred and the
     * leftover cells are simply left empty, which is a deliberate choice: the
     * alternative, stretching the stragglers across the spare columns, made one
     * camera several times the width of its neighbours and read as a mistake
     * rather than as emphasis.
     *
     * <p>Promoting a camera to a larger tile is a good idea, but it is a
     * feature and not a side effect of an awkward count -- it needs the operator
     * to choose which camera, and it needs the tile to grow in both directions
     * to keep its shape. Until then a blank is the honest answer.
     */
    static int columnStart(int n, int cols, int index) {
        if (n <= 0 || cols <= 0 || index < 0 || index >= n)
            return 0;
        final int rows = rowsFor(n, cols);
        final int lastRowStart = (rows - 1) * cols;
        if (index < lastRowStart)
            return index % cols;
        final int inLastRow = n - lastRowStart;
        // Odd leftovers lean left, which looks settled; the alternative is a
        // half-cell offset that lines up with nothing above it.
        return (cols - inLastRow) / 2 + (index - lastRowStart);
    }

    /**
     * How hard a part-full grid is penalised, relative to cropping.
     *
     * <p>High, because an empty cell is now genuinely empty -- nothing grows to
     * cover it, so it is pane the operator paid for and did not get. At six, a
     * grid one cell short of full is charged about two-thirds again as much as a
     * full one, which is what keeps sixteen at 4x4 on a narrow pane instead of
     * three columns and a lone straggler.
     *
     * <p>Still a penalty and not a rule: seven is prime, so no arrangement fills
     * its grid, and refusing part-full grids outright would stack all seven in a
     * single column -- the regression 1.9.2 already shipped once.
     */
    private static final double WASTE_PENALTY = 6.0;

    /** As {@link #chooseColumns(int, int, int, int, int, int)} with no margin. */
    static int chooseColumns(int w, int h, int n, int maxCols, int minTileW) {
        return chooseColumns(w, h, n, maxCols, minTileW, 0);
    }

    /**
     * Pick the column count whose cells come out closest to 16:9.
     *
     * <p>Once the cells fill the box, the column count no longer decides how
     * big a tile is -- the box does, and every count spends all of it. What the
     * count still decides is the <em>shape</em> of a cell, and so how much of
     * each camera gets cropped away. The least-cropped arrangement wins.
     *
     * <p>This keeps the behaviour the old size-maximising rule was picked for,
     * because it is the same answer by a different road: in a 16:9-ish pane,
     * four tiles in two columns are 16:9 cells exactly, and nine in three
     * columns likewise, so quadrants and a 3x3 still fall out without being
     * special-cased. On a tall half-width pane a single column of wide tiles now
     * wins instead of a cramped 2x2, which is correct -- it is the arrangement
     * that shows the most of each camera.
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
        final double want = (double) TILE_ASPECT_W / TILE_ASPECT_H;
        int best = 1;
        int widestLegible = 0;
        double bestCost = Double.MAX_VALUE;

        for (int c = 1; c <= max; c++) {
            final int cellW = w / c;
            if (cellW < minTileW)
                // Narrower than legible, and every further count is narrower.
                break;
            widestLegible = c;

            final int picH = cellHeight(h, n, c, margin) - margin * 2;
            if (picH <= 0)
                continue;

            final int picW = cellW - margin * 2;
            if (picW <= 0)
                continue;
            // How far a cell is from 16:9, whichever way it is off. A cell
            // twice as wide as it should be costs the same as one twice as
            // tall, because either way half the picture is lost. Every cell is
            // the same shape now, so one of them speaks for all.
            final double have = (double) picW / picH;
            final double crop = have > want ? have / want : want / have;
            // Charge for the cells the cameras do not fill. Nine in two columns
            // crops less than nine in three, but it spends a row on one tile
            // stretched double width, and that straggler reads as a mistake
            // however good the arithmetic is. An arrangement that comes out
            // square owes nothing here, which is what keeps nine at 3x3 and
            // four at quadrants in a pane of any shape.
            //
            // A penalty rather than a rule, because some counts have no square
            // arrangement at all: seven is prime, so demanding a full grid would
            // force it into a single column, and a single column of seven is the
            // regression this wall has already shipped once.
            final int cells = rowsFor(n, c) * c;
            final double waste = (double) (cells - n) / cells;
            final double cost = crop * (1 + WASTE_PENALTY * waste);
            if (cost < bestCost) {
                best = c;
                bestCost = cost;
            }
        }
        // Nothing was legible at any count: fall back to one column and scroll.
        return widestLegible == 0 ? 1 : best;
    }
}

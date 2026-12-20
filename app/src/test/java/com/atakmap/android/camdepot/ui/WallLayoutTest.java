// SPDX-License-Identifier: AGPL-3.0-or-later
// Cam Depot — an ATAK plugin
// Copyright (C) 2026 Andreas Johansson (TAKWERX)
package com.atakmap.android.camdepot.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WallLayoutTest {

    private static final int MAX_COLS = 4;
    private static final int MIN_W = 150;

    // ---- the tile cap -----------------------------------------------------

    @Test
    public void noFavoritesShowsNoTiles() {
        assertEquals(0, WallLayout.visibleTiles(0));
        assertEquals(0, WallLayout.visibleTiles(-3));
    }

    @Test
    public void smallWallShowsEveryFavorite() {
        assertEquals(1, WallLayout.visibleTiles(1));
        assertEquals(6, WallLayout.visibleTiles(6));
        assertEquals(WallLayout.MAX_TILES,
                WallLayout.visibleTiles(WallLayout.MAX_TILES));
    }

    @Test
    public void bigWallIsCappedAtSixteen() {
        assertEquals(16, WallLayout.MAX_TILES);
        assertEquals(16, WallLayout.visibleTiles(17));
        assertEquals(16, WallLayout.visibleTiles(20));
        assertEquals(16, WallLayout.visibleTiles(5000));
    }

    // ---- the column count -------------------------------------------------

    @Test
    public void oneTileIsOneColumn() {
        assertEquals(1, WallLayout.chooseColumns(1000, 600, 1, MAX_COLS, MIN_W));
    }

    @Test
    public void emptyOrUnmeasuredGridFallsBackToOneColumn() {
        assertEquals(1, WallLayout.chooseColumns(1000, 600, 0, MAX_COLS, MIN_W));
        assertEquals(1, WallLayout.chooseColumns(0, 600, 6, MAX_COLS, MIN_W));
    }

    @Test
    public void neverMoreColumnsThanTiles() {
        // A short box makes the wall want many columns, but there are two tiles.
        assertEquals(2, WallLayout.chooseColumns(2000, 100, 2, MAX_COLS, MIN_W));
    }

    @Test
    public void neverMoreThanMaxColumns() {
        for (int n = 1; n <= WallLayout.MAX_TILES; n++) {
            final int c = WallLayout.chooseColumns(4000, 200, n, MAX_COLS, MIN_W);
            assertTrue("n=" + n + " gave " + c, c >= 1 && c <= MAX_COLS);
        }
    }

    @Test
    public void narrowPaneKeepsTilesLegible() {
        // 320 px wide: two columns would be 160 px each (ok), three would be 106.
        assertEquals(2, WallLayout.chooseColumns(320, 100, 9, MAX_COLS, MIN_W));
        // 200 px wide: even two columns is under the floor, so stay at one.
        assertEquals(1, WallLayout.chooseColumns(200, 100, 9, MAX_COLS, MIN_W));
    }

    @Test
    public void tallPaneUsesFewColumnsForBiggerTiles() {
        // 600 x 1600 box, 4 tiles: one column of 600 px wide = 337 px tall,
        // four of them is 1348 px, which fits, so one column wins.
        assertEquals(1, WallLayout.chooseColumns(600, 1600, 4, MAX_COLS, MIN_W));
    }

    @Test
    public void shortPanePrefersTheArrangementWithBiggerTiles() {
        // 1200 x 400 box, 4 tiles. Every count fits once the height is allowed
        // to constrain the tile, so the biggest tile wins: one column yields
        // 177 px, two yields 355, three also 355, four only 300. Two columns it
        // is -- a 2x2 of 355 px tiles beats a single row of 300 px ones.
        assertEquals(2, WallLayout.chooseColumns(1200, 400, 4, MAX_COLS, MIN_W));
    }

    @Test
    public void fourTilesFillALandscapeBoxAsQuadrants() {
        // 1600 x 900, 4 tiles: two columns give 800 px tiles, 450 px tall,
        // two rows = 900 px. The box is filled exactly.
        assertEquals(2, WallLayout.chooseColumns(1600, 900, 4, MAX_COLS, MIN_W));
        assertEquals(800, WallLayout.tileWidth(1600, 900, 4, 2, 0));
    }

    @Test
    public void nineTilesFillALandscapeBoxAsThreeByThree() {
        // Same box, 9 tiles: three columns of 533 px, 300 px tall, three rows
        // = 900 px. Four columns would only make the tiles smaller.
        assertEquals(3, WallLayout.chooseColumns(1600, 900, 9, MAX_COLS, MIN_W));
        assertEquals(533, WallLayout.tileWidth(1600, 900, 9, 3, 0));
    }

    @Test
    public void tilesGrowIntoSpareHeightRatherThanLeavingItEmpty() {
        // The regression this guards: sizing on width alone gave a 2x2 in a
        // 1600 x 900 box tiles of 800 px either way, but in a 1600 x 1800 box
        // the width still caps them at 800 -- while a 1600 x 500 box must pull
        // them down to 444 instead of overflowing.
        assertEquals(800, WallLayout.tileWidth(1600, 1800, 4, 2, 0));
        assertEquals(444, WallLayout.tileWidth(1600, 500, 4, 2, 0));
    }

    @Test
    public void tileWidthLeavesRoomForTheMargins() {
        // 900 px of height, two rows, 10 px margin a side: each row may use
        // 450 px, of which 430 is picture, so the tile is 430 * 16/9 + 20.
        assertEquals(784, WallLayout.tileWidth(1600, 900, 4, 2, 10));
    }

    @Test
    public void wallThatCannotFitStillStopsAtLegibleFloor() {
        // 16 tiles in a very short box: the wall scrolls, and the answer is
        // the widest count whose tiles are still at least the floor wide.
        assertEquals(4, WallLayout.chooseColumns(1000, 50, 16, MAX_COLS, MIN_W));
    }

    @Test
    public void sevenTilesOnATabletSpreadAcrossColumns() {
        // The 1.9.2 regression, as seen on a 10" tablet: seven cameras came up
        // in a single vertical row. What broke it was the grid being measured
        // for its own contents, so the width fed back on itself and collapsed.
        // Keeping the case here pins the intent even though only a layout pass
        // can reproduce the bug.
        //
        // This asserts "more than one column" rather than a particular count.
        // It used to demand three, back when the rule maximised tile size. The
        // rule now balances cropping against empty cells, and for seven in this
        // box two columns win: 2/2/2/1 leaves one blank where 3/3/1 leaves two.
        // Both are correct answers to the regression; only the stack is wrong.
        assertTrue(WallLayout.chooseColumns(1400, 1000, 7, MAX_COLS, 225, 3) > 1);
    }

    @Test
    public void unmeasuredHeightTakesTheFirstLegibleCount() {
        // h == 0 means the grid has not been laid out yet.
        assertEquals(1, WallLayout.chooseColumns(1000, 0, 16, MAX_COLS, MIN_W));
    }

    // --- filling the box -------------------------------------------------

    @Test
    public void cellsDivideTheBoxWithNothingLeftOver() {
        // The whole point of the change: rows * cellHeight is the box, so there
        // is no slack for the wall to park as a band of padding.
        assertEquals(300, WallLayout.cellHeight(900, 9, 3, 0));
        assertEquals(450, WallLayout.cellHeight(900, 4, 2, 0));
        assertEquals(225, WallLayout.cellHeight(900, 4, 1, 0));
    }

    @Test
    public void aFullGridPutsEachTileInItsOwnColumn() {
        for (int i = 0; i < 9; i++)
            assertEquals(i % 3, WallLayout.columnStart(9, 3, i));
    }

    @Test
    public void aShortLastRowIsCentredAndLeavesBlanks() {
        // Seven in three columns: 3 + 3 + 1, and the straggler sits in the
        // middle column with a blank either side. It is NOT stretched across
        // all three -- see WallLayout#columnStart.
        assertEquals(1, WallLayout.columnStart(7, 3, 6));
        // Five in three columns: 3 + 2, leaning left, one blank on the right.
        assertEquals(0, WallLayout.columnStart(5, 3, 3));
        assertEquals(1, WallLayout.columnStart(5, 3, 4));
    }

    @Test
    public void everyTileLandsInsideTheGrid() {
        for (int n = 1; n <= 16; n++) {
            for (int cols = 1; cols <= 4; cols++) {
                for (int i = 0; i < n; i++) {
                    final int at = WallLayout.columnStart(n, cols, i);
                    assertTrue("n=" + n + " cols=" + cols + " i=" + i,
                            at >= 0 && at < cols);
                }
            }
        }
    }

    @Test
    public void sixteenIsFourByFourInEitherPaneWidth() {
        // Three columns crop less on a narrow pane but leave a lone straggler
        // on a sixth row. A full grid of slightly squarer tiles is better.
        assertEquals(4, WallLayout.chooseColumns(939, 936, 16, MAX_COLS, MIN_W));
        assertEquals(4, WallLayout.chooseColumns(1902, 936, 16, MAX_COLS, MIN_W));
    }

    @Test
    public void twelveIsThreeByFourAndFillsItsGrid() {
        // Eric's new preset: 3 wide on a half pane, 4 wide on a full one, and
        // no blanks either way.
        assertEquals(3, WallLayout.chooseColumns(939, 936, 12, MAX_COLS, MIN_W));
        assertEquals(4, WallLayout.chooseColumns(1902, 936, 12, MAX_COLS, MIN_W));
    }

    @Test
    public void aTooSmallBoxGivesUpOnFillingAndScrolls() {
        // 200 px wide cannot hold a legible second column, so the wall is back
        // to 16:9 tiles on width and a scrollbar.
        assertFalse(WallLayout.fills(200, 100, 9, 2, MIN_W));
        assertTrue(WallLayout.fills(1600, 900, 9, 3, MIN_W));
    }

    @Test
    public void sevenCamerasDoNotCollapseToOneColumn() {
        // The 1.9.2 regression, kept as a test. Seven tiles in a landscape box
        // is a grid, not a stack.
        assertTrue(WallLayout.chooseColumns(1600, 900, 7, MAX_COLS, MIN_W) > 1);
    }

    @Test
    public void nineStayThreeByThreeInEitherPaneWidth() {
        // Half width and full width, on the 10" tablet the wall is built for.
        // Nine cameras are a 3x3 in both. Two columns crop less on a narrow
        // pane, but they spend a row on one double-width straggler, which is
        // the "goofy" layout this penalty exists to rule out.
        assertEquals(3, WallLayout.chooseColumns(939, 936, 9, MAX_COLS, MIN_W));
        assertEquals(3, WallLayout.chooseColumns(1902, 936, 9, MAX_COLS, MIN_W));
    }

    @Test
    public void anAwkwardCountIsNotForcedIntoOneColumn() {
        // Seven is prime: no column count fills the grid, so the penalty must
        // stay a penalty. Demanding a full grid would stack all seven in one
        // column, which is exactly the 1.9.2 regression.
        assertTrue(WallLayout.chooseColumns(1902, 936, 7, MAX_COLS, MIN_W) > 1);
        assertTrue(WallLayout.chooseColumns(939, 936, 7, MAX_COLS, MIN_W) > 1);
    }

    @Test
    public void fourStayQuadrantsOnALandscapePane() {
        assertEquals(2, WallLayout.chooseColumns(1902, 936, 4, MAX_COLS, MIN_W));
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
// Cam Depot — an ATAK plugin
// Copyright (C) 2026 Andreas Johansson (TAKWERX)
package com.atakmap.android.camdepot.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.atakmap.android.camdepot.model.Camera;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class WallRankingTest {

    /** Roughly 111 m of latitude per 0.001 deg, which keeps the sums readable. */
    private static Camera at(String id, double lat, double lon) {
        return new Camera(id, id, "h", lat, lon, "Cook", "IL", "p", "s",
                false, false, "", "http://example/" + id + ".jpg");
    }

    private static Camera blank(String id, double lat, double lon) {
        return new Camera(id, id, "h", lat, lon, "Cook", "IL", "p", "s",
                false, false, "", "");
    }

    private static List<Camera> none() {
        return Collections.emptyList();
    }

    @Test
    public void ranksByDistanceFromTheOrigin() {
        final List<Camera> all = Arrays.asList(
                at("far", 0.030, 0),
                at("near", 0.001, 0),
                at("mid", 0.010, 0));
        final List<Camera> wall =
                WallRanking.nearest(all, 0, 0, 3, none(), 0);
        assertEquals(Arrays.asList("near", "mid", "far"), WallRanking.ids(wall));
    }

    @Test
    public void takesNoMoreThanTheTileCount() {
        final List<Camera> all = new ArrayList<>();
        for (int i = 0; i < 40; i++)
            all.add(at("c" + i, i * 0.001, 0));
        assertEquals(4, WallRanking.nearest(all, 0, 0, 4, none(), 0).size());
        assertEquals(9, WallRanking.nearest(all, 0, 0, 9, none(), 0).size());
    }

    @Test
    public void skipsCamerasWithNothingToShow() {
        // The blank is nearest, but a tile showing nothing is a wasted tile.
        final List<Camera> all = Arrays.asList(
                blank("blank", 0.001, 0),
                at("real", 0.005, 0));
        assertEquals(Collections.singletonList("real"),
                WallRanking.ids(WallRanking.nearest(all, 0, 0, 1, none(), 0)));
    }

    @Test
    public void anIncumbentKeepsItsTileAgainstAMarginalChallenger() {
        // Incumbent sits 1000 m out, challenger 900 m: closer, but not by the
        // 250 m it takes to be worth tearing a running fetch down for.
        final Camera incumbent = at("holding", 0.009, 0);
        final Camera challenger = at("challenger", 0.008, 0);
        final List<Camera> wall = WallRanking.nearest(
                Arrays.asList(incumbent, challenger), 0, 0, 1,
                Collections.singletonList(incumbent),
                WallRanking.DEFAULT_HYSTERESIS_M);
        assertEquals(Collections.singletonList("holding"),
                WallRanking.ids(wall));
    }

    @Test
    public void aProperlyCloserChallengerTakesTheTile() {
        // Same shape, but the challenger is ~900 m closer, well past the margin.
        final Camera incumbent = at("holding", 0.018, 0);
        final Camera challenger = at("challenger", 0.009, 0);
        final List<Camera> wall = WallRanking.nearest(
                Arrays.asList(incumbent, challenger), 0, 0, 1,
                Collections.singletonList(incumbent),
                WallRanking.DEFAULT_HYSTERESIS_M);
        assertEquals(Collections.singletonList("challenger"),
                WallRanking.ids(wall));
    }

    @Test
    public void skipsCamerasThatAreDown() {
        // Same reason the list skips them: a down camera is a tile of nothing.
        final Camera down = at("down", 0.001, 0);
        down.offline = true;
        assertEquals(Collections.singletonList("up"), WallRanking.ids(
                WallRanking.nearest(Arrays.asList(down, at("up", 0.005, 0)),
                        0, 0, 1, none(), 0)));
    }

    @Test
    public void sameWallIgnoresOrder() {
        final Camera a = at("a", 0.001, 0);
        final Camera b = at("b", 0.002, 0);
        // Driving past two cameras reverses their order without changing the
        // set. Rebuilding on that would restart both fetches for nothing.
        assertTrue(WallRanking.sameWall(Arrays.asList(a, b),
                Arrays.asList(b, a)));
        assertFalse(WallRanking.sameWall(Arrays.asList(a, b),
                Collections.singletonList(a)));
    }

    @Test
    public void theFirstRankingHasNoIncumbents() {
        final List<Camera> all = Arrays.asList(
                at("near", 0.001, 0), at("far", 0.009, 0));
        assertEquals(Collections.singletonList("near"), WallRanking.ids(
                WallRanking.nearest(all, 0, 0, 1, none(),
                        WallRanking.DEFAULT_HYSTERESIS_M)));
    }

    @Test
    public void anEmptyCatalogRanksToAnEmptyWall() {
        assertTrue(WallRanking.nearest(none(), 0, 0, 9, none(), 0).isEmpty());
        assertTrue(WallRanking.nearest(null, 0, 0, 9, none(), 0).isEmpty());
    }
}

// SPDX-License-Identifier: AGPL-3.0-or-later
// Cam Depot — an ATAK plugin
// Copyright (C) 2026 Andreas Johansson (TAKWERX)
package com.atakmap.android.camdepot.ui;

import com.atakmap.android.camdepot.model.Camera;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Picks which cameras a "nearest" wall shows. No Android types, so a plain JVM
 * unit test can run it.
 */
final class WallRanking {

    /** Tiles a nearest wall shows unless told otherwise. */
    static final int DEFAULT_COUNT = 9;

    /** How often the ranking is recomputed unless told otherwise. */
    static final long DEFAULT_INTERVAL_MS = 60000L;

    /**
     * How much closer a camera must be than the one already on the wall before
     * it takes the tile.
     *
     * <p>Without this, driving past the point where two cameras are the same
     * distance away swaps them back and forth on every tick -- and a swap is not
     * free, because the outgoing tile's fetch is torn down and the incoming one
     * starts cold. A quarter kilometre of stickiness is far enough to cross that
     * boundary properly and short enough that the wall still keeps up.
     */
    static final double DEFAULT_HYSTERESIS_M = 250;

    private WallRanking() {
    }

    /**
     * A camera with nothing to show cannot fill a tile, and the wall has few
     * enough tiles that spending one on a blank is a real loss.
     *
     * <p>Down cameras are skipped for the same reason the list skips them: a
     * camera that is offline is a tile of nothing.
     */
    private static boolean showable(Camera c) {
        if (c.offline)
            return false;
        return (c.still != null && !c.still.isEmpty()) || c.hasStream();
    }

    /** The ids on a wall, in order. */
    static List<String> ids(List<Camera> wall) {
        final List<String> out = new ArrayList<>();
        if (wall != null)
            for (Camera c : wall)
                out.add(c.id);
        return out;
    }

    /**
     * Whether two walls hold the same cameras, regardless of order.
     *
     * <p>Order deliberately does not count. Re-sorting tiles that are already on
     * screen gains the operator nothing and costs every one of them its running
     * fetch, so the wall is only torn down when the <em>set</em> changes.
     */
    static boolean sameWall(List<Camera> a, List<Camera> b) {
        if (a == null || b == null)
            return a == b;
        if (a.size() != b.size())
            return false;
        return new HashSet<>(ids(a)).equals(new HashSet<>(ids(b)));
    }

    /**
     * The {@code count} cameras nearest {@code lat}/{@code lon}.
     *
     * <p>Cameras already on the wall are credited {@code hysteresisMeters}
     * against their real distance, so an incumbent holds its tile until a
     * challenger is properly closer rather than fractionally closer. Pass an
     * empty {@code holding} for the first ranking, where nothing is incumbent.
     *
     * @param all               every camera to consider
     * @param lat               origin latitude
     * @param lon               origin longitude
     * @param count             tiles to fill
     * @param holding           cameras currently on the wall, may be empty
     * @param hysteresisMeters  incumbency credit, 0 to rank on distance alone
     */
    static List<Camera> nearest(List<Camera> all, final double lat,
            final double lon, int count, List<Camera> holding,
            final double hysteresisMeters) {
        final List<Camera> out = new ArrayList<>();
        if (all == null || count <= 0)
            return out;

        final Set<String> incumbents = new HashSet<>(ids(holding));
        final List<Camera> pool = new ArrayList<>();
        for (Camera c : all)
            if (showable(c))
                pool.add(c);

        Collections.sort(pool, new Comparator<Camera>() {
            @Override
            public int compare(Camera a, Camera b) {
                final int d = Double.compare(score(a), score(b));
                // Ties go to the id so the order is stable run to run; an
                // unstable order would churn the wall for no reason.
                return d != 0 ? d : a.id.compareTo(b.id);
            }

            private double score(Camera c) {
                final double m = c.metersFrom(lat, lon);
                return incumbents.contains(c.id) ? m - hysteresisMeters : m;
            }
        });

        for (int i = 0; i < pool.size() && out.size() < count; i++)
            out.add(pool.get(i));
        return out;
    }
}

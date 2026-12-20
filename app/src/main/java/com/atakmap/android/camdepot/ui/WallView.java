// SPDX-License-Identifier: AGPL-3.0-or-later
// Cam Depot — an ATAK plugin
// Copyright (C) 2026 Andreas Johansson (TAKWERX)
//
// This program is free software: you can redistribute it and/or modify it under
// the terms of the GNU Affero General Public License as published by the Free
// Software Foundation, either version 3 of the License, or (at your option) any
// later version, with the additional permission in LICENSE-EXCEPTION.md.
//
// This program is distributed in the hope that it will be useful, but WITHOUT ANY
// WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
// PARTICULAR PURPOSE. See the GNU Affero General Public License for more details.

package com.atakmap.android.camdepot.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.atak.plugins.impl.PluginLayoutInflater;
import com.atakmap.android.camdepot.data.CameraStore;
import com.atakmap.android.camdepot.data.Favorites;
import com.atakmap.android.camdepot.model.Camera;
import com.atakmap.android.camdepot.net.StillFetcher;
import com.atakmap.android.camdepot.plugin.R;
import com.atakmap.coremap.log.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A grid of camera stills, refreshed on a stagger.
 *
 * <p><b>Why stills and not video.</b> Three quarters of one agency publishes HLS;
 * the other thirteen thousand cameras in the catalog publish a JPEG and nothing
 * else. A video wall reaches the former. This reaches the rest, which is most of
 * what Cam Depot actually has.
 *
 * <p><b>Why it lives in the pane.</b> It is a page inside the existing drop-down,
 * swapped in where the settings page goes. ATAK's right side holds one drop-down
 * at a time, and handing that slot back and forth is what broke video playback
 * twice: broadcasting while the pane held the slot got the pane evicted mid-show
 * and nothing ever rendered. A page inside the drop-down Cam Depot already owns
 * never does a handoff, so that whole class of bug cannot occur here.
 *
 * <p><b>Why the refresh is not the pane's 3 s tick.</b> Agencies rewrite a still
 * every 15 s at best and every few minutes typically. Nine tiles on a 3 s tick is
 * roughly 10,800 requests an hour at a handful of state DOTs, which is not
 * monitoring, it is a nuisance that ends with Cam Depot's traffic blocked. So:
 * 30 s by default, each tile offset by its own slice of the period so the grid
 * never fetches in one burst, and nothing fetches while the page is closed.
 *
 * <p>Anonymous classes rather than lambdas: release proguard breaks lambdas.
 */
public final class WallView {

    private static final String TAG = "CamDepotWall";

    /** Downsample for a tile. The pane uses 2 for a full-width picture; a tile is
     *  a quarter the width, so 4 decodes a sixteenth of the pixels. */
    private static final int TILE_SAMPLE = 4;

    /** Default seconds between refreshes of any one tile. */
    private static final long DEFAULT_PERIOD_MS = 30_000;

    /** Never more than this many across, however wide the pane gets. Past four
     *  a still is too small to read a lane from, which is the only reason to
     *  look at one. */
    private static final int MAX_COLUMNS = 4;

    /** Never shrink a tile below this, even if that means the grid scrolls. */
    private static final int MIN_TILE_W_DP = 150;

    /** A tile is stale, and says so, once its picture is older than this. */
    private static final long STALE_AFTER_MS = 150_000;

    /**
     * Tile picture shape, width : height.
     *
     * <p>The height is driven off the measured column width rather than fixed in
     * the layout. A fixed height squashes the picture to whatever ratio happens to
     * fall out of the pane width -- on a 1200px pane at two columns that came out
     * 2.14:1 against a 4:3 source, throwing away a third of every frame. Agency
     * stills are 4:3 or 16:9; 16:9 is the compromise that keeps the roadway and
     * still fits two rows in a side pane.
     */
    private static final int TILE_ASPECT_W = 16;
    private static final int TILE_ASPECT_H = 9;

    /** Per-tile margin, matched to the LayoutParams below. */
    private static final int TILE_MARGIN_PX = 3;

    public interface Host {
        /** Operator tapped a tile: show that camera the usual way. */
        void onTileTapped(Camera c);

        /** Operator asked for the whole screen, or for the map back. */
        void onWideToggled(boolean wide);

        /**
         * Where "nearest" is measured from, as {lat, lon}, or null if that is
         * not known yet.
         *
         * <p>The pane already decides this -- it honours the operator's choice
         * of my-location or map-centre and falls back when the self marker has
         * no fix -- so the wall asks rather than working it out again and
         * disagreeing with the list underneath it.
         */
        double[] wallOrigin();

        /**
         * Whether {@link #wallOrigin()} is currently the Suggest point rather
         * than the operator's own position.
         *
         * <p>Only so the wall can say so. A wall captioned "nearest" while
         * ranking from a marker dropped thirty miles away is not wrong, but it
         * looks wrong, and the operator has no way to tell which it is doing.
         */
        boolean rankingFromSuggestion();

        /**
         * A context fit to show a dialog on -- the MapView's, in practice.
         * The plugin's own context is not an Activity and will not host one.
         */
        Context uiContext();
    }

    private final Context pluginContext;
    private final CameraStore store;
    private final Favorites favorites;
    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final View page;
    private final GridLayout grid;
    private final TextView empty;
    private final TextView subtitle;

    private final List<Tile> tiles = new ArrayList<>();
    private final StillFetcher fetcher;

    private boolean open;
    /**
     * How often each tile re-fetches its picture. Tracks the chosen preset --
     * the interval in the preset is the wall's tempo, and it governs both the
     * pictures and the re-ranking. The favourites wall has no re-rank interval
     * to borrow, so it keeps the default.
     */
    private long periodMs = DEFAULT_PERIOD_MS;

    /**
     * Longest the wall will spend spreading out its first round of requests.
     *
     * <p>The stagger exists so N tiles do not hit the agency in one burst, but
     * it must not be a slice of the period: at five minutes and sixteen tiles
     * the last cell would sit blank for most of five minutes before its first
     * picture. Spread the opening round over a few seconds, then let each tile
     * settle onto its own period.
     */
    private static final long STAGGER_MS = 4_000;

    /**
     * What the wall shows, as count/interval pairs. A count of 0 means the
     * favourites wall, where the interval does not apply.
     *
     * <p>Presets rather than three separate controls because the header is one
     * row and these are the combinations that are actually useful: the counts
     * are the ones that tile cleanly, and an interval below half a minute
     * re-ranks faster than a driver crosses anything.
     */
    // Twelve goes after the nines and before the sixteens so that the indices
    // below it do not move: the chosen preset is held by index, and renumbering
    // would silently change the wall of anyone who had one set.
    private static final int[] PRESET_COUNT = {0, 4, 4, 9, 9, 9, 12, 12, 16, 16};
    private static final long[] PRESET_MS = {
            0L, 30000L, 60000L, 30000L, 60000L, 300000L, 60000L, 300000L,
            60000L, 300000L};

    /** Index into the presets above. 0 is favourites, which is the default. */
    private int preset;

    /** The cameras on the wall right now, for incumbency and change detection. */
    private final List<Camera> shown = new ArrayList<>();

    /** Columns in use right now. Recomputed from the pane's real width, never
     *  from the device: the same pane is half the screen or all of it. */
    private int columns = 2;
    /** Last measured grid box, so a rebuild can lay out without waiting for a pass. */
    private int gridW, gridH;
    private final float density;
    private final Button wideButton;
    private final Button sourceButton;
    /** True while the pane has been widened to the whole screen. */
    private boolean wide;

    public WallView(Context pluginContext, Context uiContext, CameraStore store,
            Favorites favorites, Host host) {
        this.pluginContext = pluginContext;
        this.store = store;
        this.favorites = favorites;
        this.host = host;

        this.page = PluginLayoutInflater.inflate(pluginContext,
                R.layout.wall_page, null);
        this.grid = page.findViewById(
                R.id.wall_grid);
        this.empty = page.findViewById(
                R.id.wall_empty);
        this.subtitle = page.findViewById(
                R.id.wall_subtitle);

        this.density = uiContext.getResources().getDisplayMetrics().density;

        // Width is a property of the Pane, which this view does not own, so the
        // button only reports the operator's wish and lets the plugin rebuild.
        this.wideButton = page.findViewById(R.id.btn_wall_wide);
        this.wideButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                wide = !wide;
                wideButton.setText(wide
                        ? R.string.wall_collapse : R.string.wall_expand);
                host.onWideToggled(wide);
            }
        });

        // One button, not a row of spinners: the header is deliberately a single
        // line, and every line of chrome above the wall is a tile the operator
        // does not get.
        this.sourceButton = page.findViewById(R.id.btn_wall_source);
        this.sourceButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askForSource();
            }
        });

        // Room for the largest grid plus a couple, so a tile is never evicted
        // while it is still on screen -- that would flash it back to blank on
        // every refresh.
        this.fetcher = new StillFetcher(WallLayout.MAX_TILES + 3);

        // The column width is only known once the grid has been measured, and it
        // changes when the operator drags the pane edge, so size the pictures from
        // the real width every layout pass instead of guessing in the XML.
        this.grid.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b,
                    int ol, int ot, int or, int ob) {
                final View box = (View) grid.getParent();
                final int w = r - l;
                final int h = box != null ? box.getHeight() : b - t;
                if (w == gridW && h == gridH)
                    return;
                gridW = w;
                gridH = h;
                if (!open || tiles.isEmpty())
                    return;
                // Not inline: adding children during a layout pass leaves them
                // unmeasured, and the grid's own bounds do not change, so no
                // second pass ever comes and the wall stays blank. Rebuild once
                // this pass has finished instead.
                grid.post(new Runnable() {
                    @Override
                    public void run() {
                        if (open)
                            rebuild();
                    }
                });
            }
        });
    }

    /** Column count for {@code n} tiles in the grid; see {@link WallLayout}. */
    private int chooseColumns(int w, int h, int n) {
        return WallLayout.chooseColumns(w, h, n, MAX_COLUMNS,
                (int) (MIN_TILE_W_DP * density), TILE_MARGIN_PX);
    }

    /**
     * Place one tile and size its picture.
     *
     * <p>Every cell is the same size and holds the camera's own 16:9, so a short
     * last row leaves a gap rather than stretching to fill it. Widening those
     * tiles without making them taller was the obvious-looking trick and it is
     * wrong: the picture keeps its shape, so centerCrop answers a cell twice as
     * wide by throwing away half the height. A gap costs nothing; a cropped
     * camera costs the operator the top and bottom of the scene.
     */
    private GridLayout.LayoutParams cell(int index, int cellW, int rowH,
            int start) {
        // The column is passed in rather than taken as index % columns, because
        // a centred last row does not start at column zero.
        final GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(index / columns),
                GridLayout.spec(start));
        lp.width = cellW - TILE_MARGIN_PX * 2;
        lp.height = rowH;
        lp.setMargins(TILE_MARGIN_PX, TILE_MARGIN_PX,
                TILE_MARGIN_PX, TILE_MARGIN_PX);
        return lp;
    }

    public View page() {
        return page;
    }

    public boolean isOpen() {
        return open;
    }

    /** True while the operator has asked for the full-width pane. */
    public boolean isWide() {
        return wide;
    }

    /** Build tiles from the current favourites and start their timers. */
    public void open() {
        if (open)
            return;
        open = true;
        rebuild();
        scheduleReRank();
    }

    /**
     * Stop every timer and drop every frame.
     *
     * <p>Called when the page is closed or the drop-down goes away. The timers are
     * owned here and not by a Tool on purpose: ATAK ends the active tool whenever
     * another starts or a pane opens, and a wall that stops refreshing because the
     * operator tapped something else on the map is not a wall.
     */
    public void close() {
        open = false;
        handler.removeCallbacks(reRank);
        // The next open starts at half width, which is what the pane will be.
        wide = false;
        wideButton.setText(R.string.wall_expand);
        for (int i = 0; i < tiles.size(); i++)
            tiles.get(i).stop();
        tiles.clear();
        shown.clear();
        grid.removeAllViews();
        fetcher.clear();
    }

    /** Favourites changed while the page is open. */
    public void refreshMembership() {
        if (open)
            rebuild();
    }

    /**
     * The point the wall ranks from has moved: the operator dropped, dragged or
     * cleared the Suggest marker.
     *
     * <p>Same rule the timer uses -- rebuild only if the set of cameras really
     * changed. Nudging the marker a few feet must not tear down every tile's
     * running fetch, and a wall that blinks whenever the marker twitches is
     * worse than one that waits a moment. When the set holds, only the caption
     * needs to catch up, since what it is ranking from may still have changed.
     */
    public void originMoved() {
        if (!open || PRESET_COUNT[preset] == 0)
            return;
        final List<Camera> all = resolveSource();
        if (!WallRanking.sameWall(shown, all))
            rebuild();
        else
            updateSubtitle(shown.size(), all.size());
    }

    /** How many cameras are up, out of how many, and how often they refresh. */
    private void updateSubtitle(int showing, int total) {
        final boolean toSuggestion = PRESET_COUNT[preset] != 0
                && host.rankingFromSuggestion();
        if (total > showing)
            subtitle.setText(pluginContext.getString(
                    toSuggestion ? R.string.wall_subtitle_capped_suggest
                            : R.string.wall_subtitle_capped,
                    showing, total, periodMs / 1000));
        else
            subtitle.setText(pluginContext.getString(
                    toSuggestion ? R.string.wall_subtitle_suggest
                            : R.string.wall_subtitle,
                    showing, periodMs / 1000));
    }

    private void rebuild() {
        for (int i = 0; i < tiles.size(); i++)
            tiles.get(i).stop();
        tiles.clear();
        grid.removeAllViews();

        final List<Camera> all = resolveSource();
        final List<Camera> chosen = all.subList(0,
                WallLayout.visibleTiles(all.size()));
        // Remember what is up, so the next ranking knows which cameras are
        // incumbent and whether anything actually changed.
        shown.clear();
        shown.addAll(chosen);
        if (chosen.isEmpty()) {
            empty.setVisibility(View.VISIBLE);
            grid.setVisibility(View.GONE);
            subtitle.setText(pluginContext.getString(
                    R.string.wall_subtitle_empty));
            return;
        }
        empty.setVisibility(View.GONE);
        grid.setVisibility(View.VISIBLE);
        updateSubtitle(chosen.size(), all.size());

        final int n = chosen.size();

        // Columns first, then the tile size that column count actually yields in
        // the measured box, then one row height for the lot. Sizing every picture
        // here rather than in the layout is what lets the wall reflow when the
        // pane changes shape.
        columns = chooseColumns(gridW, gridH, n);
        grid.setColumnCount(columns);

        // The first rebuild runs before the grid has ever been measured, so fall
        // back to a legible tile rather than WRAP_CONTENT: the tile's picture is
        // match_parent, which collapses to nothing inside a wrap_content cell and
        // leaves the operator a blank wall. The layout listener corrects this as
        // soon as a real width exists.
        //
        // Cells take the shape of the box, not of 16:9. The wall used to size a
        // 16:9 tile and hand the difference back as padding, which is where the
        // empty band above the tiles on a narrow pane and the empty columns
        // either side on a wide one both came from. See WallLayout#cellHeight.
        final boolean fills = WallLayout.fills(gridW, gridH, n, columns,
                (int) (MIN_TILE_W_DP * density));
        final int cellW;
        final int rowH;
        if (!fills) {
            // Too small to lay out legibly: 16:9 on width, and let it scroll.
            // Stretching cells to fill a box the content has already overflowed
            // would only squash them.
            cellW = gridW > 0
                    ? WallLayout.tileWidth(gridW, gridH, n, columns,
                            TILE_MARGIN_PX)
                    : (int) (MIN_TILE_W_DP * density);
            rowH = (cellW - TILE_MARGIN_PX * 2)
                    * TILE_ASPECT_H / TILE_ASPECT_W;
        } else {
            cellW = gridW / columns;
            rowH = WallLayout.cellHeight(gridH, n, columns, TILE_MARGIN_PX)
                    - TILE_MARGIN_PX * 2;
        }

        // No slack left to centre: the cells have taken all of it.
        grid.setPadding(0, 0, 0, 0);

        for (int i = 0; i < n; i++) {
            final Camera c = chosen.get(i);
            final View v = PluginLayoutInflater.inflate(pluginContext,
                    R.layout.wall_tile, null);

            // A short last row is centred and the spare cells left empty.
            // Stretching the stragglers to fill them made one camera several
            // times the width of its neighbours, which read as a bug rather
            // than as emphasis.
            final int start = fills
                    ? WallLayout.columnStart(n, columns, i)
                    : i % columns;
            v.setLayoutParams(cell(i, cellW, rowH, start));

            final Tile t = new Tile(c, v);
            tiles.add(t);
            grid.addView(v);

            // Each tile gets its own slice of the opening window, so N tiles
            // spread their requests instead of hitting the agency in one burst.
            // Capped: see STAGGER_MS. A slice of a long period would leave the
            // last cells blank for minutes.
            t.start((Math.min(periodMs, STAGGER_MS) / n) * i);
        }
    }

    /**
     * Favourites are stored as bare ids and deliberately span states, so resolve
     * them against every state currently loaded. An id whose state is not loaded
     * simply does not appear -- better a short wall than a grid of placeholders
     * for cameras we cannot describe.
     */
    private List<Camera> resolveFavorites() {
        final List<Camera> out = new ArrayList<>();
        final Set<String> ids = favorites.ids();
        if (ids.isEmpty())
            return out;
        final List<Camera> everywhere = store.everywhere();
        for (int i = 0; i < everywhere.size(); i++) {
            final Camera c = everywhere.get(i);
            if (ids.contains(c.id))
                out.add(c);
        }
        return out;
    }

    /** Whichever list the current preset calls for. */
    private List<Camera> resolveSource() {
        final int count = PRESET_COUNT[preset];
        if (count == 0)
            return resolveFavorites();
        final double[] origin = host.wallOrigin();
        // No fix and no map centre means no "nearest". An empty wall says so
        // through the usual empty state rather than guessing at an origin.
        if (origin == null)
            return new ArrayList<>();
        return WallRanking.nearest(store.everywhere(), origin[0], origin[1],
                count, shown, WallRanking.DEFAULT_HYSTERESIS_M);
    }

    /**
     * Re-rank a nearest wall as the operator moves.
     *
     * <p>The rebuild is conditional on purpose. Re-ranking is cheap; rebuilding
     * is not, because every tile loses its running fetch and starts cold. Drive
     * a mile with no change in which cameras are closest and the wall does not
     * so much as blink.
     */
    private final Runnable reRank = new Runnable() {
        @Override
        public void run() {
            if (!open)
                return;
            if (PRESET_COUNT[preset] != 0
                    && !WallRanking.sameWall(shown, resolveSource()))
                rebuild();
            scheduleReRank();
        }
    };

    /** Arm the re-rank timer, if the current preset wants one. */
    private void scheduleReRank() {
        handler.removeCallbacks(reRank);
        final long every = PRESET_MS[preset];
        if (open && every > 0)
            handler.postDelayed(reRank, every);
    }

    /** Label for the header button: the wall's source, at a glance. */
    private String sourceLabel() {
        if (PRESET_COUNT[preset] == 0)
            return pluginContext.getString(R.string.wall_source_favorites);
        return pluginContext.getString(R.string.wall_source_nearest,
                PRESET_COUNT[preset], PRESET_MS[preset] / 1000);
    }

    /** Ask which wall to show. */
    private void askForSource() {
        final String[] labels = new String[PRESET_COUNT.length];
        for (int i = 0; i < labels.length; i++)
            labels[i] = PRESET_COUNT[i] == 0
                    ? pluginContext.getString(R.string.wall_source_favorites)
                    : pluginContext.getString(R.string.wall_source_nearest,
                            PRESET_COUNT[i], PRESET_MS[i] / 1000);

        // Resolve the title against the PLUGIN's resources, not the dialog's
        // context. The dialog is built on ATAK's context so that it has an
        // Activity to attach to, and setTitle(int) would look a plugin resource
        // id up in ATAK's table, where it means something else entirely -- it
        // came out as the literal text "#ff92a844", which is whatever colour
        // happens to live at that id in the host.
        new AlertDialog.Builder(host.uiContext())
                .setTitle(pluginContext.getString(R.string.wall_source_title))
                .setSingleChoiceItems(labels, preset,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                d.dismiss();
                                usePreset(which);
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Switch the wall to {@code which} and redraw it. */
    private void usePreset(int which) {
        if (which < 0 || which >= PRESET_COUNT.length || which == preset)
            return;
        preset = which;
        // The preset's interval is the wall's tempo: it drives the pictures as
        // well as the re-ranking. Favourites carries 0, which means "no
        // re-rank", not "never refresh", so it falls back to the default.
        periodMs = PRESET_MS[preset] > 0 ? PRESET_MS[preset] : DEFAULT_PERIOD_MS;
        sourceButton.setText(sourceLabel());
        // Changing source drops incumbency: the old wall has no claim on the
        // tiles of the new one.
        shown.clear();
        if (open) {
            rebuild();
            scheduleReRank();
        }
    }

    /** One cell: its camera, its views, and its own repeating timer. */
    private final class Tile {
        private final Camera camera;
        private final View view;
        private final ImageView image;
        private final TextView label;
        private final TextView badge;

        private long lastGoodAt;
        private boolean running;

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!running || !open)
                    return;
                fetchOnce();
                handler.postDelayed(this, periodMs);
            }
        };

        Tile(Camera c, View v) {
            this.camera = c;
            this.view = v;
            this.image = v.findViewById(
                    R.id.tile_image);
            this.label = v.findViewById(
                    R.id.tile_label);
            this.badge = v.findViewById(
                    R.id.tile_badge);

            label.setText(c.label());
            // Tagged so a slow answer for a camera that has since been replaced in
            // this cell cannot paint over the camera that replaced it.
            image.setTag(c.id);

            v.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View ignored) {
                    host.onTileTapped(camera);
                }
            });

            final Bitmap warm = fetcher.cached(c.id);
            if (warm != null)
                image.setImageBitmap(warm);
        }

        void start(long initialDelayMs) {
            running = true;
            handler.postDelayed(tick, initialDelayMs);
        }

        void stop() {
            running = false;
            handler.removeCallbacks(tick);
            image.setImageDrawable(null);
        }

        /**
         * One refresh.
         *
         * <p>An offline camera is not fetched at all. The dynamic shard already
         * carries that flag and the pane already polls it every few seconds, so the
         * wall gets liveness for free and skips the request -- no probe, no timeout,
         * no waiting on a camera the publisher has already told us is down.
         */
        private void fetchOnce() {
            if (camera.offline) {
                badge.setVisibility(View.VISIBLE);
                badge.setText(R.string.wall_offline);
                return;
            }
            store.liveImageUrl(camera, new CameraStore.UrlCallback() {
                @Override
                public void onUrl(String url) {
                    if (!running || !open)
                        return;
                    if (url == null || url.isEmpty()) {
                        markStale("no picture");
                        return;
                    }
                    fetcher.fetch(url, camera.id, TILE_SAMPLE, new StillFetcher.Callback() {
                        @Override
                        public void onBitmap(String key, Bitmap bm) {
                            if (!running || !open)
                                return;
                            // The cell may have been rebuilt onto another camera
                            // while this was in flight.
                            if (!key.equals(image.getTag()))
                                return;
                            image.setImageBitmap(bm);
                            lastGoodAt = System.currentTimeMillis();
                            badge.setVisibility(View.GONE);
                        }

                        @Override
                        public void onError(String key, String error) {
                            if (!running || !open)
                                return;
                            if (!key.equals(image.getTag()))
                                return;
                            Log.d(TAG, "tile " + key + ": " + error);
                            markStale(error);
                        }
                    });
                }
            });
        }

        /**
         * Keep the last good picture and say how old it is.
         *
         * <p>Roadside cameras drop frames constantly. Blanking the tile on a failed
         * refresh reads as "the plugin is broken"; a picture with an age on it reads
         * as what it is.
         */
        private void markStale(String why) {
            badge.setVisibility(View.VISIBLE);
            if (lastGoodAt == 0) {
                badge.setText(R.string.wall_no_picture);
                return;
            }
            final long ageMs = System.currentTimeMillis() - lastGoodAt;
            if (ageMs < STALE_AFTER_MS) {
                badge.setVisibility(View.GONE);
                return;
            }
            badge.setText(pluginContext.getString(
                    R.string.wall_stale,
                    ageMs / 60_000));
        }
    }
}

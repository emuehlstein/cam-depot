# Ashcam (USGS VolcView) -> Cam Depot

## Scripts
- `ashcam_publisher.py` — pulls https://volcview.wr.usgs.gov/ashcam-api/webcamApi/webcams
  and emits a format-1 catalog under `--out` (default `test-catalog`). Merges the
  production shards for affected states unless `--no-merge`.
- `test_ashcam_feeds.py` — HEADs every generated ashcam `still` URL, buckets image age,
  and cross-checks the generated `off` flag against reality.

## Feed verification — 2026-12-14, all 372 generated cameras
- 238 carry a `still` URL -> **238/238 HTTP 200**, zero 404s, zero connection errors.
- 134 ship with an empty `still`: the source API returns `currentImageUrl: null`
  (all `hasImages: "N"`; FAA/AVCAMS sites that only expose a viewer page, not an image).
- Image age of the 238: <1h 180 · 1-6h 5 · 6-24h 30 · 1-7d 5 · 7-30d 16 · >30d 2.
- **`off` flag is exact:** 215 marked online, 215 actually fresh (<24h).
  0 false-online, 0 false-offline. The `lastImageTimestamp > 24h` heuristic holds.
- Content: random 25 full GETs -> 24/25 complete JPEGs, 640x480 to 2016x1512.
  The one failure (`rainier-sunrise`, 1.4 MB) was a truncated EOI — caught mid-write
  server-side, benign.
- Do NOT guess image URLs. An earlier spot-check 404'd on `spurrCPKT-E` /
  `redoubtCI-W` because the path was inferred; the API's `currentImageUrl` values work.

## OPEN DECISION (Eric, 2026-12-14 — parked)
The 134 image-less cameras. Currently shipped with `off=1`, so hidden by default,
but they inflate the AK count and render as dead pins if the filter is unchecked.
Options: (a) drop them from the catalog, (b) keep as position-only markers since
they are real FAA sites with an `externalUrl` viewer page. Not decided.

## Also unresolved before any upstream PR
Prod catalog already carries 2,280 FAA cameras including AK, so the 229 `faaInd=Y`
ashcam entries likely duplicate them. Needs either an AVO/USGS-only subset or
position-based dedup.

## Build recipe (MuehlMini)

    JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
    # /usr/libexec/java_home finds nothing; brew --prefix may fail offline — use literal path
    cp ~/src/map-depot/local.properties .          # sdk.dir + sdk.path=~/src/atak-civ-sdk-5.8
    keytool -genkeypair -keystore app/build/android_keystore \
      -storepass tnttnt -keypass tnttnt -alias wintec_mapping \
      -dname CN=camdepot-dev -keyalg RSA -keysize 2048 -validity 10000
    ./gradlew assembleCivDebug -x lint

## Branch layout
- `9a6fcb7` ETL + generated test catalog
- `231b079` **TEST ONLY** — DEFAULT_BASE_URL -> fork raw catalog.
  Drop this commit before upstreaming; real base is https://mapdepot.takwerx.org/camdepot

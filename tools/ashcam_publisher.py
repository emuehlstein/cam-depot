#!/usr/bin/env python3
"""Ashcam -> Cam Depot catalog ETL.

Pulls the USGS VolcView Ashcam webcam list and emits a Cam Depot format-1
test catalog (catalog.json + static/dynamic/images shards), merged with the
production shards for the affected states so the new cameras can be tested
alongside the existing FAA/DOT coverage.

Source: https://volcview.wr.usgs.gov/ashcam-api/webcamApi/webcams
USGS data is public domain (17 USC 105). FAA-hosted cams carry faaInd=Y.

Usage:
  python3 tools/ashcam_publisher.py --out test-catalog [--no-merge]
"""
import argparse, gzip, json, sys, time, urllib.request

ASHCAM = "https://volcview.wr.usgs.gov/ashcam-api/webcamApi/webcams"
PROD = "https://mapdepot.takwerx.org/camdepot"
PROVIDER = "USGS Ashcam"
STALE_SEC = 24 * 3600          # no image in 24 h => offline

# Cascades / HI / WY assignments by volcano name; everything else by box.
VOLC_STATE = {
    "Mount Rainier": "WA", "Mount St. Helens": "WA", "Mount Baker": "WA",
    "Mount Adams": "WA", "Glacier Peak": "WA",
    "Mount Hood": "OR", "Three Sisters": "OR", "Newberry": "OR",
    "Crater Lake": "OR", "Mount Jefferson": "OR",
    "Kilauea": "HI", "Mauna Loa": "HI", "Hualalai": "HI", "Haleakala": "HI",
    "Yellowstone": "WY",
    "Mount Shasta": "CA", "Lassen Volcanic Center": "CA", "Medicine Lake": "CA",
}

def fetch(url, binary=False):
    req = urllib.request.Request(url, headers={"User-Agent": "camdepot-ashcam-etl"})
    with urllib.request.urlopen(req, timeout=60) as r:
        b = r.read()
    return b if binary else json.loads(b)

def fetch_shard(url):
    try:
        return json.loads(gzip.decompress(fetch(url, binary=True)))
    except Exception as e:
        print(f"  (no prod shard at {url}: {e})")
        return None

def state_of(c):
    v = c.get("vName") or ""
    if v in VOLC_STATE:
        return VOLC_STATE[v]
    la, lo = c["latitude"], c["longitude"]
    if la > 50 and (lo < -125 or lo > 165):  return "AK"
    if 18 < la < 23 and -161 < lo < -154:    return "HI"
    if 13 < la < 21 and 144 < lo < 147:      return "MP"
    if 43 < la < 46 and -112 < lo < -109:    return "WY"
    if la >= 45.75 and -125 < lo < -116:     return "WA"
    if 42 <= la < 45.75 and -125 < lo < -116:return "OR"
    if 40 <= la < 42 and -125 < lo < -116:   return "CA"
    return None

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="test-catalog")
    ap.add_argument("--no-merge", action="store_true",
                    help="emit only ashcam cameras, skip prod shard merge")
    args = ap.parse_args()
    import os
    for d in ("static", "dynamic", "images"):
        os.makedirs(f"{args.out}/{d}", exist_ok=True)

    now = time.time()
    cams = fetch(ASHCAM)["webcams"]
    print(f"ashcam reports {len(cams)} webcams")

    by_state = {}
    skipped_nocoord, skipped_nostate = 0, 0
    for c in cams:
        if not c["latitude"] and not c["longitude"]:
            skipped_nocoord += 1
            continue
        st = state_of(c)
        if not st:
            skipped_nostate += 1
            print(f"  unmapped: {c['webcamCode']} @ {c['latitude']},{c['longitude']} vName={c.get('vName')}")
            continue
        still = c.get("currentImageUrl") or ""
        if not still.startswith("https://"):
            still = ""
        stale = (now - (c.get("lastImageTimestamp") or 0)) > STALE_SEC
        rec = {
            "id": "ashcam-" + c["webcamCode"],
            "n": c["webcamName"],
            "h": "USGS Ashcam" + (" / FAA" if c.get("faaInd") == "Y" else ""),
            "lat": c["latitude"], "lon": c["longitude"],
            "co": c.get("vName") or "No volcano assigned",
            "st": st, "pr": PROVIDER,
            "sp": "FAA" if c.get("faaInd") == "Y" else "USGS",
            "ptz": 0, "fire": 0, "stream": "", "still": still,
        }
        dyn = {"id": rec["id"],
               "p": c.get("bearingDeg"), "t": None, "f": None,
               "off": 1 if (stale or c.get("hasImages") != "Y") else 0}
        by_state.setdefault(st, {"static": [], "dynamic": []})
        by_state[st]["static"].append(rec)
        by_state[st]["dynamic"].append(dyn)
    print(f"skipped: {skipped_nocoord} without coordinates, {skipped_nostate} unmapped")

    states_out, providers = [], {}
    total = 0
    for st in sorted(by_state):
        stat, dyn = by_state[st]["static"], by_state[st]["dynamic"]
        imgs = {}
        if not args.no_merge:
            ps = fetch_shard(f"{PROD}/static/{st}.json.gz")
            pd = fetch_shard(f"{PROD}/dynamic/{st}.json.gz")
            pi = fetch_shard(f"{PROD}/images/{st}.json.gz")
            if ps: stat = ps + stat
            if pd: dyn = pd + dyn
            if pi: imgs = pi
        for name, data in (("static", stat), ("dynamic", dyn), ("images", imgs)):
            with open(f"{args.out}/{name}/{st}.json.gz", "wb") as f:
                f.write(gzip.compress(json.dumps(data, separators=(",", ":")).encode()))
        counties = sorted({r["co"] for r in stat if r.get("co")})
        fire = sum(1 for r in stat if r.get("fire"))
        states_out.append({"st": st, "cameras": len(stat), "fire": fire,
                           "counties": counties})
        for r in stat:
            p = providers.setdefault(r["pr"], {"id": r["pr"], "cameras": 0,
                                               "fire": 0, "states": set()})
            p["cameras"] += 1
            p["fire"] += 1 if r.get("fire") else 0
            p["states"].add(st)
        total += len(stat)
        print(f"  {st}: {len(stat)} cameras ({len([r for r in stat if r['pr']==PROVIDER])} ashcam)")

    prod_cat = {} if args.no_merge else fetch(f"{PROD}/catalog.json")
    cat = {
        "format": 1,
        "generated": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "source": "USGS VolcView Ashcam (test catalog, merged with prod shards for affected states)",
        "image_base": prod_cat.get("image_base", ""),
        "image_pattern": prod_cat.get("image_pattern", ""),
        "image_live": prod_cat.get("image_live", ""),
        # intentionally empty: fall back to dynamic/<ST>.json.gz shards so the
        # ashcam bearings load (the live feed does not know these cameras yet)
        "dynamic_base": "",
        "counts": {"cameras": total},
        "states": states_out,
        "providers": [dict(p, states=sorted(p["states"]))
                      for p in sorted(providers.values(),
                                      key=lambda p: -p["cameras"])],
    }
    ash = [p for p in cat["providers"] if p["id"] == PROVIDER][0]
    ash["attribution"] = "U.S. Geological Survey Volcano Hazards Program, VolcView Ashcam"
    ash["license"] = "Public domain (USGS)"
    ash["license_url"] = "https://www.usgs.gov/information-policies-and-instructions/copyrights-and-credits"
    with open(f"{args.out}/catalog.json", "w") as f:
        json.dump(cat, f, indent=1)
    print(f"wrote {args.out}/catalog.json — {total} cameras across {len(states_out)} states")

if __name__ == "__main__":
    sys.exit(main())

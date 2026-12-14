#!/usr/bin/env python3
import gzip, json, urllib.request, concurrent.futures, time, email.utils, collections, glob

now = time.time()
cams = []
for f in glob.glob('test-catalog/static/*.json.gz'):
    for c in json.load(gzip.open(f)):
        if c['pr'] == 'USGS Ashcam':
            cams.append(c)
dyn = {}
for f in glob.glob('test-catalog/dynamic/*.json.gz'):
    for d in json.load(gzip.open(f)):
        dyn[d['id']] = d
print('testing', len(cams), 'ashcam still URLs')

def probe(c):
    url = c['still']
    if not url:
        return (c, None, None, 'no-url')
    req = urllib.request.Request(url, method='HEAD',
          headers={'User-Agent':'camdepot-feed-test'})
    try:
        with urllib.request.urlopen(req, timeout=25) as r:
            lm = r.headers.get('last-modified')
            age = None
            if lm:
                age = (now - email.utils.parsedate_to_datetime(lm).timestamp())/3600
            return (c, r.status, age, int(r.headers.get('content-length') or 0))
    except urllib.error.HTTPError as e:
        return (c, e.code, None, 'http-err')
    except Exception as e:
        return (c, None, None, type(e).__name__)

res = []
with concurrent.futures.ThreadPoolExecutor(max_workers=12) as ex:
    for r in ex.map(probe, cams):
        res.append(r)

ok = [r for r in res if r[1] == 200]
bad = [r for r in res if r[1] != 200]
print(f'HTTP 200: {len(ok)}  non-200/err: {len(bad)}')
print('failure modes:', collections.Counter(str(r[1]) + '/' + str(r[3]) for r in bad))

def bucket(a):
    if a is None: return 'no last-modified'
    if a < 1: return '<1h (live)'
    if a < 6: return '1-6h'
    if a < 24: return '6-24h'
    if a < 24*7: return '1-7d'
    if a < 24*30: return '7-30d'
    return '>30d (dead)'
b = collections.Counter(bucket(r[2]) for r in ok)
for k in ['<1h (live)','1-6h','6-24h','1-7d','7-30d','>30d (dead)','no last-modified']:
    if b.get(k): print(f'  {k}: {b[k]}')

# agreement with our off flag
fresh_live = {r[0]['id'] for r in ok if r[2] is not None and r[2] < 24}
flag_on = {c['id'] for c in cams if dyn.get(c['id'],{}).get('off') == 0}
print()
print('our off=0 (claimed online):', len(flag_on))
print('actually fresh image <24h:', len(fresh_live))
print('claimed online but image stale/404:', len(flag_on - fresh_live))
print('claimed offline but image fresh:', len(fresh_live - flag_on))
print()
print('sample of claimed-online-but-dead:')
for i in sorted(flag_on - fresh_live)[:12]:
    r = [x for x in res if x[0]['id']==i][0]
    print(f'  {i}  http={r[1]} age_h={round(r[2],1) if r[2] else r[3]}')
print()
print('sample of good live feeds:')
for r in sorted([r for r in ok if r[2] is not None and r[2] < 2], key=lambda r: r[2])[:10]:
    print(f"  {r[0]['id']:34s} age={r[2]*60:5.0f}min  {r[3]/1024:6.0f}KB  {r[0]['co']}")

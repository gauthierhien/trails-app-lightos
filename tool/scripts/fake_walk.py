#!/usr/bin/env python3
"""Replay a GPX as a walk on the emulator's fake GPS, for testing Follow.

  adb forward tcp:8090 tcp:8090
  python3 tool/scripts/fake_walk.py track.gpx [--speed 50] [--interval 2] [--reverse] [--offset-m 0]

--speed multiplies walking pace (4.5 km/h); positions are posted every --interval seconds of real
time. The emulator answers 409 while no tool holds a location lease: open Follow first.
--offset-m shifts every point north, to test "off track".
"""
import argparse, math, re, sys, time, urllib.request, urllib.error

p = argparse.ArgumentParser()
p.add_argument("gpx"); p.add_argument("--speed", type=float, default=50.0)
p.add_argument("--interval", type=float, default=2.0); p.add_argument("--reverse", action="store_true")
p.add_argument("--offset-m", type=float, default=0.0); p.add_argument("--from-km", type=float, default=0.0)
p.add_argument("--to-km", type=float, default=1e9)
p.add_argument("--port", type=int, default=8090)
a = p.parse_args()

pts = [(float(la), float(lo)) for la, lo in re.findall(r'<(?:trkpt|rtept)[^>]*lat="([-\d.]+)"[^>]*lon="([-\d.]+)"', open(a.gpx).read())]
if a.reverse: pts.reverse()
if len(pts) < 2: sys.exit("no points")

def dist(p, q):
    r = 6371008.8; la1, la2 = map(math.radians, (p[0], q[0])); dla = la2 - la1; dlo = math.radians(q[1] - p[1])
    h = math.sin(dla / 2) ** 2 + math.cos(la1) * math.cos(la2) * math.sin(dlo / 2) ** 2
    return 2 * r * math.asin(math.sqrt(h))

cum = [0.0]
for i in range(1, len(pts)): cum.append(cum[-1] + dist(pts[i - 1], pts[i]))
step = 4.5 / 3.6 * a.speed * a.interval
d = a.from_km * 1000; end = min(cum[-1], a.to_km * 1000); i = 0
while True:
    while i < len(cum) - 2 and cum[i + 1] < d: i += 1
    t = 0 if cum[i + 1] == cum[i] else min(1, (d - cum[i]) / (cum[i + 1] - cum[i]))
    lat = pts[i][0] + (pts[i + 1][0] - pts[i][0]) * t + a.offset_m / 111_195
    lon = pts[i][1] + (pts[i + 1][1] - pts[i][1]) * t
    url = f"http://localhost:{a.port}/location/current?latitude={lat:.7f}&longitude={lon:.7f}"
    try:
        urllib.request.urlopen(urllib.request.Request(url, method="POST"), timeout=5).read()
        print(f"{d / 1000:6.2f} km  {lat:.6f},{lon:.6f}", flush=True)
    except urllib.error.HTTPError as e:
        print(f"{d / 1000:6.2f} km  HTTP {e.code} (open Follow first)", flush=True)
    except OSError as e:
        print(f"{d / 1000:6.2f} km  {e}", flush=True)
    if d >= end: break
    d = min(end, d + step); time.sleep(a.interval)

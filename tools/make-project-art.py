#!/usr/bin/env python3
"""Rasterises the two project drawings on the Classic Start Page (the inline <svg id="artMackdex"> and <svg id="artVisionpath"> in
ui/src/main/res/raw/home.html) to PNGs for the native About & Support > Projects tab, so both places show the same art.
Needs Brave or Chromium, and ImageMagick to write WebP. Usage: tools/make-project-art.py [path-to-browser]"""
import os, re, shutil, subprocess, sys, tempfile
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BROWSER = sys.argv[1] if len(sys.argv) > 1 else "brave-browser"
home = open(os.path.join(ROOT, "ui/src/main/res/raw/home.html")).read()
W, H, SCALE = 300, 200, 3
with tempfile.TemporaryDirectory() as tmp:
    for svg_id, out in (("artMackdex", "proj_mackdex.webp"), ("artVisionpath", "proj_visionpath.webp")):
        m = re.search(r'<svg class="art" id="%s".*?</svg>' % svg_id, home, re.S)
        if not m: sys.exit("missing " + svg_id)
        svg = m.group(0).replace('<svg class="art"', '<svg xmlns="http://www.w3.org/2000/svg" width="%d" height="%d"' % (W, H), 1)
        html = os.path.join(tmp, svg_id + ".html")
        open(html, "w").write('<!doctype html><meta charset="utf-8"><style>html,body{margin:0;background:transparent}</style>' + svg)
        dst = os.path.join(ROOT, "ui/src/main/res/drawable-nodpi", out)
        subprocess.run([BROWSER, "--headless=new", "--no-sandbox", "--disable-gpu", "--hide-scrollbars", "--default-background-color=00000000",
                        "--force-device-scale-factor=%d" % SCALE, "--window-size=%d,%d" % (W, H), "--screenshot=" + os.path.join(tmp, svg_id + ".png"), "file://" + html],
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        subprocess.run(["convert", os.path.join(tmp, svg_id + ".png"), "-quality", "90", dst], check=True)  # ImageMagick
        # the Material You page shows the same drawing in its project sidebar (it has no copy of the SVG)
        shutil.copyfile(dst, os.path.join(ROOT, "ui/src/main/assets/material-you/images", out))
        print("wrote", out)

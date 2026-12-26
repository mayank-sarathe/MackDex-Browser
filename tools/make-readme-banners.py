#!/usr/bin/env python3
"""Draws the section banners used by README.md (docs/readme/sec_*.png) in Mack's own look:
the Start Page's dark navy-to-plum background, its blue / lilac / coral accents, uppercase letter-spaced labels and
rounded pills, and the ribbon rings from the Mack logo. Needs Brave or Chromium to rasterise and ImageMagick to write WebP.
Usage: tools/make-readme-banners.py [path-to-browser]"""
import base64, os, subprocess, sys, tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "docs", "readme")
def _logo_on_transparent():
    """brand_logo.png has an opaque near-white background; turn the white into transparency so the ribbon sits on the dark card."""
    import io
    from PIL import Image
    im = Image.open(os.path.join(ROOT, "ui/src/main/res/drawable-nodpi/brand_logo.png")).convert("RGB")
    out = Image.new("RGBA", im.size)
    src, dst = im.load(), out.load()
    for y in range(im.size[1]):
        for x in range(im.size[0]):
            r, g, b = src[x, y]
            a = max(255 - r, 255 - g, 255 - b)
            a = 0 if a < 10 else min(255, int(a * 1.25))
            if a == 0:
                dst[x, y] = (0, 0, 0, 0)
            else:
                k = a / 255.0
                dst[x, y] = tuple(max(0, min(255, int((c - 255 * (1 - k)) / k))) for c in (r, g, b)) + (a,)
    buf = io.BytesIO(); out.save(buf, "PNG")
    return base64.b64encode(buf.getvalue()).decode()

LOGO = _logo_on_transparent()
BROWSER = sys.argv[1] if len(sys.argv) > 1 else "brave-browser"

BANNERS = [  # file, number, label, title
    ("sec_why", "01", "WHY MACK", "A desktop browser for Android."),
    ("sec_different", "02", "WHAT MAKES MACK DIFFERENT", "Share. Download. Block."),
    ("sec_features", "03", "WHAT YOU GET", "Everything a real browser needs."),
    ("sec_screens", "04", "SCREENSHOTS", "See it on a real tablet."),
    ("sec_install", "05", "INSTALL", "Ready in about a minute."),
    ("sec_mackdex", "06", "WORKS WITH MACKDEX", "Better together."),
    ("sec_privacy", "07", "PRIVACY", "Your data stays yours."),
    ("sec_limits", "08", "HONEST LIMITS", "What does not work yet."),
    ("sec_support", "09", "SUPPORT MACK", "One developer, one browser."),
    ("sec_about", "10", "ABOUT THE DEVELOPER", "Who made Mack."),
]
W, H = 1200, 150

def svg(num, label, title):
    return f'''<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">
<defs>
  <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#14161d"/><stop offset=".55" stop-color="#1b1e3a"/><stop offset="1" stop-color="#2d1d44"/></linearGradient>
  <linearGradient id="pill" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#2f6bff"/><stop offset="1" stop-color="#ff7a6b"/></linearGradient>
  <linearGradient id="ring" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#7aa7ff"/><stop offset="1" stop-color="#ff7a6b"/></linearGradient>
  <radialGradient id="glow" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="#7aa7ff" stop-opacity=".28"/><stop offset="1" stop-color="#7aa7ff" stop-opacity="0"/></radialGradient>
  <clipPath id="card"><rect width="{W}" height="{H}" rx="22"/></clipPath>
</defs>
<g clip-path="url(#card)">
  <rect width="{W}" height="{H}" fill="url(#bg)"/>
  <circle cx="1040" cy="76" r="190" fill="url(#glow)"/>
  <g fill="none" stroke="url(#ring)" transform="rotate(-18 1040 76)">
    <ellipse cx="1040" cy="76" rx="250" ry="62" stroke-width="1.4" opacity=".16"/>
    <ellipse cx="1040" cy="76" rx="205" ry="50" stroke-width="1.6" opacity=".24"/>
    <ellipse cx="1040" cy="76" rx="160" ry="38" stroke-width="1.8" opacity=".36"/>
    <ellipse cx="1040" cy="76" rx="118" ry="27" stroke-width="2.4" opacity=".55"/>
  </g>
  <image href="data:image/png;base64,{LOGO}" x="978" y="14" width="124" height="124" opacity=".96"/>
</g>
<rect x=".75" y=".75" width="{W-1.5}" height="{H-1.5}" rx="21.5" fill="none" stroke="#2c3040" stroke-width="1.5"/>
<rect x="38" y="30" width="48" height="26" rx="13" fill="url(#pill)"/>
<text x="62" y="48" text-anchor="middle" font-family="Inter" font-weight="800" font-size="14" fill="#fff">{num}</text>
<text x="100" y="48" font-family="Inter" font-weight="700" font-size="13" letter-spacing="3" fill="#98a0b8">{label}</text>
<text x="38" y="105" font-family="Inter" font-weight="800" font-size="46" letter-spacing="-1" fill="#eceef6">{title}</text>
</svg>'''

os.makedirs(OUT, exist_ok=True)
with tempfile.TemporaryDirectory() as tmp:
    for name, num, label, title in BANNERS:
        html = os.path.join(tmp, name + ".html")
        open(html, "w").write(f'<!doctype html><meta charset="utf-8"><style>html,body{{margin:0;background:transparent}}</style>{svg(num, label, title)}')
        subprocess.run([BROWSER, "--headless=new", "--no-sandbox", "--disable-gpu", "--hide-scrollbars", "--default-background-color=00000000",
                        "--force-device-scale-factor=2", f"--window-size={W},{H}", f"--screenshot={os.path.join(tmp, name + '.png')}", "file://" + html],
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        subprocess.run(["convert", os.path.join(tmp, name + ".png"), "-quality", "90", os.path.join(OUT, name + ".webp")], check=True)  # ImageMagick
        print("wrote", name + ".webp")

"""Draws the climate popup's bottom line into the overlay's background, one image per MG4Dash language.

04/12, the owner's choice: "★ : Quitter  ·  Appui long : [pad, centre lit] = OFF  [pad, arrows lit] = 2ᵉ symbole", the
wheel's pad drawn without frame. SystemUI's own line (stars_exit) is emptied in every language it has, so the line
appears with the popup, in one piece, never blinking. The texts are the hvacpopup_* rows of i18n/strings.psv.

Run from the repository root after changing those rows or art/bg_base.png, then overlay/hvacpopup/build.sh:
    py -I overlay/hvacpopup/legend.py
Needs Pillow and an Android SDK (its Roboto, the car's font).
"""
import glob
import math
import os
import sys
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(ROOT, "res")
BASE = os.path.join(ROOT, "art", "bg_base.png")
PSV = os.path.join(ROOT, "..", "..", "i18n", "strings.psv")
NAME = "icon_bg_eh32_dialog_not_tai.png"

# SystemUI's languages that have their own stars_exit (decompiled SystemUI, A9 R45): all emptied
SAIC_LOCALES = ("ar bg cs da de el es es-rCL es-rMX et fi fr hr hu it iw kk-rKZ lt lv nb nl pl pt pt-rBR ro ru sk sl "
                "sr sv th tr uk vi zh-rCN zh-rHK zh-rTW").split()

W, H = 1257, 490
SP = 28                 # stars_exit's size (28 sp, density 1 on the car)
CX = 476 + 252          # centred under the cross image (iv_bg: 504 wide, from x 476)
BASELINE = 476          # SystemUI's line: bottom margin 6, padding 2, Roboto's descent
S = 4                   # supersampling
WHITE = (255, 255, 255, 255)
DIM = (0x56, 0x5C, 0x60, 255)
PAD = 46                # the pad drawing, 46 px for 31 units (-15.5 .. 15.5)
GAP_DOT = 26            # either side of the "·"
GAP_PAD = 16            # "long press:" to the first pad
GAP_EQ = 10             # pad to its "= …"
GAP_PAIR = 37           # between "= OFF" and the second pad


def roboto():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or \
        os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")
    found = sorted(glob.glob(os.path.join(sdk, "platforms", "*", "data", "fonts", "Roboto-Regular.ttf")))
    if not found:
        sys.exit("Roboto-Regular.ttf not found in the Android SDK (set ANDROID_HOME)")
    return found[-1]


FONT = roboto()


def font(sz):
    return ImageFont.truetype(FONT, sz * S)


def texts():
    rows = [l.rstrip("\n").split("|") for l in open(PSV, encoding="utf-8") if l.strip()]
    langs = rows[0][1:]
    out = {lang: {} for lang in langs}
    for r in rows[1:]:
        if r[0].startswith("hvacpopup_"):
            for lang, v in zip(langs, r[1:]):
                out[lang][r[0][len("hvacpopup_"):]] = v
    return out


# ---- pieces of the line: (width, draw(d, x)) at 1x, drawn at S× ----

def text_piece(s):
    """Text; "^x" is x as a superscript (2^e: 2ᵉ); "★" drawn as a star (Roboto has none)."""
    runs = []
    i = 0
    while i < len(s):
        if s[i] == "^" and i + 1 < len(s):
            runs.append(("sup", s[i + 1])); i += 2
        elif s[i] == "★":
            runs.append(("star", "")); i += 1
        else:
            j = i
            while j < len(s) and s[j] not in "^★": j += 1
            runs.append(("txt", s[i:j])); i = j
    f, fs = font(SP), font(round(SP * .62))
    widths = []
    for kind, t in runs:
        widths.append(25 if kind == "star" else (f if kind == "txt" else fs).getlength(t) / S)

    def draw(d, x):
        for (kind, t), w in zip(runs, widths):
            if kind == "txt":
                d.text((x * S, BASELINE * S), t, font=f, fill=WHITE, anchor="ls")
            elif kind == "sup":
                d.text((x * S, (BASELINE - 9) * S), t, font=fs, fill=WHITE, anchor="ls")
            else:
                star(d, x + w / 2, BASELINE - 9.5, 11.5)
            x += w
    return sum(widths), draw


def star(d, cx, cy, r):
    pts = []
    for k in range(10):
        a = -math.pi / 2 + k * math.pi / 5
        rr = r if k % 2 == 0 else r * .42
        pts.append(((cx + rr * math.cos(a)) * S, (cy + rr * math.sin(a)) * S))
    d.polygon(pts, fill=WHITE)


def dot_piece():
    def draw(d, x):
        cx, cy = x + GAP_DOT, BASELINE - 9
        d.ellipse(((cx - 2) * S, (cy - 2) * S, (cx + 2) * S, (cy + 2) * S), fill=WHITE)
    return 2 * GAP_DOT, draw


def pad_piece(lit):
    """The wheel's pad, no frame: a key in the middle, four chevrons; [lit]: 'centre' or 'arrows' in white."""
    k = PAD / 31

    def draw(d, x):
        cx, cy = x + PAD / 2, BASELINE - 9
        P = lambda u, v: ((cx + u * k) * S, (cy + v * k) * S)
        ch = WHITE if lit == "arrows" else DIM
        key = WHITE if lit == "centre" else DIM
        w = round(2.3 * k * S)
        for rot in range(4):
            c, s = [(1, 0), (0, 1), (-1, 0), (0, -1)][rot]
            pts = [P(u * c - v * s, u * s + v * c) for u, v in ((-5, -8.6), (0, -13.4), (5, -8.6))]
            d.line(pts, fill=ch, width=w, joint="curve")
            for p in (pts[0], pts[2]):
                d.ellipse((p[0] - w / 2, p[1] - w / 2, p[0] + w / 2, p[1] + w / 2), fill=ch)
        a, b = P(-5.6, -4.7), P(5.6, 4.7)
        d.rounded_rectangle((a[0], a[1], b[0], b[1]), radius=2 * k * S, fill=key)
    return PAD, draw


def space(w):
    return w, lambda d, x: None


def line(t):
    return [text_piece(t["exit"]), dot_piece(), text_piece(t["long"]), space(GAP_PAD), pad_piece("centre"),
            space(GAP_EQ), text_piece("= " + t["off"]), space(GAP_PAIR), pad_piece("arrows"), space(GAP_EQ),
            text_piece("= " + t["second"])]


def render(base, t):
    layer = Image.new("RGBA", (W * S, H * S))
    d = ImageDraw.Draw(layer)
    pieces = line(t)
    total = sum(w for w, _ in pieces)
    if total > W - 60:
        sys.exit(f"line too long ({total:.0f} px): {t}")
    x = CX - total / 2
    for w, draw in pieces:
        draw(d, x)
        x += w
    out = base.copy()
    out.alpha_composite(layer.resize((W, H), Image.LANCZOS))
    return out, total


def strings_xml(path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    open(path, "w", encoding="utf-8", newline="\n").write(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- The climate popup's bottom line is drawn in the background (legend.py, one image per language): SystemUI's\n"
        "     own text emptied in every language it has (04/12) -->\n"
        '<resources>\n    <string name="stars_exit"></string>\n</resources>\n')


def main():
    base = Image.open(BASE).convert("RGBA")
    for lang, t in texts().items():
        img, w = render(base, t)
        d = os.path.join(RES, "mipmap-mdpi" if lang == "en" else f"mipmap-{lang}-mdpi")
        os.makedirs(d, exist_ok=True)
        img.save(os.path.join(d, NAME), optimize=True)
        print(f"{lang}: {w:.0f} px, {os.path.getsize(os.path.join(d, NAME)) // 1024} KB")
    strings_xml(os.path.join(RES, "values", "strings.xml"))
    for loc in SAIC_LOCALES:
        strings_xml(os.path.join(RES, f"values-{loc}", "strings.xml"))


if __name__ == "__main__":
    main()

"""Showroom pictures stored as another picture plus a patch (09/12, size pass).

- cabin_r*: the mirror of cabin_l* (the cabin is symmetrical) but for the right-hand drive's dashboard;
- q1_* / s1_* / t1_* (the spoiler variant): variant 0's picture but for the spoiler;
- cabin_l (night): the first 900 rows of cabin_l_tall (the day pictures differ: not taken).
For each pair, the box where they differ (more than THRESHOLD on a channel), grown by MARGIN px, is cut out of the
picture and saved as <name>_patch.webp; showroom/patches.json says, per picture, its base, whether it is mirrored and
where the patch goes. The picture itself is then deleted (--delete). The app rebuilds it: base (mirrored), then patch.
A lossless picture (the 3D positions, normals and masks: data, not colours) gets the box of every pixel that differs and
a lossless patch, so it is rebuilt bit for bit; a lossy one the box of the pixels differing by more than THRESHOLD
(the rest is the encoder's noise), grown by MARGIN, and a lossy patch. The roofs keep their own pictures.
Usage: py scripts/showroom_patches.py [--delete]
"""
import json
import os
import sys

import numpy as np
from PIL import Image

DIR = "app/src/main/assets/showroom"
THRESHOLD = 40
MARGIN = 8
QUALITY = 92
# A pair saving less than this keeps its own picture (a patch is one more decode)
MIN_SAVED = 8192


def lossless(path):
    b = open(path, "rb").read()
    i = 12
    while i + 8 <= len(b):
        if b[i:i + 4] == b"VP8L":
            return True
        n = int.from_bytes(b[i + 4:i + 8], "little")
        i += 8 + n + (n & 1)
    return False


def pairs():
    names = set(os.listdir(DIR))
    for n in sorted(names):
        if not n.endswith(".webp") or n.endswith("_patch.webp"):
            continue
        stem = n[:-5]
        if stem.startswith("cabin_r") and "_heat_" not in stem and "_paint_" not in stem:
            base = "cabin_l" + stem[len("cabin_r"):]
            if base + ".webp" in names:
                yield stem, base, True
        elif len(stem) > 2 and stem[0] in "qst" and stem[1] == "1" and stem[2] == "_" and not stem.endswith("_roof"):
            base = stem[0] + "0" + stem[2:]
            if base + ".webp" in names:
                yield stem, base, False


# Pictures that are the top rows of a taller one: name -> (base, rows)
CROPS = {"cabin_l": ("cabin_l_tall", 900)}


def main(delete):
    out = {}
    saved = 0
    todo = list(pairs()) + [(k, v[0], False) for k, v in CROPS.items() if os.path.exists(os.path.join(DIR, k + ".webp"))]
    for stem, base, mirror in todo:
        pic = Image.open(os.path.join(DIR, stem + ".webp"))
        b = Image.open(os.path.join(DIR, base + ".webp"))
        rows = CROPS[stem][1] if stem in CROPS else 0
        if rows:
            b = b.crop((0, 0, b.size[0], rows))
        if b.size != pic.size:
            continue
        mode = "RGBA" if pic.mode == "RGBA" or b.mode == "RGBA" else "RGB"
        p = np.asarray(pic.convert(mode)).astype(int)
        q = np.asarray(b.convert(mode)).astype(int)
        if mirror:
            q = q[:, ::-1]
        exact = lossless(os.path.join(DIR, stem + ".webp"))
        d = np.abs(p - q).max(axis=2)
        ys, xs = np.where(d > (0 if exact else THRESHOLD))
        margin = 0 if exact else MARGIN
        if len(xs) == 0:
            box = None
        else:
            h, w = d.shape
            box = [int(v) for v in [max(0, xs.min() - margin), max(0, ys.min() - margin), min(w, xs.max() + 1 + margin), min(h, ys.max() + 1 + margin)]]
        entry = {"base": base + ".webp", "mirror": mirror, "exact": exact}
        if rows:
            entry["rows"] = rows
        size = os.path.getsize(os.path.join(DIR, stem + ".webp"))
        if box:
            patch = pic.convert(mode).crop(box)
            if exact:
                patch.save(os.path.join(DIR, stem + "_patch.webp"), "WEBP", lossless=True, quality=100, method=6, exact=True)
            else:
                patch.save(os.path.join(DIR, stem + "_patch.webp"), "WEBP", quality=QUALITY, method=6)
            entry.update({"patch": stem + "_patch.webp", "x": int(box[0]), "y": int(box[1])})
            size -= os.path.getsize(os.path.join(DIR, stem + "_patch.webp"))
        if size < MIN_SAVED:
            if box:
                os.remove(os.path.join(DIR, stem + "_patch.webp"))
            print(f"{stem}: kept whole ({size} bytes to save only)")
            continue
        out[stem + ".webp"] = entry
        saved += size
        print(f"{stem}: base {base}{' mirrored' if mirror else ''}{' exact' if exact else ''}, patch {box}, {size} bytes saved")
        if delete:
            os.remove(os.path.join(DIR, stem + ".webp"))
    path = os.path.join(DIR, "patches.json")
    old = json.load(open(path)) if os.path.exists(path) else {}
    old.update(out)
    json.dump(old, open(path, "w", newline="\n"), indent=1, sort_keys=True)
    print(f"{saved} bytes saved")


if __name__ == "__main__":
    main("--delete" in sys.argv)

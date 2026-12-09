"""Showroom PNGs to lossless WebP (09/12, size pass), pixel for pixel.

Each PNG of app/src/main/assets/showroom is saved as lossless WebP ("exact": the colour under transparent pixels kept),
decoded back and compared with the PNG; only then is the PNG removed. ShowroomWebpTest then checks Android's decoding
of each WebP against its decoding of the PNG (app/src/testEmulator/resources/showroom_pixels.txt, taken with Android's
decoder before the change): a new conversion adds its line there the same way.
"""
import os
import sys

from PIL import Image

DIR = "app/src/main/assets/showroom"
# Kept as PNG: partly transparent pixels that Android's WebP decoder premultiplies one level apart from its PNG decoder
KEEP_PNG = {"decal_bolt.png", "decal_num.png", "q_winin_day.png", "q_winin_night.png", "s_winin_day.png", "s_winin_night.png"}


def rgba(img):
    return img.convert("RGBA").tobytes()


def main():
    before = after = 0
    for f in sorted(os.listdir(DIR)):
        if not f.endswith(".png") or f in KEEP_PNG:
            continue
        src = os.path.join(DIR, f)
        dst = src[:-4] + ".webp"
        img = Image.open(src)
        img.load()
        px = rgba(img)
        mode = "RGBA" if ("A" in img.mode or "transparency" in img.info) else "RGB"
        img.convert(mode).save(dst, "WEBP", lossless=True, quality=100, method=6, exact=True)
        back = Image.open(dst)
        back.load()
        if rgba(back) != px or back.size != img.size:
            os.remove(dst)
            sys.exit(f"{f}: pixels differ, kept as PNG")
        before += os.path.getsize(src)
        after += os.path.getsize(dst)
        os.remove(src)
    print(f"PNG {before} bytes -> WebP {after} bytes")


if __name__ == "__main__":
    main()

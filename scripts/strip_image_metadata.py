"""Strips metadata chunks from the PNG and WebP images of the app's assets, resources and overlays (09/12, size pass).

C2PA / caBX (content credentials), iTXt / tEXt / zTXt (text) and eXIf / EXIF / XMP carry nothing the app draws: the
pixels are untouched (PNG: the chunk dropped; WebP: the chunk dropped, the RIFF size and the VP8X flags fixed).
Usage: py scripts/strip_image_metadata.py [folders...]  (default: the app's assets and res, and overlay/)
"""
import os
import struct
import sys

PNG_DROP = {b"caBX", b"C2PA", b"iTXt", b"tEXt", b"zTXt", b"eXIf"}
WEBP_DROP = {b"C2PA", b"caBX", b"EXIF", b"XMP ", b"iTXt", b"tEXt"}
PNG_SIG = b"\x89PNG\r\n\x1a\n"


def strip_png(b):
    if not b.startswith(PNG_SIG):
        return b
    out, i = [PNG_SIG], 8
    while i < len(b):
        n = struct.unpack(">I", b[i:i + 4])[0]
        t = b[i + 4:i + 8]
        if t not in PNG_DROP:
            out.append(b[i:i + 12 + n])
        i += 12 + n
    return b"".join(out)


def strip_webp(b):
    if b[:4] != b"RIFF" or b[8:12] != b"WEBP":
        return b
    chunks, i = [], 12
    while i + 8 <= len(b):
        t = b[i:i + 4]
        n = struct.unpack("<I", b[i + 4:i + 8])[0]
        end = i + 8 + n + (n & 1)
        if t not in WEBP_DROP:
            chunks.append(bytearray(b[i:end]))
        i = end
    for c in chunks:
        if c[:4] == b"VP8X":
            c[8] &= ~(0x08 | 0x04) & 0xFF  # EXIF and XMP flags
    body = b"WEBP" + b"".join(chunks)
    return b"RIFF" + struct.pack("<I", len(body)) + body


def main(roots):
    changed = saved = 0
    for root in roots:
        for dp, _, fs in os.walk(root):
            for f in fs:
                p = os.path.join(dp, f)
                if f.endswith(".png"):
                    fn = strip_png
                elif f.endswith(".webp"):
                    fn = strip_webp
                else:
                    continue
                b = open(p, "rb").read()
                s = fn(b)
                if s != b:
                    open(p, "wb").write(s)
                    changed += 1
                    saved += len(b) - len(s)
    print(f"{changed} images stripped, {saved} bytes")


if __name__ == "__main__":
    main(sys.argv[1:] or ["app/src/main/assets", "app/src/main/res", "overlay"])

"""The effect sounds as OGG Vorbis instead of WAV (09/12, size pass): SoundPool plays both.
Writes res/raw/<name>.ogg next to each res/raw/<name>.wav, then deletes the WAV (--delete).
Quality 0.8 (0.6 clipped the crackle and the hyperspace jump past full scale): the clicks and chimes keep their attack.
Usage: py scripts/sounds_to_ogg.py [--delete]
"""
import os
import sys

import soundfile as sf

DIR = "app/src/main/res/raw"
QUALITY = 0.8


def main(delete):
    before = after = 0
    for n in sorted(os.listdir(DIR)):
        if not n.endswith(".wav"):
            continue
        src = os.path.join(DIR, n)
        dst = src[:-4] + ".ogg"
        data, rate = sf.read(src, always_2d=True)
        sf.write(dst, data, rate, format="OGG", subtype="VORBIS", compression_level=1 - QUALITY)
        a, b = os.path.getsize(src), os.path.getsize(dst)
        before += a; after += b
        print(f"{n}: {rate} Hz, {data.shape[1]} ch, {len(data) / rate:.2f} s, {a} -> {b} bytes")
        if delete:
            os.remove(src)
    print(f"{before} -> {after} bytes")


if __name__ == "__main__":
    main("--delete" in sys.argv)

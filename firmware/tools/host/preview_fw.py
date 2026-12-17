#!/usr/bin/env python3
"""Aperçu vidéo des deux écrans, à partir des images de host_doom.

python3 preview_fw.py <dossier d'images> <sortie.mp4> [planche.png]

Avant : 72 x 16 LED rondes. Arrière : 160 x 80, OLED en 16 gris. Les couleurs
sont celles que le firmware envoie ; la vraie luminosité des LED n'est pas simulée.
"""
import glob
import os
import subprocess
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFont

LED, OLED = 10, 3


def mask(size):
    s = 8
    yy, xx = np.mgrid[0:size * s, 0:size * s]
    c = (size * s - 1) / 2
    inside = ((xx - c) ** 2 + (yy - c) ** 2) <= (size * s * 0.42) ** 2
    return inside.reshape(size, s, size, s).mean(axis=(1, 3))[..., None]


MASK = mask(LED)
FONT = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 15) \
    if os.path.exists("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf") else ImageFont.load_default()


def leds(img):
    a = np.asarray(img.convert("RGB"), dtype=np.float32)
    h, w, _ = a.shape
    big = a.repeat(LED, 0).repeat(LED, 1)
    tile = np.tile(MASK, (h, w, 1))
    return Image.fromarray(np.clip(big * tile + 0.06 * big * (1 - tile), 0, 255).astype(np.uint8))


def oled(img):
    a = np.asarray(img.convert("L"), dtype=np.float32).repeat(OLED, 0).repeat(OLED, 1)
    return Image.fromarray(np.stack([a * 0.92, a * 0.97, a], axis=-1).astype(np.uint8))


def compose(d, k):
    front = Image.open(os.path.join(d, "front_%05d.ppm" % k))
    back = Image.open(os.path.join(d, "back_%05d.pgm" % k))
    W = 72 * LED + 40
    H = 30 + 16 * LED + 44 + 80 * OLED + 20
    out = Image.new("RGB", (W, H), (18, 18, 20))
    dr = ImageDraw.Draw(out)
    dr.text((20, 6), "Écran avant (72 × 16 LED)", font=FONT, fill=(200, 200, 200))
    out.paste(leds(front), (20, 30))
    y = 30 + 16 * LED + 30
    dr.text((20, y - 24), "Écran arrière (160 × 80, 16 gris)", font=FONT, fill=(200, 200, 200))
    out.paste(oled(back), ((W - 160 * OLED) // 2, y))
    return out


def main():
    d, mp4 = sys.argv[1], sys.argv[2]
    n = len(glob.glob(os.path.join(d, "front_*.ppm")))
    tmp = os.path.join(d, "_composed")
    os.makedirs(tmp, exist_ok=True)
    for k in range(n):
        compose(d, k).save(os.path.join(tmp, "c_%05d.png" % k))
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-framerate", "17.5", "-i",
                    os.path.join(tmp, "c_%05d.png"), "-c:v", "libx264", "-preset", "veryfast",
                    "-crf", "20", "-pix_fmt", "yuv420p", mp4], check=True)
    if len(sys.argv) > 3:
        picks = [int(n * f) for f in (0.03, 0.25, 0.55, 0.85)]
        imgs = [compose(d, k) for k in picks]
        sheet = Image.new("RGB", (imgs[0].width, sum(i.height for i in imgs)))
        y = 0
        for i in imgs:
            sheet.paste(i, (0, y))
            y += i.height
        sheet.save(sys.argv[3])
    print(n, "images")


if __name__ == "__main__":
    main()

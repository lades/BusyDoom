#!/usr/bin/env python3
"""Aperçu de ce que montrerait la barre, à partir des images de HostRun.

python3 tools/preview.py /tmp/frames sortie.mp4 [planche.png]

Chaque image : l'écran avant en LED (72x16), l'écran arrière (160x80, gris),
et l'image du téléphone pour comparer. Les LED sont des points ronds sur fond
noir, à peu près comme sur la barre ; les couleurs, elles, restent celles
envoyées (la vraie luminosité des LED n'est pas simulée).
"""
import glob
import os
import subprocess
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFont

LED = 10
OLED = 2


def led_mask(size):
    """Un point rond antialiasé (suréchantillonné une seule fois)."""
    s = 8
    yy, xx = np.mgrid[0:size * s, 0:size * s]
    c = (size * s - 1) / 2
    inside = ((xx - c) ** 2 + (yy - c) ** 2) <= (size * s * 0.42) ** 2
    m = inside.reshape(size, s, size, s).mean(axis=(1, 3))
    return m[..., None]


MASK = led_mask(LED)


def leds(img):
    a = np.asarray(img.convert("RGB"), dtype=np.float32)
    h, w, _ = a.shape
    big = a.repeat(LED, 0).repeat(LED, 1)
    tile = np.tile(MASK, (h, w, 1))
    glow = 0.06 * big                          # un peu de halo autour des points
    return Image.fromarray(np.clip(big * tile + glow * (1 - tile), 0, 255).astype(np.uint8))


def oled(img):
    a = np.asarray(img.convert("L"), dtype=np.float32)
    big = a.repeat(OLED, 0).repeat(OLED, 1)
    rgb = np.stack([big * 0.92, big * 0.97, big], axis=-1)   # blanc un peu froid
    return Image.fromarray(rgb.astype(np.uint8))


def font(size):
    for f in ("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",):
        if os.path.exists(f):
            return ImageFont.truetype(f, size)
    return ImageFont.load_default()


F = font(15)


def compose(frames_dir, k):
    doom = Image.open(os.path.join(frames_dir, "doom_%04d.png" % k)).convert("RGB")
    front = Image.open(os.path.join(frames_dir, "front_%04d.png" % k))
    back = Image.open(os.path.join(frames_dir, "back_%04d.png" % k))
    W = 72 * LED + 40
    H = 30 + 16 * LED + 50 + 80 * OLED + 20
    out = Image.new("RGB", (W, H), (18, 18, 20))
    d = ImageDraw.Draw(out)
    d.text((20, 6), "Écran avant de la barre (72 × 16 LED)", font=F, fill=(200, 200, 200))
    out.paste(leds(front), (20, 30))
    y = 30 + 16 * LED + 28
    d.text((20, y - 22), "Écran arrière (160 × 80)", font=F, fill=(200, 200, 200))
    out.paste(oled(back), (20, y))
    tel = doom.resize((256, 160), Image.BILINEAR)
    d.text((20 + 160 * OLED + 40, y - 22), "Sur le téléphone", font=F, fill=(200, 200, 200))
    out.paste(tel, (20 + 160 * OLED + 40, y))
    return out


def main():
    frames_dir, mp4 = sys.argv[1], sys.argv[2]
    sheet = sys.argv[3] if len(sys.argv) > 3 else None
    n = len(glob.glob(os.path.join(frames_dir, "front_*.png")))
    tmp = os.path.join(frames_dir, "_composed")
    os.makedirs(tmp, exist_ok=True)
    for k in range(n):
        compose(frames_dir, k).save(os.path.join(tmp, "c_%04d.png" % k))
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-framerate", "17.5", "-i",
                    os.path.join(tmp, "c_%04d.png"), "-c:v", "libx264", "-preset", "veryfast",
                    "-crf", "20", "-pix_fmt", "yuv420p", mp4], check=True)
    if sheet:
        picks = [int(n * f) for f in (0.15, 0.4, 0.62, 0.9)]
        imgs = [compose(frames_dir, k) for k in picks]
        S = Image.new("RGB", (imgs[0].width, sum(i.height for i in imgs)), (0, 0, 0))
        y = 0
        for i in imgs:
            S.paste(i, (0, y))
            y += i.height
        S.save(sheet)
    print(n, "images")


if __name__ == "__main__":
    main()

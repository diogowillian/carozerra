#!/usr/bin/env python3
"""Builds teste.lkd: an original test pattern (no third-party art) in the zLKD v3 format.
Usage: python3 make_test_clip.py OUT.lkd"""
import gzip, io, struct, sys, tarfile
from PIL import Image, ImageDraw, ImageFont
W, H, N = 256, 64, 60
CY = (18, 224, 255)
frames = []
try:
    font = ImageFont.truetype("DejaVuSans-Bold.ttf", 22)
except OSError:
    font = ImageFont.load_default()
for f in range(N):
    im = Image.new("RGB", (W, H), (0, 0, 0)); d = ImageDraw.Draw(im)
    d.rectangle([0, 0, W - 1, H - 1], outline=CY)
    # 64-step gradient bar: also gives the self-test plenty of distinct colours
    for i in range(64):
        k = (i + 1) / 64
        d.rectangle([64 + i * 2, 50, 65 + i * 2, 58], fill=(int(CY[0] * k), int(CY[1] * k), int(CY[2] * k)))
    x = W - (f * 8) % (W + 120)
    d.text((x, 12), "TESTE  OK", font=font, fill=CY)
    # moving block shows the frame advance
    bx = 4 + (f * 4) % (W - 16)
    d.rectangle([bx, 4, bx + 8, 8], fill=CY)
    d.text((4, 48), f"{f + 1:02d}/60", fill=CY)
    frames.append(im)
sheet = Image.new("RGB", (W, H * N))
for i, im in enumerate(frames):
    sheet.paste(im, (0, i * H))
bmp = io.BytesIO(); sheet.save(bmp, "BMP"); raw = bmp.getvalue()
tar = io.BytesIO()
with tarfile.open(fileobj=tar, mode="w", format=tarfile.USTAR_FORMAT) as t:
    ti = tarfile.TarInfo("teste.bmp"); ti.size = len(raw); t.addfile(ti, io.BytesIO(raw))
out = b"zLKD" + struct.pack("<4I", 3, 1, 7, N) + gzip.compress(tar.getvalue())
open(sys.argv[1], "wb").write(out)
print(len(out), "bytes")

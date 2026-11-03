"""Descarga las miniaturas de candidates.json y crea hojas de contacto numeradas por estación.
Uso: python -I contact_sheets.py <candidates.json> <carpeta_salida>
"""
import json, os, sys, time, urllib.request
from PIL import Image, ImageDraw, ImageFont

UA = "BraviaLauncherPhotoPicker/0.1 (personal, non-commercial project)"
src, outdir = sys.argv[1], sys.argv[2]
data = json.load(open(src, encoding="utf-8"))
data.pop("_done", None)
COLS, TW, TH = 4, 400, 225
font = ImageFont.truetype("C:/Windows/Fonts/arialbd.ttf", 28)

for season, items in data.items():
    d = os.path.join(outdir, season); os.makedirs(d, exist_ok=True)
    thumbs = []
    for i, it in enumerate(items):
        p = os.path.join(d, f"{i:02d}.jpg")
        if not os.path.exists(p):
            req = urllib.request.Request(it["thumb"], headers={"User-Agent": UA})
            for attempt in range(4):
                try:
                    with urllib.request.urlopen(req, timeout=60) as r, open(p, "wb") as f:
                        f.write(r.read())
                    break
                except Exception as e:
                    print("retry", season, i, e, file=sys.stderr); time.sleep(10 * (attempt + 1))
            time.sleep(1)
        thumbs.append(p)
    for s in range(0, len(thumbs), 16):
        chunk = thumbs[s:s + 16]
        rows = (len(chunk) + COLS - 1) // COLS
        sheet = Image.new("RGB", (COLS * TW, rows * TH), "black")
        for k, p in enumerate(chunk):
            try:
                im = Image.open(p).convert("RGB")
            except Exception:
                continue
            # recorte central a 16:9
            w, h = im.size; tw = min(w, int(h * 16 / 9)); th = int(tw * 9 / 16)
            im = im.crop(((w - tw) // 2, (h - th) // 2, (w + tw) // 2, (h + th) // 2)).resize((TW, TH))
            x, y = (k % COLS) * TW, (k // COLS) * TH
            sheet.paste(im, (x, y))
            dr = ImageDraw.Draw(sheet)
            dr.rectangle([x, y, x + 52, y + 36], fill="black")
            dr.text((x + 6, y + 2), str(s + k), fill="yellow", font=font)
        sheet.save(os.path.join(outdir, f"sheet-{season}-{s // 16}.jpg"), quality=80)
    print(season, len(thumbs))

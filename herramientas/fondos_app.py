"""Genera los fondos definitivos de la app a partir de fondos/seleccion-final.json.

Para cada foto pide a la API de Wikimedia Commons una miniatura lo bastante grande como para que,
tras el recorte central a 16:9, quede al menos a 1920x1080 sin ampliar. Después la escala a 1920x1080
y la guarda en WebP con calidad 90. También escribe fondos.json (id, estación, lugar, autor) para la app.

Uso: python -I fondos_app.py <seleccion-final.json> <carpeta_salida>
Es reanudable: si una foto ya existe en la carpeta de salida, se salta.
"""
import json, os, subprocess, sys, time, urllib.parse, urllib.request

sys.stdout.reconfigure(encoding="utf-8"); sys.stderr.reconfigure(encoding="utf-8")
UA = "BraviaLauncherPhotoPicker/0.1 (personal, non-commercial project)"
API = "https://commons.wikimedia.org/w/api.php"
SEL, OUT = sys.argv[1], sys.argv[2]


def get(url, binary=False):
    for attempt in range(5):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=90) as r:
                data = r.read()
            return data if binary else json.loads(data)
        except Exception as e:  # 429 / cortes de red: esperar y reintentar
            print("  reintento", attempt + 1, e, file=sys.stderr)
            time.sleep(10 * (attempt + 1))
    raise RuntimeError("no se pudo descargar " + url)


def thumb_url(filename, w, h):
    aspect = w / h
    # ancho necesario para que el recorte 16:9 mida al menos 1920x1080
    need = 1920 if aspect <= 16 / 9 else int(1080 * aspect) + 1
    width = 1920 if need <= 1920 else 3840  # anchos estándar de Wikimedia
    q = urllib.parse.urlencode({"action": "query", "format": "json", "prop": "imageinfo",
                                "iiprop": "url|size", "iiurlwidth": width,
                                "titles": "File:" + filename})
    page = next(iter(get(API + "?" + q)["query"]["pages"].values()))
    ii = page["imageinfo"][0]
    return ii.get("thumburl") or ii["url"]


sel = json.load(open(SEL, encoding="utf-8"))
os.makedirs(OUT, exist_ok=True)
meta = []
for season in ("winter", "spring", "summer", "autumn"):
    for it in sel[season]:
        dst = os.path.join(OUT, it["id"] + ".webp")
        if not os.path.exists(dst):
            w, h = map(int, it["orig"].split("x"))
            url = thumb_url(it["file"], w, h)
            tmp = os.path.join(OUT, it["id"] + ".tmp")
            with open(tmp, "wb") as f:
                f.write(get(url, binary=True))
            subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", tmp, "-vf",
                            "crop='min(iw,ih*16/9)':'min(ih,iw*9/16)',scale=1920:1080:flags=lanczos",
                            "-c:v", "libwebp", "-quality", "90", "-compression_level", "6", dst],
                           check=True)
            os.remove(tmp)
            time.sleep(2)
        meta.append({"id": it["id"], "season": season, "place": it["place"], "author": it["author"]})
        print(it["id"], os.path.getsize(dst) // 1024, "KB |", it["place"])

json.dump(meta, open(os.path.join(OUT, "fondos.json"), "w", encoding="utf-8"),
          ensure_ascii=False, indent=1)
total = sum(os.path.getsize(os.path.join(OUT, f)) for f in os.listdir(OUT))
print(len(meta), "fotos,", round(total / 1048576, 1), "MB en total")

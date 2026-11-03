"""Reúne la selección final, descarga cada foto a 1280 px, la recorta a 16:9 en WebP y escribe picks.json con créditos.
Uso: python -I build_picks.py <carpeta_photos> <carpeta_salida>
"""
import json, os, subprocess, sys, time, urllib.request

sys.stdout.reconfigure(encoding="utf-8"); sys.stderr.reconfigure(encoding="utf-8")
UA = "BraviaLauncherPhotoPicker/0.1 (personal, non-commercial project)"
P, OUT = sys.argv[1], sys.argv[2]
SRC = {k: json.load(open(os.path.join(P, f), encoding="utf-8")) for k, f in
       [("w2", "shortlist_w2.json"), ("jw", "shortlist_jw.json")]}

# (fuente, estación en la fuente, índice, estación final, id, lugar, ¿Japón?)
PICKS = [
 ("jw","jpwinter",0,"winter","w13","Kinkaku-ji nevado, Kioto",1),
 ("jw","jpwinter",6,"winter","w14","Kinkaku-ji con nieve y cielo azul, Kioto",1),
 ("jw","jpwinter",7,"winter","w15","Kiyomizu-dera bajo la nieve, Kioto",1),
 ("jw","jpwinter",8,"winter","w16","Castillo de Matsumoto nevando",1),
 ("jw","jpwinter",14,"winter","w17","Puerta del castillo de Hirosaki de noche",1),
 ("jw","jpwinter",17,"winter","w18","Ginkaku-ji, el Pabellón de Plata, nevado",1),
 ("jw","jpwinter",23,"winter","w19","Ginzan Onsen de noche, Yamagata",1),
 ("w2","invierno",2,"winter","w20","Castillo de Neuschwanstein nevado, Alemania",0),
 ("w2","invierno",11,"winter","w21","Torres de la muralla de Tallin, Estonia",0),
 ("w2","invierno",15,"winter","w22","Château Frontenac al atardecer, Quebec",0),
 ("w2","invierno",16,"winter","w23","Quebec y el río San Lorenzo helado",0),
 ("w2","invierno",17,"winter","w24","Sacra di San Michele entre la nieve, Italia",0),
 ("w2","invierno",18,"winter","w25","Iglesia de Santa Catalina, Estocolmo",0),
 ("w2","invierno",21,"winter","w26","Capilla de Jaszczurówka de noche, Zakopane",0),
 ("w2","invierno",22,"winter","w27","Capilla alpina sobre un mar de nubes, Austria",0),
 ("w2","invierno",23,"winter","w28","Catedral de Santa Sofía, Kiev",0),
 ("w2","invierno",24,"winter","w29","Catedral Naval de Kronstadt, Rusia",0),
]

os.makedirs(OUT, exist_ok=True)
out = []
for src, sea, idx, season, pid, place, jp in PICKS:
    it = SRC[src][sea][idx]
    dst = os.path.join(OUT, pid + ".webp")
    if not os.path.exists(dst):
        url = it["thumb"].replace("/640px-", "/1280px-")
        tmp = os.path.join(OUT, pid + ".tmp.jpg")
        for attempt in range(4):
            try:
                req = urllib.request.Request(url, headers={"User-Agent": UA})
                with urllib.request.urlopen(req, timeout=60) as r, open(tmp, "wb") as f:
                    f.write(r.read())
                break
            except Exception as e:
                print("retry", pid, e, file=sys.stderr); time.sleep(10 * (attempt + 1))
        time.sleep(1)
        # recorte central a 16:9 y escala a 1280x720
        subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", tmp, "-vf",
                        "crop='min(iw,ih*16/9)':'min(ih,iw*9/16)',scale=1280:720",
                        "-c:v", "libwebp", "-quality", "78", dst], check=True)
        os.remove(tmp)
    out.append({"id": pid, "season": season, "place": place, "japan": bool(jp),
                "author": it["artist"], "license": it["license"], "page": it["page"],
                "file": it["title"][5:], "orig": f'{it["w"]}x{it["h"]}'})
    print(pid, os.path.getsize(dst) // 1024, "KB", it["license"], "|", it["artist"][:40])
import re as _re
for o in out:
    a = o["author"]
    a = _re.sub(r"^This Photo was taken by ([^.]+)\..*", r"", a, flags=_re.S)
    o["author"] = " ".join(a.split())[:80]; o["new"] = True
old = json.load(open(os.path.join(OUT, "picks.json"), encoding="utf-8"))
ids = {o["id"] for o in old}
old += [o for o in out if o["id"] not in ids]
json.dump(old, open(os.path.join(OUT, "picks.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)

"""Reúne la selección final, descarga cada foto a 1280 px, la recorta a 16:9 en WebP y escribe picks.json con créditos.
Uso: python -I build_picks.py <carpeta_photos> <carpeta_salida>
"""
import json, os, subprocess, sys, time, urllib.request

sys.stdout.reconfigure(encoding="utf-8"); sys.stderr.reconfigure(encoding="utf-8")
UA = "BraviaLauncherPhotoPicker/0.1 (personal, non-commercial project)"
P, OUT = sys.argv[1], sys.argv[2]
SRC = {k: json.load(open(os.path.join(P, f), encoding="utf-8")) for k, f in
       [("s1", "shortlist1.json"), ("s2", "shortlist2.json"), ("s3", "shortlist3.json")]}

# (fuente, estación en la fuente, índice, estación final, id, lugar, ¿Japón?)
PICKS = [
 ("s1","invierno",0,"winter","w01","Monte Fuji al atardecer desde el lago Kawaguchi",1),
 ("s1","invierno",1,"winter","w02","Shirakawa-go nevado de noche",1),
 ("s2","invierno",0,"winter","w03","Bosque nevado bajo el Hotaka, Alpes japoneses",1),
 ("s2","invierno",3,"winter","w04","Amanohashidate con nieve, Kioto",1),
 ("s1","invierno",2,"winter","w05","Capilla del paso Falzarego, Dolomitas",0),
 ("s1","invierno",3,"winter","w06","Alpe di Siusi y el Sassolungo, Dolomitas",0),
 ("s1","invierno",10,"winter","w07","Val Gardena, Dolomitas",0),
 ("s1","invierno",13,"winter","w08","Pinar nevado",0),
 ("s1","invierno",16,"winter","w09","Amanecer rosa en los Gorgany, Cárpatos",0),
 ("s1","invierno",17,"winter","w10","Taganay nevado, Urales",0),
 ("s1","invierno",18,"winter","w11","Castillo de Karlštejn, Chequia",0),
 ("s1","invierno",20,"winter","w12","Aurora boreal sobre el Saana, Laponia",0),
 ("s1","primavera",0,"spring","p01","Vía entre cerezos en flor, parque Ashino",1),
 ("s1","primavera",2,"spring","p02","Castillo de Tsu entre cerezos",1),
 ("s1","primavera",5,"spring","p03","Castillo de Himeji con cerezos",1),
 ("s1","primavera",8,"spring","p04","Tren entre cerezos, línea Fujikyu",1),
 ("s1","primavera",20,"spring","p05","Monte Fuji desde el parque Arakurayama",1),
 ("s1","primavera",21,"spring","p06","Monte Fuji sobre un mar de nubes",1),
 ("s2","verano",4,"spring","p07","Lago Kurobe y montañas con nieve de primavera",1),
 ("s1","primavera",10,"spring","p08","Campos de tulipanes, Alemania",0),
 ("s1","primavera",13,"spring","p09","Hileras de tulipanes, Países Bajos",0),
 ("s1","primavera",17,"spring","p10","Prado florido en los Alpes de Carintia",0),
 ("s1","primavera",19,"spring","p11","Pradera en el Parque Nacional de Banff, Canadá",0),
 ("s3","primavera",2,"spring","p12","Cerezo Somei Yoshino en flor",1),
 ("s2","verano",0,"summer","v01","Playa de Takenohama, Hyogo",1),
 ("s2","verano",1,"summer","v02","Playa de Hamasui, Hyogo",1),
 ("s2","verano",8,"summer","v03","Lagos de Shiretoko, Hokkaido",1),
 ("s2","verano",17,"summer","v04","Cabo Kamui, Hokkaido",1),
 ("s3","primavera",5,"summer","v05","Castillo de Matsumoto",1),
 ("s1","verano",16,"summer","v06","Playa de la isla Iriomote, Okinawa",1),
 ("s1","verano",2,"summer","v07","Cascada de Gásadalur, Islas Feroe",0),
 ("s1","verano",7,"summer","v08","Saksun, Islas Feroe",0),
 ("s1","verano",10,"summer","v09","Lago Bled desde lo alto, Eslovenia",0),
 ("s1","verano",24,"summer","v10","Prados bajo el grupo del Sella, Dolomitas",0),
 ("s1","verano",27,"summer","v11","Valle verde en las Dolomitas",0),
 ("s1","verano",25,"summer","v12","Tre Cime di Lavaredo entre nubes",0),
 ("s1","otono",4,"autumn","o01","Kiyomizu-dera en otoño, Kioto",1),
 ("s1","otono",3,"autumn","o02","Kinkaku-ji, el Pabellón Dorado, Kioto",1),
 ("s1","otono",5,"autumn","o03","Estanque de Eikan-dō, Kioto",1),
 ("s2","otono",5,"autumn","o04","Jardín Kenroku-en, Kanazawa",1),
 ("s2","otono",2,"autumn","o05","Túnel de arces rojos, Kobe",1),
 ("s2","otono",4,"autumn","o06","Hierba susuki en Tonomine, Hyogo",1),
 ("s1","otono",9,"autumn","o07","Castillo de Marienburg, Alemania",0),
 ("s1","otono",10,"autumn","o08","El Watzmann sobre la niebla, Baviera",0),
 ("s1","otono",12,"autumn","o09","Bosque rojo en Laponia",0),
 ("s1","otono",14,"autumn","o10","Reflejos de otoño en Söderåsen, Suecia",0),
 ("s1","otono",17,"autumn","o11","Alerces dorados y el Cervino, Suiza",0),
 ("s1","otono",18,"autumn","o12","Loch Tummel, Escocia",0),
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
json.dump(out, open(os.path.join(OUT, "picks.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)

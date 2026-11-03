"""Busca fotos destacadas/de calidad en Wikimedia Commons y filtra por licencia, tamaño y formato.
Uso: python -I commons_search.py <salida.json>
"""
import json, os, re, sys, time, urllib.error, urllib.parse, urllib.request

UA = "BraviaLauncherPhotoPicker/0.1 (personal, non-commercial project)"
API = "https://commons.wikimedia.org/w/api.php"
CATS = ["Featured_pictures_on_Wikimedia_Commons", "Quality_images"]
OK_LIC = re.compile(r"^(CC0|Public domain|PD|CC BY(-SA)? [0-9.]+)", re.I)

QUERIES = {
    "invierno": ["Fuji snow", "Chureito pagoda", "Shirakawa-go winter", "Kinkaku-ji snow", "Hokkaido winter",
                  "Ginzan onsen", "Lofoten winter", "Dolomites winter", "snowy forest", "Lapland winter"],
    "primavera": ["cherry blossom Japan", "Himeji castle cherry", "Fuji cherry blossom", "Hirosaki cherry",
                   "Kyoto sakura", "tulip field", "Keukenhof", "spring meadow mountains", "Jerte cherry", "wisteria Japan"],
    "verano": ["Kawaguchiko", "Kamikochi", "Furano lavender", "Okinawa beach", "Lofoten", "Dolomites",
               "Faroe Islands", "Lake Bled", "Picos de Europa", "Fuji summer"],
    "otono": ["Kyoto autumn", "Tofuku-ji autumn", "Arashiyama autumn", "Nikko autumn", "momiji",
              "autumn forest", "Yosemite autumn", "autumn lake reflection", "Irati forest", "Kawaguchiko autumn"],
}

def api(params):
    params.update(format="json", formatversion="2")
    url = API + "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    for attempt in range(6):
        time.sleep(3)
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.load(r)
        except urllib.error.HTTPError as e:
            if e.code != 429:
                raise
            wait = int(e.headers.get("Retry-After") or 30 * (attempt + 1))
            print("429, esperando", wait, file=sys.stderr); time.sleep(wait)
    raise RuntimeError("demasiados 429")

def strip(html):
    return re.sub(r"<[^>]+>", "", html or "").strip()

def search(q, cat):
    d = api({"action": "query", "generator": "search", "gsrnamespace": "6", "gsrlimit": "20",
             "gsrsearch": f'{q} incategory:{cat} filetype:bitmap',
             "prop": "imageinfo", "iiprop": "url|size|extmetadata|mime", "iiurlwidth": "640"})
    out = []
    for p in d.get("query", {}).get("pages", []):
        ii = (p.get("imageinfo") or [{}])[0]
        w, h = ii.get("width", 0), ii.get("height", 0)
        if not h or w < 2400 or not (1.3 <= w / h <= 2.4) or ii.get("mime") != "image/jpeg":
            continue
        md = ii.get("extmetadata", {})
        lic = strip(md.get("LicenseShortName", {}).get("value"))
        if not OK_LIC.match(lic):
            continue
        out.append({"title": p["title"], "w": w, "h": h, "license": lic,
                    "artist": strip(md.get("Artist", {}).get("value"))[:80],
                    "desc": strip(md.get("ImageDescription", {}).get("value"))[:160],
                    "thumb": ii.get("thumburl"), "url": ii.get("url"),
                    "page": ii.get("descriptionurl"), "query": q, "cat": cat})
    return out

def main():
    out = sys.argv[1]
    res = json.load(open(out, encoding="utf-8")) if os.path.exists(out) else {}
    done = set(tuple(x) for x in res.pop("_done", []))
    for season, qs in QUERIES.items():
        items = res.get(season, []); seen = {i["title"] for i in items}
        for q in qs:
            for cat in CATS:
                if (q, cat) in done:
                    continue
                try:
                    found = search(q, cat)
                except Exception as e:
                    print("ERR", q, cat, e, file=sys.stderr)
                    continue
                done.add((q, cat))
                for it in found:
                    if it["title"] not in seen:
                        seen.add(it["title"]); items.append(it)
        res[season] = items
        print(season, len(items))
        res["_done"] = sorted(done)
        with open(out, "w", encoding="utf-8") as f:
            json.dump(res, f, ensure_ascii=False, indent=1)
        res.pop("_done")

main()

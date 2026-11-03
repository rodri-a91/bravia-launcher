# Herramientas del launcher (2026-11-02)

Scripts usados para elegir los fondos y probar la maqueta. Se ejecutan con `python -I <script> ...`.

- `commons_search.py <salida.json>`: busca en Wikimedia Commons (fotos destacadas y de calidad), filtra por licencia libre
  (CC0 / CC BY / CC BY-SA / dominio público), formato apaisado y ≥2400 px. Las consultas están en `QUERIES` dentro del script.
  Commons limita peticiones (HTTP 429): el script espera 3 s entre llamadas y reintenta.
- `contact_sheets.py <candidatas.json> <carpeta>`: descarga miniaturas y genera hojas de contacto numeradas.
- `build_picks.py` / `build_picks3.py`: descargan las fotos elegidas a 1280 px, las recortan a 16:9 en WebP y escriben
  `../fondos/picks.json` (lugar, autor, licencia, enlace). **Para la app** hay que regenerar las de `seleccion-final.json`
  a 1920x1080 con calidad ~90 (cambiar `/1280px-` por `/1920px-` o bajar el original, y `scale=1920:1080`, `-quality 90`).
- `prueba-maqueta-smoke.js`: prueba automática de navegación de la maqueta con jsdom
  (`npm install jsdom@24.1.3` en una carpeta aparte y `node prueba-maqueta-smoke.js <ruta a la maqueta>`).

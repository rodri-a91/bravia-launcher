"""Genera el banner (320x180) y el icono (96x96) de la app a partir de una foto de fondo.
Uso: python -I banner_icono.py <carpeta app>"""
import sys, os
from PIL import Image, ImageDraw, ImageFont, ImageFilter
APP = sys.argv[1]
foto = Image.open(os.path.join(APP, "assets", "fondos", "o03.webp")).convert("RGB")
fuente = os.path.join(APP, "assets", "fuentes", "Manrope.ttf")

def texto(img, s, size, wght, xy, anchor):
    f = ImageFont.truetype(fuente, size)
    try: f.set_variation_by_axes([wght])
    except Exception: pass
    sombra = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(sombra).text((xy[0], xy[1] + 2), s, font=f, fill=(0, 0, 0, 150), anchor=anchor)
    img.alpha_composite(sombra.filter(ImageFilter.GaussianBlur(4)))
    ImageDraw.Draw(img).text(xy, s, font=f, fill=(255, 255, 255, 255), anchor=anchor)

# banner: foto + degradado abajo + nombre
b = foto.resize((320, 180), Image.LANCZOS).convert("RGBA")
grad = Image.new("L", (1, 180)); grad.putdata([int(max(0, (y - 70) / 110) * 170) for y in range(180)])
b.alpha_composite(Image.merge("RGBA", [Image.new("L", (320, 180), 0)] * 3 + [grad.resize((320, 180))]))
texto(b, "12:00", 40, 300, (22, 20), "la")
texto(b, "Launcher Bravia", 24, 600, (22, 160), "ls")
b.convert("RGB").save(os.path.join(APP, "res", "drawable-xhdpi", "banner.png"))

# icono: recorte cuadrado con esquinas redondeadas
w, h = foto.size; s = h
ic = foto.crop(((w - s) // 2, 0, (w - s) // 2 + s, s)).resize((96, 96), Image.LANCZOS).convert("RGBA")
texto(ic, "12", 40, 300, (48, 50), "mm")
m = Image.new("L", (384, 384), 0); ImageDraw.Draw(m).rounded_rectangle((0, 0, 383, 383), radius=100, fill=255)
ic.putalpha(m.resize((96, 96), Image.LANCZOS))
ic.save(os.path.join(APP, "res", "drawable-xhdpi", "icono.png"))
print("ok")

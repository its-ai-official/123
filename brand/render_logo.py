"""Render Zynlo logo PNGs with PIL (supersampled for clean edges).
Geometry mirrors brand/logo.svg exactly (512 viewBox, scaled x4)."""
from PIL import Image, ImageDraw, ImageFont
import os

S = 4  # supersample
W = 512 * S
INK = (11, 11, 12)        # #0B0B0C
PAPER = (245, 245, 242)   # #F5F5F2
ACCENT = (255, 77, 36)    # #FF4D24 vermilion

def sc(v): return v * S

def draw_mark(draw, fg, accent=ACCENT):
    w = sc(46)
    # top bar + upper diagonal
    draw.line([(sc(356), sc(172)), (sc(156), sc(172)), (sc(233), sc(237))], fill=fg, width=w, joint="curve")
    # lower diagonal + bottom bar
    draw.line([(sc(279), sc(275)), (sc(356), sc(340)), (sc(156), sc(340))], fill=fg, width=w, joint="curve")
    # square caps at the 4 ends (butt caps like SVG): PIL line ends are round-ish, overlay squares
    for (x, y) in [(356,172),(156,172),(156,340),(356,340)]:
        draw.rectangle([sc(x)-w//2, sc(y)-w//2, sc(x)+w//2, sc(y)+w//2], fill=fg)
    # diagonal gap ends: square them too
    for (x, y) in [(233,237),(279,275)]:
        draw.rectangle([sc(x)-w//2, sc(y)-w//2, sc(x)+w//2, sc(y)+w//2], fill=fg)
    # dot
    r = sc(19)
    draw.ellipse([sc(256)-r, sc(256)-r, sc(256)+r, sc(256)+r], fill=accent)

def squircle(draw, fill):
    draw.rounded_rectangle([sc(32), sc(32), sc(480), sc(480)], radius=sc(112), fill=fill)

def render(bg, fg, out, size=1024):
    img = Image.new("RGBA", (W, W), (0,0,0,0))
    d = ImageDraw.Draw(img)
    squircle(d, bg + (255,))
    draw_mark(d, fg)
    img = img.resize((size, size), Image.LANCZOS)
    img.save(out)
    print("saved", out, img.size)

os.makedirs("brand/preview", exist_ok=True)
render(INK, PAPER, "brand/preview/logo-1024.png")
render(PAPER, INK, "brand/preview/logo-light-1024.png")
render(INK, PAPER, "brand/preview/logo-512.png", 512)
render(INK, PAPER, "brand/preview/logo-192.png", 192)
render(INK, PAPER, "brand/preview/logo-96.png", 96)
render(INK, PAPER, "brand/preview/logo-48.png", 48)

# --- Preview sheet: dark + light + small sizes + wordmark lockup ---
sheet = Image.new("RGB", (1600, 1100), (18, 18, 20))
d = ImageDraw.Draw(sheet)
try:
    f_title = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 44)
    f_sub = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 26)
    f_word = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 64)
except Exception as e:
    f_title = f_sub = f_word = ImageFont.load_default()
    print("font fallback", e)

d.text((60, 40), "ZYNLO  —  logo preview", font=f_title, fill=(245,245,242))
d.text((60, 100), "Broken-Z mark  ·  flat geometry, no gradient  ·  works at 48dp", font=f_sub, fill=(160,160,160))

def paste(path, xy, size):
    im = Image.open(path).resize((size, size), Image.LANCZOS)
    sheet.paste(im, xy, im)

paste("brand/preview/logo-1024.png", (60, 170), 420)
paste("brand/preview/logo-light-1024.png", (540, 170), 420)
# small sizes row
for i, sz in enumerate([192, 96, 48]):
    paste(f"brand/preview/logo-{sz}.png", (1020 + i*180, 170 + (192-sz)//2), sz)
d.text((1020, 400), "small sizes ->", font=f_sub, fill=(160,160,160))
# wordmark lockup
paste("brand/preview/logo-192.png", (60, 660), 160)
d.text((250, 700), "zynlo", font=f_word, fill=(245,245,242))
d.text((252, 785), "Private AI, on your phone.", font=f_sub, fill=(160,160,160))
# palette swatches
for i, (c, name) in enumerate([(INK,"Ink #0B0B0C"), (PAPER,"Paper #F5F5F2"), (ACCENT,"Signal #FF4D24")]):
    x = 1020 + i*190
    d.rounded_rectangle([x, 660, x+150, 760], radius=18, fill=c, outline=(90,90,90))
    d.text((x, 775), name, font=f_sub, fill=(200,200,200))
sheet.save("brand/preview/logo-sheet.png")
print("saved brand/preview/logo-sheet.png", sheet.size)

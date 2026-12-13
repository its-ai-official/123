from PIL import Image, ImageDraw
import os

S = 4
W = 512 * S
def sc(v): return int(v * S)
INK = (11, 11, 12, 255)        # #0B0B0C
PAPER = (245, 245, 242, 255)   # #F5F5F2
ACCENT = (255, 77, 36, 255)    # #FF4D24

def draw_mark(d, fg, w=sc(46)):
    # top bar + upper diagonal
    d.line([(sc(356), sc(172)), (sc(156), sc(172)), (sc(233), sc(237))], fill=fg, width=w, joint="curve")
    # lower diagonal + bottom bar
    d.line([(sc(279), sc(275)), (sc(356), sc(340)), (sc(156), sc(340))], fill=fg, width=w, joint="curve")
    for (x, y) in [(356,172),(156,172),(156,340),(356,340),(233,237),(279,275)]:
        d.rectangle([sc(x)-w//2, sc(y)-w//2, sc(x)+w//2, sc(y)+w//2], fill=fg)
    r = sc(19)
    d.ellipse([sc(256)-r, sc(256)-r, sc(256)+r, sc(256)+r], fill=ACCENT)

def squircle(d, fill, x=sc(32), y=sc(32), w=sc(448), r=sc(112)):
    d.rounded_rectangle([x, y, x+w, y+w], radius=r, fill=fill)

def resize(im, size):
    return im.resize((size, size), Image.LANCZOS)

os.makedirs("extracted/AIPlayground/app/src/main/res/mipmap-anydpi-v26", exist_ok=True)
os.makedirs("extracted/AIPlayground/app/src/main/res/drawable", exist_ok=True)
for d in ["mipmap-mdpi","mipmap-hdpi","mipmap-xhdpi","mipmap-xxhdpi","mipmap-xxxhdpi"]:
    os.makedirs(f"extracted/AIPlayground/app/src/main/res/{d}", exist_ok=True)

# 1) Foreground layer (adaptive): mark + dot on transparent
fg = Image.new("RGBA", (W, W), (0,0,0,0))
d = ImageDraw.Draw(fg)
draw_mark(d, PAPER)
fg = resize(fg, 1024)
fg.save("extracted/AIPlayground/app/src/main/res/drawable/ic_launcher_foreground.png")
print("foreground", fg.size)

# 2) Background layer (adaptive): ink squircle
bg = Image.new("RGBA", (W, W), (0,0,0,0))
d = ImageDraw.Draw(bg)
squircle(d, INK)
bg = resize(bg, 1024)
bg.save("extracted/AIPlayground/app/src/main/res/drawable/ic_launcher_background.png")
print("background", bg.size)

# 3) Legacy launcher icons: ink squircle + mark
def legacy(size):
    im = Image.new("RGBA", (size, size), (0,0,0,0))
    d = ImageDraw.Draw(im)
    pad = size//10
    rs = int(112/512*(size-2*pad))
    d.rounded_rectangle([pad, pad, size-pad, size-pad], radius=rs, fill=INK)
    d2 = ImageDraw.Draw(im)
    # mark scaled: mark area in 512 is roughly x 156-356 (width 200) but with diagonal; use scale factor
    # draw mark centered with line width
    w = max(2, int(46/512*size))
    # scale coordinates
    def sc2(x): return pad + int((x-156)/(356-156)*(size-2*pad)) if False else None
    # simpler: recreate mark in a 512 canvas then composite
    mark = Image.new("RGBA", (512,512), (0,0,0,0))
    md = ImageDraw.Draw(mark)
    draw_mark(md, PAPER, w=46)
    mark = mark.resize((size-2*pad, size-2*pad), Image.LANCZOS)
    im.alpha_composite(mark, (pad, pad))
    return im

for density, size in [("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)]:
    im = legacy(size)
    im.save(f"extracted/AIPlayground/app/src/main/res/mipmap-{density}/ic_launcher.png")
    im.save(f"extracted/AIPlayground/app/src/main/res/mipmap-{density}/ic_launcher_round.png")
    print("legacy", density, size)

# round foreground/background for anydpi
print("icons done")

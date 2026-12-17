#!/usr/bin/env python3
"""服务器版图标：深蓝→紫渐变 + 白色流体胶囊 + 服务器堆叠。"""
from PIL import Image, ImageDraw
import os

SS = 4  # supersample, canvas 108*SS

def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))

def draw(size):
    S = 108 * SS
    img = Image.new("RGB", (S, S))
    px = img.load()
    c1, c2 = (30, 58, 138), (109, 40, 217)  # #1E3A8A -> #6D28D9
    for y in range(S):
        for x in range(0, S, 4):
            t = (x + y) / (2 * S)
            col = lerp(c1, c2, t)
            for dx in range(4):
                if x + dx < S:
                    px[x + dx, y] = col
    d = ImageDraw.Draw(img, "RGBA")
    u = SS  # 1 unit = SS px
    # soft glow circles
    d.ellipse([58*u, -30*u, 138*u, 50*u], fill=(147, 197, 253, 70))
    d.ellipse([-34*u, 62*u, 40*u, 136*u], fill=(196, 181, 253, 60))
    # fluid capsule (white pill)
    d.rounded_rectangle([29*u, 25*u, 79*u, 47*u], radius=11*u, fill=(255, 255, 255, 255))
    d.ellipse([36*u, 31.5*u, 45*u, 40.5*u], fill=(79, 70, 229, 255))  # indigo dot
    d.rounded_rectangle([49*u, 33*u, 71*u, 39*u], radius=3*u, fill=(165, 180, 252, 255))
    # server stack: two units
    for top in (56, 72):
        d.rounded_rectangle([33*u, top*u, 75*u, (top+12)*u], radius=4*u,
                            fill=(255, 255, 255, 235))
        d.ellipse([38*u, (top+4)*u, 42*u, (top+8)*u], fill=(34, 197, 94, 255))
        d.rounded_rectangle([46*u, (top+4.5)*u, 68*u, (top+7.5)*u], radius=1.5*u,
                            fill=(99, 102, 241, 255))
    return img.resize((size, size), Image.LANCZOS)

def round_icon(size):
    img = draw(size * 2).convert("RGBA")
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).ellipse([0, 0, img.size[0], img.size[1]], fill=255)
    img.putalpha(mask)
    return img.resize((size, size), Image.LANCZOS)

if __name__ == "__main__":
    base = os.path.join(os.path.dirname(os.path.abspath(__file__)), "res")
    for name, size in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                       ("xxhdpi", 144), ("xxxhdpi", 192)]:
        folder = os.path.join(base, f"mipmap-{name}")
        os.makedirs(folder, exist_ok=True)
        draw(size).save(os.path.join(folder, "ic_launcher.png"))
        round_icon(size).save(os.path.join(folder, "ic_launcher_round.png"))
    # preview: big icon + round + small sizes on light/dark
    prev = Image.new("RGB", (760, 420), (242, 243, 245))
    prev.paste(draw(320), (30, 50))
    prev.paste(round_icon(320), (390, 50), round_icon(320))
    prev.save(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                           "..", "..", "your_files", "muse-fluid-server-icon-1.1-preview.png"))
    print("icons done")

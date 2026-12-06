# -*- coding: utf-8 -*-
"""
白底版本 Launcher 图标：白底 + 抠图后的耳机/胶囊（原色），尺寸与绿底版完全一致。
前景层 = 整幅纯白 + 素材居中（不需要圆角羽化，白色与背景层同色，天然无缝）。
"""
import os, sys
sys.path.insert(0, os.path.dirname(__file__))
import numpy as np
from PIL import Image, ImageDraw, ImageFilter
import gen_launcher_icon as G

WHITE = (255, 255, 255)
CUT = os.path.join(G.ROOT, "tools", "white_cutout.png")


def build_fg(frac=G.IMG_FRAC):
    side, ox, oy = G.layout(frac)
    cut = Image.open(CUT).convert("RGBA").resize((side, side), Image.LANCZOS)
    canvas = Image.new("RGBA", (G.CANVAS, G.CANVAS), WHITE + (255,))
    canvas.alpha_composite(cut, (ox, oy))
    return canvas


def build_bg(frac=G.IMG_FRAC):
    return Image.new("RGBA", (G.CANVAS, G.CANVAS), WHITE + (255,))


def main():
    flat = build_fg()
    # 校验：主体在真机可见框里的占比
    hsv = np.asarray(flat.convert("HSV")).astype(int)
    sat, val = hsv[..., 1] / 255.0, hsv[..., 2] / 255.0
    subj = (sat > 0.12) | (val < 0.85)          # 白底上，"非白"即主体
    vbox = int(G.VISIBLE * G.CANVAS)
    vis = subj[(G.CANVAS - vbox) // 2:(G.CANVAS + vbox) // 2,
               (G.CANVAS - vbox) // 2:(G.CANVAS + vbox) // 2]
    ys, xs = np.where(vis)
    print(f"白底版主体占真机可见框：宽 {(xs.max()-xs.min()+1)/vbox:.1%} / 高 {(ys.max()-ys.min()+1)/vbox:.1%}")
    print(f"  留白 左{xs.min()} 右{vbox-1-xs.max()} 上{ys.min()} 下{vbox-1-ys.max()} px（框 {vbox}px）")

    legacy = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    adapt = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
    for dpi, px in legacy.items():
        d = os.path.join(G.RES, f"mipmap-{dpi}")
        flat.resize((px, px), Image.LANCZOS).save(os.path.join(d, "ic_launcher.png"), "PNG", optimize=True)
        # 圆形版本：白底圆形，圆外透明
        m = Image.new("L", (px * 4, px * 4), 0)
        ImageDraw.Draw(m).ellipse([0, 0, px * 4 - 1, px * 4 - 1], fill=255)
        big = flat.resize((px * 4, px * 4), Image.LANCZOS)
        rnd = Image.composite(big, Image.new("RGBA", (px * 4, px * 4), (0, 0, 0, 0)), m)
        rnd.resize((px, px), Image.LANCZOS).save(os.path.join(d, "ic_launcher_round.png"), "PNG", optimize=True)
    for dpi, px in adapt.items():
        d = os.path.join(G.RES, f"mipmap-{dpi}")
        build_fg().resize((px, px), Image.LANCZOS).save(
            os.path.join(d, "ic_launcher_foreground.png"), "PNG", optimize=True)
        build_bg().resize((px, px), Image.LANCZOS).save(
            os.path.join(d, "ic_launcher_background.png"), "PNG", optimize=True)

    # 预览：白底版 vs 绿底版，桌面尺寸
    cell, pad = 300, 24
    sheet = Image.new("RGBA", (pad + 3 * (cell + pad), pad + 2 * (cell + pad)), (38, 40, 42, 255))
    dev_w = G.device_mask(flat)
    dev_g = G.device_mask(G.compose())
    for i, (img, sz) in enumerate(((dev_w, 240), (dev_g, 240), (dev_w, 150))):
        t = img.resize((sz, sz), Image.LANCZOS)
        sheet.alpha_composite(t, (pad + i * (cell + pad) + (cell - sz) // 2, pad + 20))
    desk = Image.new("RGBA", (cell, cell), (28, 30, 32, 255))
    for i, sz in enumerate((183, 122)):
        desk.alpha_composite(dev_w.resize((sz, sz), Image.LANCZOS), (24 + i * 150, 60))
    sheet.alpha_composite(desk, (pad, pad + cell + pad))
    sheet.convert("RGB").save(os.path.join(G.ROOT, "tools", "white_icon_preview.png"), "PNG", optimize=True)
    print("预览：tools/white_icon_preview.png")


if __name__ == "__main__":
    main()

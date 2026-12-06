# -*- coding: utf-8 -*-
"""
「清听」Launcher 图标生成器 —— 1A 定稿（外环环抱式：头戴耳机环抱磨砂声波胶囊）

尺寸怎么定的（2026-12-04 真机实测校准，不是按文档估的）：
  * 源图主体实测 bbox = 宽 73.4% / 高 78.5%（1024 源图，HSV 抓银白耳机）。
  * ColorOS 17 桌面实测：图标可见框 83px，而耳机白区占其中 94.0% 宽、
    左右只剩 2~3px、顶部只剩 1px —— 四边被切。
  * 反推：ColorOS 只露出 108dp 画布的 **69.2%（≈74.7dp）**。
    第一版按 86% 假设取 0.885，所以算大了。
  * 现取 IMG_FRAC = 0.72 → 主体占画布 56.5% 高 / 52.8% 宽，
    折算到可见框上 = 81.7% 高 / 76.4% 宽，四边各留约 10px 呼吸位。

无痕边界（两个必须记住的坑）：
  1. 羽化区的 RGB 必须是「背景同源色」，不能是透明黑 ——
     (0,0,0) 乘以半透明 alpha 会把背景压暗 25~30 阶，显出一个方形暗框。
  2. 背景层 = 源图镜像外延（np.pad symmetric）+ 轻模糊 10。
     源图自带暗角（顶 #024E31 / 底 #04221A），任何手算纯色/线性渐变都会错位露边。
     背景与前景用同一张镜像位图，运行时拼接才和本地验证逐像素一致。

输出：res/mipmap-{mdpi..xxxhdpi}/
        ic_launcher.png / ic_launcher_round.png / ic_launcher_foreground.png / ic_launcher_background.png
      + tools/preview_icon.png（按真机可见框 69.2% 模拟）
"""
import os
from PIL import Image, ImageDraw, ImageFilter
import numpy as np

SRC = r"C:\Users\Administrator\.workbuddy\clipboard-images\clipboard-2026-12-04T08-31-43-704Z-5525a8e0.jpg"
ROOT = r"P:\APP\HearAssistSelfCheck"
RES = os.path.join(ROOT, "app", "src", "main", "res")
OUT_PREVIEW = os.path.join(ROOT, "tools", "preview_icon.png")

CANVAS = 1024          # 母版画布（归一化，与 dp 无关）
IMG_FRAC = 0.72        # 源图边长 / 画布边长（真机校准值）
FADE = 30              # 前景边缘羽化（母版像素）
CORNER = 0.21          # 前景圆角半径 / 源图边长
VISIBLE = 0.692        # 真机实测：icon 可见框 / 108dp 画布


_CENTER = None


def content_center():
    """源图主体几何中心（只算一次）。原图主体偏上 4%，直接用图片中心会导致上下留白不均。"""
    global _CENTER
    if _CENTER is None:
        hsv = np.asarray(Image.open(SRC).convert("HSV")).astype(int)
        m = (hsv[:, :, 1] / 255.0 < 0.28) & (hsv[:, :, 2] / 255.0 > 0.42)
        ys, xs = np.where(m)
        _CENTER = ((xs.min() + xs.max()) / 2.0, (ys.min() + ys.max()) / 2.0)
    return _CENTER


def layout(frac=IMG_FRAC):
    """返回 (边长, 左上角 x, 左上角 y)：让主体几何中心落在画布中心。"""
    side = int(round(CANVAS * frac))
    cx, cy = content_center()
    ox = CANVAS / 2.0 - cx * frac
    oy = CANVAS / 2.0 - cy * frac
    return side, int(round(ox)), int(round(oy))


def build_foreground(frac=IMG_FRAC):
    """源图 → 居中、圆角羽化的前景层（RGBA）。"""
    side, ox, oy = layout(frac)
    im = Image.open(SRC).convert("RGB").resize((side, side), Image.LANCZOS)

    # 方图外填同源背景色而不是透明黑，否则羽化区会把背景压暗出方框
    art = build_background(frac).copy()
    art.paste(im, (ox, oy))

    mask = Image.new("L", (CANVAS, CANVAS), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [ox, oy, ox + side - 1, oy + side - 1],
        radius=int(side * CORNER), fill=255)
    mask = mask.filter(ImageFilter.GaussianBlur(FADE / 2.0))

    r, g, b, _ = art.split()
    return Image.merge("RGBA", (r, g, b, mask))


def build_background(frac=IMG_FRAC):
    """镜像外延铺满画布：与前景边界像素同源，接缝实测 ≤2/255。"""
    side, ox, oy = layout(frac)
    a = np.asarray(Image.open(SRC).convert("RGB").resize((side, side), Image.LANCZOS))
    # 用 edge 而不是 symmetric：缩到 72% 后要补的边宽达 143px（≈图宽 19%），
    # symmetric 镜像会反射回耳罩区域，把白色耳机"拖"到画布边缘；
    # edge 只复制边界像素，颜色与前景边界完全一致，也不带入任何主体内容。
    # 补齐宽度必须与前景的实际位置（ox/oy，已按主体中心校正）严格对齐，
    # 否则上下错行会让渐变错位（实测 6/255）。
    ext = np.pad(a, ((oy, CANVAS - side - oy), (ox, CANVAS - side - ox), (0, 0)),
                 mode="edge")
    return Image.fromarray(ext, "RGB").filter(
        ImageFilter.GaussianBlur(10)).convert("RGBA")


def compose(frac=IMG_FRAC, round_mask=False):
    flat = Image.alpha_composite(build_background(frac), build_foreground(frac))
    if round_mask:
        m = Image.new("L", (CANVAS, CANVAS), 0)
        ImageDraw.Draw(m).ellipse([0, 0, CANVAS - 1, CANVAS - 1], fill=255)
        flat = Image.composite(flat, Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0)),
                               m.filter(ImageFilter.GaussianBlur(1.2)))
    return flat


def device_mask(img, keep=VISIBLE, radius=0.27):
    """
    按真机行为模拟：只取画布中央 keep 比例的区域，套圆角遮罩后放大成图标。
    这才是 ColorOS 桌面真正画出来的样子（不是「遮罩盖满整张画布」）。
    """
    ss = 3
    inset = (1 - keep) / 2 * CANVAS
    box = (inset, inset, CANVAS - inset, CANVAS - inset)
    S = int(keep * CANVAS) * ss
    big = img.crop(tuple(int(v) for v in box)).resize((S, S), Image.LANCZOS)
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, S - 1, S - 1],
                                        radius=int(S * radius), fill=255)
    out = Image.composite(big, Image.new("RGBA", (S, S), (0, 0, 0, 0)),
                          m.filter(ImageFilter.GaussianBlur(ss)))
    return out.resize((int(keep * CANVAS), int(keep * CANVAS)), Image.LANCZOS)


def main():
    flat = compose()
    flat_round = compose(round_mask=True)
    side, ox, oy = layout()
    edge = ox

    # ---------- 校验 ----------
    def subject_bbox(img):
        hsv = np.asarray(img.convert("HSV")).astype(int)
        m = (hsv[:, :, 1] / 255.0 < 0.28) & (hsv[:, :, 2] / 255.0 > 0.42)
        ys, xs = np.where(m)
        return xs.min(), xs.max(), ys.min(), ys.max()

    x0, x1, y0, y1 = subject_bbox(flat)
    print(f"主体占 108dp 画布：宽 {(x1-x0+1)/CANVAS:.1%} / 高 {(y1-y0+1)/CANVAS:.1%}")

    vbox = int(VISIBLE * CANVAS)
    vis = flat.crop(((CANVAS - vbox) // 2, (CANVAS - vbox) // 2,
                     (CANVAS + vbox) // 2, (CANVAS + vbox) // 2))
    a0, a1, b0, b1 = subject_bbox(vis)
    print(f"折算到真机可见框：宽 {(a1-a0+1)/vbox:.1%} / 高 {(b1-b0+1)/vbox:.1%}"
          f"（目标 ≤85%，留 8% 以上呼吸位）")
    print(f"  可见框内留白：左 {a0}px 右 {vbox-1-a1}px 上 {b0}px 下 {vbox-1-b1}px"
          f"（框宽 {vbox}px，即 83px 真机图标的 {vbox/83:.1f} 倍尺度）")

    arr = np.asarray(flat.convert("RGB")).astype(int)
    jumps = []
    for f in (0.30, 0.42, 0.50, 0.58, 0.70):
        y = int(oy + side * f)
        jumps.append(int(np.abs(arr[y, ox - 2] - arr[y, ox + 8]).max()))
        x_ = int(ox + side * f)
        jumps.append(int(np.abs(arr[oy - 2, x_] - arr[oy + 8, x_]).max()))
    print(f"直边接缝最大色阶跳变：{max(jumps)} / 255（≤3 即肉眼不可见）")

    # ---------- 写入工程 ----------
    legacy = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    adapt = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
    for dpi, px in legacy.items():
        d = os.path.join(RES, f"mipmap-{dpi}")
        os.makedirs(d, exist_ok=True)
        flat.resize((px, px), Image.LANCZOS).save(
            os.path.join(d, "ic_launcher.png"), "PNG", optimize=True)
        flat_round.resize((px, px), Image.LANCZOS).save(
            os.path.join(d, "ic_launcher_round.png"), "PNG", optimize=True)
    for dpi, px in adapt.items():
        d = os.path.join(RES, f"mipmap-{dpi}")
        os.makedirs(d, exist_ok=True)
        build_foreground().resize((px, px), Image.LANCZOS).save(
            os.path.join(d, "ic_launcher_foreground.png"), "PNG", optimize=True)
        build_background().resize((px, px), Image.LANCZOS).save(
            os.path.join(d, "ic_launcher_background.png"), "PNG", optimize=True)

    # ---------- 预览（全部按真机可见框模拟） ----------
    cell, pad = 300, 24
    sheet = Image.new("RGBA", (pad + 3 * (cell + pad), pad + 2 * (cell + pad)),
                      (247, 248, 248, 255))
    dev = device_mask(flat)

    # 桌面实尺寸：83px 相当于真机 1 倍，这里给 2.2 倍看清细节
    tiles = [
        dev.resize((cell, cell), Image.LANCZOS),                        # 1 真机可见框
        device_mask(compose(0.885)).resize((cell, cell), Image.LANCZOS),  # 2 旧版对照（会切）
        device_mask(compose(0.80)).resize((cell, cell), Image.LANCZOS),   # 3 中间档对照
        device_mask(compose(0.76)).resize((cell, cell), Image.LANCZOS),   # 4 略大对照
        Image.new("RGBA", (cell, cell), (255, 255, 255, 255)),            # 5 桌面实尺寸
        flat_round.resize((cell, cell), Image.LANCZOS),                   # 6 round 位图
    ]
    desk = tiles[4]
    for i, sz in enumerate((183, 122)):
        desk.alpha_composite(dev.resize((sz, sz), Image.LANCZOS), (24 + i * 150, 60))

    for i, t in enumerate(tiles):
        x = pad + (i % 3) * (cell + pad)
        y = pad + (i // 3) * (cell + pad)
        sheet.alpha_composite(t.convert("RGBA"), (x, y))
    sheet.convert("RGB").save(OUT_PREVIEW, "PNG", optimize=True)
    print("预览：", OUT_PREVIEW)


if __name__ == "__main__":
    main()

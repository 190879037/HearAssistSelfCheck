# -*- coding: utf-8 -*-
"""
1A 素材抠图（去绿底）—— 几何三路并集。

为什么不用色彩距离：源图胶囊四周有一圈薄荷辉光，其 RGB 与胶囊内部接近，
纯阈值会把辉光整片当主体，在白底上糊成一团脏绿（第一版实测就是这个结果）。

做法：
  ① 胶囊：从体内种子点做「受限生长」，只允许长在偏亮绿区域，得到胶囊本体，
     再用其 bbox 拟合椭圆（胶囊近似椭圆，边缘因此绝对平滑，没有 JPEG 毛刺）；
  ② 耳机：低饱和 + 中高亮（银色哑光，含头梁和耳罩）；
  ③ 琥珀点：高饱和暖色。
"""
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

SRC = r"C:/Users/Administrator/.workbuddy/clipboard-images/clipboard-2026-12-04T08-31-43-704Z-5525a8e0.jpg"
im = Image.open(SRC).convert("RGB")
a = np.asarray(im).astype(np.int16)
hsv = np.asarray(im.convert("HSV")).astype(np.int16)
S, V = hsv[..., 1] / 255.0, hsv[..., 2] / 255.0
R, G, B = a[..., 0], a[..., 1], a[..., 2]
H, W = S.shape

# ① 胶囊本体：受限生长（每轮只允许长进 cand，绝不越过胶囊边缘）
cand = ((G >= 95) & (R <= 122)).astype(np.uint8) * 255
grow = Image.new("L", (W, H), 0)
ImageDraw.Draw(grow).ellipse([W * 0.40 - 6, H * 0.31 - 6, W * 0.40 + 6, H * 0.31 + 6], fill=255)
for _ in range(420):
    grow = Image.fromarray((np.asarray(grow) & cand)).filter(ImageFilter.MaxFilter(5))
    if np.asarray(grow).sum() == 0:
        break
blob = np.asarray(grow) > 0
ys, xs = np.where(blob)
px0, px1, py0, py1 = xs.min(), xs.max(), ys.min(), ys.max()
print(f"胶囊生长 bbox x[{px0},{px1}] y[{py0},{py1}]  {blob.sum()} px")

# ② 银白耳机（含头梁、耳罩、白色波形条）
silver = (S < 0.34) & (V > 0.36) & (B > 20)
# ③ 琥珀点
amber = (R > 165) & (G > 95) & (B < 125) & (S > 0.45)

mask = Image.new("L", (W, H), 0)
d = ImageDraw.Draw(mask)
d.ellipse([px0, py0, px1, py1], fill=255)                       # 胶囊（椭圆，边缘平滑）
mask = Image.fromarray(np.maximum(np.asarray(mask), (silver | amber).astype(np.uint8) * 255))
mask = mask.filter(ImageFilter.MaxFilter(3)).filter(ImageFilter.GaussianBlur(1.1))

alpha = np.asarray(mask).astype(np.float64) / 255.0
edge = np.ones_like(alpha)
edge[:8, :] = edge[-8:, :] = edge[:, :8] = edge[:, -8:] = 0
alpha *= edge

rgba = np.dstack([a.astype(np.uint8), (alpha * 255).astype(np.uint8)])
# ==================== 脱跳描边 ====================
# 白底上的致命问题：银白耳机与白背景同色，边界直接消失，整个耳机"糊"进背景。
# 因此沿主体外缘补一圈极细的浅青灰描边 —— 只加在 alpha 之外（ring），不侵占主体本身，
# 所以耳机/胶囊的原色一点不动。分三级半径由外向内叠加，让描边外沿自然渐隐，
# 不会出现一圈生硬的灰色轮廓线。
mask = (alpha > 0.45).astype(np.uint8) * 255
_mi = Image.fromarray(mask, "L")

EDGE_RGB = (162, 176, 169)          # #A2B0A9 浅青灰：比纯灰多一点绿，与胶囊同族
rgb_out = a.astype(np.uint8).copy()
alpha_out = alpha.copy()
for radius, level in ((13, 0.13), (9, 0.30), (5, 0.52), (3, 0.66)):
    dilated = np.asarray(_mi.filter(ImageFilter.MaxFilter(2 * radius + 1)))
    ring = (dilated > 127) & (alpha < 0.35)
    rgb_out[ring] = EDGE_RGB
    alpha_out[ring] = level          # 由外向内依次覆盖 → 描边外沿自动渐隐
print(f"描边 {int((alpha_out > 0.05).sum() - (alpha > 0.05).sum())} px")

rgba = np.dstack([rgb_out, (alpha_out * 255).astype(np.uint8)])
cut = Image.fromarray(rgba, "RGBA")
cut.save("tools/white_cutout.png")
for name, bgc in (("white", (255, 255, 255)), ("green", (6, 55, 34))):
    canvas = Image.new("RGBA", cut.size, bgc + (255,))
    canvas.alpha_composite(cut)
    canvas.resize((512, 512), Image.LANCZOS).save(f"tools/_cut_{name}.png")
print("覆盖率 {:.1%}".format((alpha > 0.5).mean()))

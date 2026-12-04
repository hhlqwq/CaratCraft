"""以已知配饰轮廓制作独立材质示意, 不推断金属成色和宝石种类."""

import math
from pathlib import Path
import subprocess


ROOT = Path(__file__).resolve().parents[2]
DESTINATION = ROOT / "apps/miniapp/static/images/material-previews"
SIZE = 192
BACKGROUND = (250, 246, 242)
SILVER = (194, 198, 205)
STONE = (221, 229, 235)


def light(nx, ny, nz, color, roughness=10):
    """模拟宽柔光和暗面反射, 让薄边和孔位仍清楚可辨."""
    diffuse = max(0, -.44 * nx - .56 * ny + .71 * nz)
    sheen = max(0, -.18 * nx - .39 * ny + .90 * nz) ** roughness
    bounce = max(0, .78 * nx + .35 * ny + .51 * nz) ** 2
    value = .28 + .57 * diffuse + .27 * bounce
    return tuple(min(255, round(tone * value + 106 * sheen)) for tone in color)


def bead(x, y, cx, cy, rx, ry, color=SILVER):
    """椭球或凸面扣件, 坐标用于区分形状而非标注实测尺寸."""
    dx, dy = (x - cx) / rx, (y - cy) / ry
    radius = dx * dx + dy * dy
    if radius > 1:
        return None
    return light(dx, dy, math.sqrt(1 - radius), color)


def ring(x, y, cx, cy, outer_x, outer_y, tube):
    """带可见内孔的扣圈, 使用近似环面法线."""
    dx, dy = (x - cx) / outer_x, (y - cy) / outer_y
    radius = math.hypot(dx, dy)
    cross = (radius - (1 - tube)) / tube
    if radius == 0 or abs(cross) > 1:
        return None
    return light(cross * dx / radius, cross * dy / radius, math.sqrt(1 - cross ** 2), SILVER)


def setting(x, y, cx, cy, size):
    """画出三处独立镶位和切面, 不将外观解释为钻石材质."""
    dx, dy = (x - cx) / size, (y - cy) / size
    if abs(dx) + abs(dy) > 1:
        return None
    if abs(dx) + abs(dy) > .80:
        return light(dx, dy, .52, SILVER)
    return light(math.copysign(.35, dx), math.copysign(.32, dy), .87, STONE, 5)


def part(code, x, y):
    """葫芦扣头、三石扣、定位珠和凸纹隔珠各用独立外形."""
    if code == "a2":
        return (ring(x, y, 96, 43, 12, 13, .23) or bead(x, y, 96, 75, 17, 23)
                or bead(x, y, 96, 112, 28, 32) or bead(x, y, 96, 144, 3.5, 13))
    if code == "a3":
        if head := ring(x, y, 96, 47, 12, 12, .24):
            return head
        for cx, cy in ((72, 81), (121, 81), (96, 110)):
            if facet := setting(x, y, cx, cy, 23):
                return facet
        return bead(x, y, 96, 143, 3.5, 16)
    if code == "a4":
        if rim := ring(x, y, 117, 87, 30, 36, .23):
            return rim
        if ((x - 117) / 17) ** 2 + ((y - 87) / 20) ** 2 < 1:
            return (63, 59, 63)
        return bead(x, y, 93, 99, 47, 36)
    if rim := ring(x, y, 123, 85, 17, 22, .25):
        return rim
    if ((x - 123) / 9) ** 2 + ((y - 85) / 13) ** 2 < 1:
        return (68, 63, 68)
    lobes = ((68, 93), (77, 75), (96, 70), (114, 71), (125, 103),
             (74, 115), (91, 127), (110, 120), (93, 94), (109, 100))
    for cx, cy in sorted(lobes, key=lambda pair: (x - pair[0]) ** 2 + (y - pair[1]) ** 2):
        if metal := bead(x, y, cx, cy, 18, 17):
            return metal
    return None


def background(x, y):
    """以软阴影锚定零件, 保留统一暖白底."""
    shadow = 24 * math.exp(-((x - 103) / 34) ** 2 - ((y - 147) / 8) ** 2)
    return tuple(round(channel - shadow) for channel in BACKGROUND)


def draw(code):
    """四点采样抗锯齿, 输出独立 JPEG 和同源 WebP 备用图."""
    pixels = bytearray()
    for y in range(SIZE):
        for x in range(SIZE):
            samples = [part(code, x + dx, y + dy) or background(x + dx, y + dy)
                       for dx, dy in ((.25, .25), (.75, .25), (.25, .75), (.75, .75))]
            pixels.extend(sum(sample[channel] for sample in samples) // 4 for channel in range(3))
    ppm = f"P6\n{SIZE} {SIZE}\n255\n".encode() + pixels
    jpeg = DESTINATION / f"{code}.jpg"
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "image2pipe", "-c:v", "ppm",
                    "-i", "pipe:0", "-q:v", "3", str(jpeg)], input=ppm, check=True)
    subprocess.run(["cwebp", "-quiet", "-q", "83", str(jpeg), "-o",
                    str(DESTINATION / f"{code}.webp")], check=True)


if __name__ == "__main__":
    for material in ("a2", "a3", "a4", "a5"):
        draw(material)
        print("已生成独立配饰图 " + material, flush=True)

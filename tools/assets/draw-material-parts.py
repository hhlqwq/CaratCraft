"""绘制四张独立配饰轮廓图, 仅表达已知零件结构."""

import math
from pathlib import Path
import subprocess


ROOT = Path(__file__).resolve().parents[2]
DESTINATION = ROOT / "apps/miniapp/static/images/material-previews"
SIZE = 192
BACKGROUND = (249, 245, 241)
METAL = (201, 194, 202)
INK = (95, 83, 98)
EDGE = (153, 141, 153)
LIGHT = (237, 232, 234)


def oval(x, y, cx, cy, rx, ry, fill=METAL):
    """按设计坐标绘制带轮廓的椭圆."""
    distance = math.hypot((x - cx) / rx, (y - cy) / ry)
    if distance > 1:
        return None
    return INK if distance > 1 - 2.4 / min(rx, ry) else fill


def part(code, x, y):
    """四款独立形态依次为葫芦吊扣、三石扣、定位珠和凸纹隔珠."""
    if code == "a2":
        return (oval(x, y, 96, 43, 10, 10, BACKGROUND)
                or oval(x, y, 96, 72, 17, 21, LIGHT) or oval(x, y, 96, 109, 27, 30)
                or (EDGE if abs(x - 96) < 2 and 136 < y < 149 else None))
    if code == "a3":
        if oval(x, y, 96, 46, 11, 12, BACKGROUND):
            return oval(x, y, 96, 46, 11, 12, BACKGROUND)
        for cx, cy in ((71, 76), (121, 76), (96, 104)):
            offset = abs(x - cx) / 20 + abs(y - cy) / 21
            if offset <= 1:
                return INK if offset > .85 else LIGHT if x < cx else METAL
        return EDGE if abs(x - 96) < 2 and 123 < y < 149 else None
    if code == "a4":
        return oval(x, y, 120, 92, 16, 24, BACKGROUND) or oval(x, y, 97, 97, 45, 34)
    if oval(x, y, 121, 88, 11, 14, BACKGROUND):
        return oval(x, y, 121, 88, 11, 14, BACKGROUND)
    for cx, cy in ((70, 94), (82, 76), (96, 69), (112, 74), (122, 89), (75, 111),
                   (92, 123), (111, 115), (94, 94), (110, 97)):
        shade = oval(x, y, cx, cy, 17, 16)
        if shade:
            return shade
    return None


def draw(code):
    """四点采样抗锯齿, 输出独立 JPEG 和同源 WebP 备用图."""
    pixels = bytearray()
    for y in range(SIZE):
        for x in range(SIZE):
            samples = [part(code, x + dx, y + dy) or BACKGROUND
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

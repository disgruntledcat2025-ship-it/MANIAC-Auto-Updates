#!/usr/bin/env python3
"""Generate the two cosmetic ice textures used by MANIAC's Yeti freeze visuals."""
from pathlib import Path
import math
import struct
import zlib


def png_bytes(width, height, pixels):
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            raw.extend(pixels[y * width + x])
    def chunk(kind, data):
        return (struct.pack(">I", len(data)) + kind + data
                + struct.pack(">I", zlib.crc32(kind + data) & 0xffffffff))
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(bytes(raw), 9))
            + chunk(b"IEND", b""))


def put_line(grid, width, height, x0, y0, x1, y1, color, radius=0):
    dx, sx = abs(x1 - x0), 1 if x0 < x1 else -1
    dy, sy = -abs(y1 - y0), 1 if y0 < y1 else -1
    err = dx + dy
    while True:
        for oy in range(-radius, radius + 1):
            for ox in range(-radius, radius + 1):
                x, y = x0 + ox, y0 + oy
                if 0 <= x < width and 0 <= y < height:
                    grid[y * width + x] = color
        if x0 == x1 and y0 == y1:
            break
        e2 = 2 * err
        if e2 >= dy:
            err += dy
            x0 += sx
        if e2 <= dx:
            err += dx
            y0 += sy


def make_ice_texture():
    w = h = 64
    pixels = []
    for y in range(h):
        for x in range(w):
            facet = (x * 13 + y * 7 + (x // 5) * 17 + (y // 6) * 9) % 31
            band = int(10 * math.sin((x + 2 * y) * 0.19))
            r = max(72, min(216, 95 + facet * 2 + band))
            g = max(142, min(248, 174 + facet * 2 + band))
            b = max(198, min(255, 220 + facet + band))
            a = 224 + (facet % 32)
            if x in (0, 1, 62, 63) or y in (0, 1, 62, 63):
                r, g, b, a = 207, 246, 255, 255
            if ((x + 2 * y) % 29 in (0, 1) and (x * y) % 11 < 7):
                r, g, b, a = 232, 252, 255, 255
            if ((2 * x - y) % 37 in (0, 1) and (x + y) % 9 < 6):
                r, g, b, a = 170, 226, 255, 255
            pixels.append((r, g, b, a))

    # Branching crystalline veins, mirrored so the tile reads as one frozen slab.
    veins = [
        ((7, 5), (29, 24)), ((29, 24), (43, 16)), ((29, 24), (36, 43)),
        ((43, 16), (58, 8)), ((36, 43), (52, 56)), ((29, 24), (13, 41)),
        ((13, 41), (4, 54)), ((13, 41), (21, 58)),
        ((52, 8), (59, 20)), ((8, 25), (23, 31)), ((23, 31), (18, 44))
    ]
    for a, b in veins:
        put_line(pixels, w, h, *a, *b, (235, 252, 255, 250), 0)
    # A few crystalline glints.
    for x, y in ((8, 8), (49, 12), (34, 35), (13, 49), (55, 50), (26, 10)):
        put_line(pixels, w, h, x - 2, y, x + 2, y, (255, 255, 255, 255), 0)
        put_line(pixels, w, h, x, y - 2, x, y + 2, (255, 255, 255, 255), 0)

    return png_bytes(w, h, pixels)


def make_vignette():
    w = h = 256
    pixels = []
    for y in range(h):
        for x in range(w):
            edge = min(x, y, w - 1 - x, h - 1 - y)
            edge_strength = max(0.0, 1.0 - edge / 55.0)
            corner_strength = 0.0
            for cx, cy in ((0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1)):
                d = math.hypot(x - cx, y - cy)
                corner_strength = max(corner_strength, max(0.0, 1.0 - d / 92.0))
            pattern = 0.82 + 0.18 * (0.5 + 0.5 * math.sin(x * 0.13 + y * 0.19))
            alpha = int(min(215, (edge_strength ** 1.65 * 92
                                  + corner_strength ** 2.0 * 128) * pattern))
            # Keep the centre completely clear, with only a hint of icy blue near the edges.
            if alpha < 3:
                pixels.append((180, 232, 255, 0))
            else:
                fleck = ((x * 17 + y * 29 + (x // 7) * 11) % 23 == 0)
                r, g, b = (226, 249, 255) if fleck else (157, 218, 250)
                if edge < 3 or fleck:
                    r, g, b = 244, 254, 255
                pixels.append((r, g, b, alpha))

    # Fine branching frost along each corner and side edge.
    for origin in ((0, 0), (255, 0), (0, 255), (255, 255)):
        ox, oy = origin
        sx = 1 if ox == 0 else -1
        sy = 1 if oy == 0 else -1
        branches = [
            (0, 0, 38, 13), (0, 0, 18, 42), (15, 7, 55, 22),
            (10, 20, 24, 61), (28, 13, 68, 8), (18, 42, 52, 59),
            (45, 23, 74, 38), (7, 37, 35, 72)
        ]
        for x0, y0, x1, y1 in branches:
            put_line(pixels, w, h, ox + sx*x0, oy + sy*y0,
                     ox + sx*x1, oy + sy*y1, (229, 250, 255, 228), 1)

    return png_bytes(w, h, pixels)


root = Path("patch/src/main/resources/assets/maniacgamemod")
(root / "textures/entity").mkdir(parents=True, exist_ok=True)
(root / "textures/gui").mkdir(parents=True, exist_ok=True)
(root / "textures/entity/yeti_freeze_ice.png").write_bytes(make_ice_texture())
(root / "textures/gui/yeti_frost_vignette.png").write_bytes(make_vignette())
print("Generated 64x64 blue ice slab texture and 256x256 frosted-edge vignette.")

#!/usr/bin/env python3
"""Draws the simple models of JunkArcade into src/main/resources/assets. Needs nothing but Python.

Run it after changing something here; models made in Blockbench can simply be put next to the results.
"""
import json, math, random, struct, zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent / "src/main/resources/assets/junkarcade"
SIDE = math.tan(math.radians(22.5))


def png(name, w, h, pixel):
    raw = b"".join(b"\0" + b"".join(bytes(max(0, min(255, int(c))) for c in pixel(x, y)) for x in range(w)) for y in range(h))
    chunk = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    path = ROOT / "textures/item" / f"{name}.png"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def write(path, data):
    path = ROOT / path
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, separators=(",", ":")) + "\n")


def model(name, textures, elements, tinted=False):
    write(f"models/item/{name}.json", {"textures": {k: f"junkarcade:item/{v}" for k, v in textures.items()} | {"particle": f"junkarcade:item/{next(iter(textures.values()))}"}, "elements": elements})
    item = {"type": "minecraft:model", "model": f"junkarcade:item/{name}"}
    if tinted:
        item["tints"] = [{"type": "minecraft:custom_model_data", "index": 0, "default": 16777215}]
    write(f"items/{name}.json", {"model": item})


def box(x1, y1, z1, x2, y2, z2, faces, angle=0, tint=False):
    """faces: name -> (texture, [u1, v1, u2, v2])"""
    e = {"from": [round(v, 4) for v in (x1, y1, z1)], "to": [round(v, 4) for v in (x2, y2, z2)],
         "faces": {f: {"texture": "#" + t, "uv": uv} | ({"tintindex": 0} if tint else {}) for f, (t, uv) in faces.items()}}
    if angle:
        e["rotation"] = {"origin": [8, 8, 8], "axis": "y", "angle": angle}
    return e


def octagon(r, y1, y2, side, cap=None, tint=False):
    """A solid eight-sided prism: four crossed boxes, whose ends are the eight sides."""
    out, half, full = [], r * SIDE, [0, 0, 16, 16]
    for angle in (0, 45):
        for turned in (False, True):
            x, z = (half, r) if not turned else (r, half)
            faces = {f: (side, full) for f in (("north", "south") if not turned else ("east", "west"))}
            if cap:
                faces |= {f: (cap, [8 - x, 8 - z, 8 + x, 8 + z]) for f in ("up", "down")}
            out.append(box(8 - x, y1, 8 - z, 8 + x, y2, 8 + z, faces, angle, tint))
    return out


def shell(r, thick, y1, y2, sides, edge):
    """The same without the inside: eight panes. sides: texture for each pair of opposite panes."""
    out, half, full = [], r * SIDE, [0, 0, 16, 16]
    i = 0
    for angle in (0, 45):
        for turned in (False, True):
            for sign in (-1, 1):
                near, far = sorted((8 + sign * r, 8 + sign * (r - thick)))
                b = (8 - half, y1, near, 8 + half, y2, far) if not turned else (near, y1, 8 - half, far, y2, 8 + half)
                faces = {f: (sides[i % len(sides)], full) for f in (("north", "south") if not turned else ("east", "west"))}
                faces |= {f: (edge, [0, 0, 16, 2]) for f in ("up", "down")}
                out.append(box(*b, faces, angle))
                i += 1
    return out


def lerp(a, b, t):
    return tuple(x + (y - x) * t for x, y in zip(a, b))


random.seed(7)

# ---------------------------------------------------------------- water sort

# panes of glass: nearly nothing in the middle, light along the edges, and a gleam on some
png("tube/glass", 16, 16, lambda x, y: (222, 240, 255, 120 if x in (0, 15) else 34))
png("tube/gleam", 16, 16, lambda x, y: (255, 255, 255, 190 if x in (4, 5) else 110 if x in (3, 6, 9) else 120 if x in (0, 15) else 40))
png("tube/rim", 16, 16, lambda x, y: (238, 248, 255, 225 if y < 5 else 185))
model("tube", {"glass": "tube/glass", "gleam": "tube/gleam", "rim": "tube/rim"},
      shell(6, 0.5, -15, 31, ["glass", "gleam", "gleam", "glass", "gleam", "glass", "glass", "gleam"], "rim")
      + shell(6.7, 1.2, 30, 32, ["rim"], "rim")
      + octagon(6, -16, -15, "rim", "rim"))

# white, to be tinted: a little darker to the sides, with bubbles
bubbles = {(random.randrange(16), random.randrange(16)) for _ in range(9)}
png("liquid/side", 16, 16, lambda x, y: lerp((205,) * 3 + (255,), (255,) * 3 + (255,), 1 - abs(x - 7.5) / 9) if (x, y) not in bubbles else (255, 255, 255, 255))
png("liquid/top", 16, 16, lambda x, y: (255, 255, 255, 255) if math.hypot(x - 7.5, y - 7.5) > 4 else (236, 236, 236, 255))
model("liquid", {"side": "liquid/side", "top": "liquid/top"}, octagon(5.2, 0, 16, "side", "top", True), tinted=True)

grain = [random.uniform(-12, 12) for _ in range(256)]
png("cork/side", 16, 16, lambda x, y: tuple(c + grain[(y * 16 + x) % 256] for c in ((196, 146, 92) if (x * 7 + y * 5) % 11 else (150, 104, 62))) + (255,))
png("cork/top", 16, 16, lambda x, y: tuple(c + grain[(x * 16 + y) % 256] for c in ((214, 166, 110) if (x * 5 + y * 3) % 13 else (166, 118, 72))) + (255,))
model("cork", {"side": "cork/side", "top": "cork/top"}, octagon(5.2, 4, 9, "side", "top") + octagon(6.6, 9, 13, "side", "top"))


def night(x, y):
    """Behind the tubes: a dim gradient with soft lights."""
    base = lerp((58, 44, 104), (18, 24, 58), y / 63)
    glow = [(18, 14, 11, (255, 170, 210)), (74, 20, 15, (120, 200, 255)), (108, 46, 12, (255, 214, 140)), (40, 48, 14, (150, 140, 255)), (92, 8, 7, (180, 255, 214))]
    for cx, cy, r, c in glow:
        d = math.hypot(x - cx, y - cy) / r
        if d < 1:
            base = lerp(base, c, 0.30 * (1 - d * d))
    return base + (255,)


png("backdrop", 128, 64, night)
model("backdrop", {"all": "backdrop"}, [box(-16, 0, 7.75, 32, 16, 8.25, {"north": ("all", [0, 0, 16, 16]), "south": ("all", [0, 0, 16, 16])})])

png("wood", 16, 16, lambda x, y: tuple(c + (grain[y * 16 + x // 4] * 0.8) - (26 if y % 8 == 7 else 0) for c in (150, 104, 66)) + (255,))
png("wood_light", 16, 16, lambda x, y: tuple(c + (grain[y * 16 + x // 5] * 0.6) for c in (188, 138, 92)) + (255,))
side = {f: ("side", [0, 0, 16, 8]) for f in ("north", "south", "east", "west")}
model("shelf", {"side": "wood", "top": "wood_light"}, [box(-16, 4, 0, 32, 12, 16, side | {"up": ("top", [0, 0, 16, 16]), "down": ("side", [0, 0, 16, 16])})])

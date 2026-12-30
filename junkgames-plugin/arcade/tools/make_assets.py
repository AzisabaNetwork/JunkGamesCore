#!/usr/bin/env python3
"""Draws the simple models of JunkArcade, and those of the lobby, into src/main/resources/assets. Needs nothing but Python.

Run it after changing something here; models made in Blockbench can simply be put next to the results.
"""
import json, math, random, struct, zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent / "src/main/resources/assets/junkarcade"
SPACE = "junkarcade"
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
    write(f"models/item/{name}.json", {"textures": {k: f"{SPACE}:item/{v}" for k, v in textures.items()} | {"particle": f"{SPACE}:item/{next(iter(textures.values()))}"}, "elements": elements})
    item = {"type": "minecraft:model", "model": f"{SPACE}:item/{name}"}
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


# ================================================================ a kit for more of them
#
# Models are made of boxes in pixels. Creatures stand on y = 0 in the middle (8, 8) and look north (-z); every bone is a
# model of its own, drawn where it belongs in the whole, so that the game only has to turn it around its joint.

COLORS = dict(
    white=(244, 244, 248), snow=(226, 232, 240), grey=(142, 148, 158), dark=(62, 66, 78), black=(34, 35, 44), steel=(176, 188, 204), rubber=(40, 40, 46),
    red=(224, 58, 62), crimson=(158, 32, 52), orange=(247, 140, 46), gold=(255, 200, 60), amber=(214, 146, 34), yellow=(255, 226, 92), lime=(132, 214, 74), green=(66, 156, 74),
    moss=(94, 128, 62), olive=(118, 146, 74), teal=(46, 160, 154), sky=(110, 198, 250), blue=(56, 116, 232), navy=(38, 52, 112), purple=(140, 82, 214), violet=(88, 46, 142), pink=(250, 142, 184),
    skin=(238, 188, 150), peach=(252, 210, 178), brown=(128, 84, 52), choco=(88, 54, 36), tan=(204, 158, 104), cookie=(218, 160, 90), bone=(232, 224, 200), ember=(255, 122, 30), ash=(70, 58, 62), glow=(255, 244, 170),
)


def material(name):
    path = ROOT / "textures/item/mat" / f"{name}.png"
    if name in material.done:
        return f"mat/{name}"
    material.done.add(name)
    base, r = COLORS[name], random.Random(name)
    blots = [[r.uniform(-1, 1) for _ in range(5)] for _ in range(5)]
    amount = 3 if name in ("glow", "white") else 9
    # soft blots and a little grain, as if painted by hand
    png(f"mat/{name}", 16, 16, lambda x, y: tuple(c + blots[y // 4][x // 4] * amount + r.uniform(-1, 1) * amount * 0.5 for c in base) + (255,))
    return f"mat/{name}"


material.done = set()


class Shape:
    def __init__(self, name, tinted=False):
        self.name, self.tinted, self.textures, self.elements = name, tinted, {}, []

    def _tex(self, path):
        key = path.replace("/", "_")
        self.textures[key] = path
        return key

    def box(self, x1, y1, z1, x2, y2, z2, color, turn=None, tint=False):
        """turn: (axis, angle, origin)"""
        t = self._tex(material(color))
        w, h, d = (min(16, abs(v)) for v in (x2 - x1, y2 - y1, z2 - z1))
        size = dict(north=(w, h), south=(w, h), east=(d, h), west=(d, h), up=(w, d), down=(w, d))
        e = box(min(x1, x2), min(y1, y2), min(z1, z2), max(x1, x2), max(y1, y2), max(z1, z2), {f: (t, [0, 0, round(a, 2), round(b, 2)]) for f, (a, b) in size.items()}, 0, tint)
        if turn:
            e["rotation"] = {"origin": list(turn[2]), "axis": turn[0], "angle": turn[1]}
        self.elements.append(e)
        return self

    def mirror(self, x1, y1, z1, x2, y2, z2, color, **k):
        """Twice, left and right of the middle."""
        self.box(x1, y1, z1, x2, y2, z2, color, **k)
        turn = k.pop("turn", None)
        if turn:
            k["turn"] = (turn[0], turn[1] if turn[0] == "x" else -turn[1], (16 - turn[2][0], turn[2][1], turn[2][2]))
        return self.box(16 - x2, y1, z1, 16 - x1, y2, z2, color, **k)

    def picture(self, texture, x1, y1, x2, y2, z, face="north", tint=False):
        """A flat picture just in front of something."""
        t = self._tex(texture)
        b = (x1, y1, z, x2, y2, z) if face in ("north", "south") else (x1, z, y1, x2, z, y2)
        self.elements.append(box(*b, {face: (t, [0, 0, 16, 16])}, 0, tint))
        return self

    def round(self, r, y1, y2, side, cap, at=(8, 8), tint=False):
        """An upright eight-sided pillar."""
        s, c = self._tex(material(side)), self._tex(material(cap))
        for e in octagon(r, y1, y2, s, c, tint):
            dx, dz = at[0] - 8, at[1] - 8
            for k in ("from", "to"):
                e[k] = [round(e[k][0] + dx, 3), e[k][1], round(e[k][2] + dz, 3)]
            if "rotation" in e:
                e["rotation"]["origin"] = [at[0], 8, at[1]]
            self.elements.append(e)
        return self

    def save(self):
        model(self.name, self.textures, self.elements, self.tinted)
        SHAPES.append(self.name)
        return self


SHAPES = []

# ---------------------------------------------------------------- pictures


def inside(shape, x, y):
    """How much of a pixel lies in the shape, for smooth edges."""
    return sum(shape(x + dx / 4 + 0.125, y + dy / 4 + 0.125) for dx in range(4) for dy in range(4)) / 16


def layers(name, size, *parts, back=None):
    """parts: (shape on a 16x16 field, colour), the later ones on top"""
    k = 16 / size

    def pixel(x, y):
        c = list(back or (0, 0, 0, 0))
        for shape, color in parts:
            a = inside(lambda px, py: shape(px * k, py * k), x, y)
            if a > 0:
                old = c[3] / 255
                new = a + old * (1 - a)
                c = [(color[i] * a + c[i] * old * (1 - a)) / new for i in range(3)] + [new * 255]
        return c
    png(name, size, size, pixel)
    return name


circle_ = lambda cx, cy, r: lambda x, y: math.hypot(x - cx, y - cy) < r
oval = lambda cx, cy, rx, ry: lambda x, y: ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 < 1
rect = lambda x1, y1, x2, y2: lambda x, y: x1 <= x < x2 and y1 <= y < y2
minus = lambda a, b: lambda x, y: a(x, y) and not b(x, y)
either = lambda *s: lambda x, y: any(f(x, y) for f in s)


def poly(*pts):
    def f(x, y):
        hit = False
        for (x1, y1), (x2, y2) in zip(pts, pts[1:] + pts[:1]):
            if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
                hit = not hit
        return hit
    return f


star = lambda cx, cy, r, n=5, deep=0.45, start=-90: poly(*[(cx + math.cos(math.radians(start + i * 180 / n)) * (r if i % 2 == 0 else r * deep), cy + math.sin(math.radians(start + i * 180 / n)) * (r if i % 2 == 0 else r * deep)) for i in range(n * 2)])
heart = lambda x, y: ((x - 8) / 5.2) ** 2 + (-(y - 7.6) / 5.2 - abs((x - 8) / 5.2) ** 0.7 * 0.62) ** 2 < 1
W, K = (255, 255, 255), (40, 38, 52)

# ---------------------------------------------------------------- 3つ消し: ten pieces

ICONS = {
    "apple": [(either(circle_(6.2, 9, 4), circle_(9.8, 9, 4)), (232, 52, 60)), (rect(7.5, 2.6, 8.6, 6), (110, 70, 44)), (oval(10.6, 3.9, 2.2, 1.1), (92, 190, 80)), (oval(5.2, 7.6, 1, 1.6), (255, 150, 150))],
    "cherry": [(either(poly((8.6, 2.4), (9.4, 2.4), (5.6, 9), (4.8, 9)), poly((8.6, 2.4), (9.4, 2.4), (11.8, 9), (11, 9))), (84, 150, 66)), (circle_(5, 10.6, 2.9), (206, 24, 66)), (circle_(11.2, 10.9, 2.9), (232, 44, 84)), (oval(10.8, 2.9, 2.4, 1.1), (112, 200, 84)), (circle_(4.1, 9.7, 0.8), (255, 170, 190)), (circle_(10.3, 10, 0.8), (255, 170, 190))],
    "star": [(star(8, 8.4, 6.6), (255, 196, 40)), (star(8, 8.4, 4), (255, 232, 130))],
    "heart": [(heart, (240, 62, 110)), (oval(5.4, 6, 1.2, 1.7), (255, 176, 200))],
    "gem": [(poly((4, 4), (12, 4), (14.4, 7.2), (8, 14), (1.6, 7.2)), (70, 190, 250)), (poly((4, 4), (6, 7.2), (1.6, 7.2)), (150, 226, 255)), (poly((6, 7.2), (10, 7.2), (8, 14)), (130, 216, 255)), (poly((12, 4), (14.4, 7.2), (10, 7.2)), (44, 150, 230)), (poly((6, 7.2), (8, 4), (10, 7.2)), (220, 246, 255))],
    "clover": [(rect(7.5, 9, 8.6, 14), (58, 128, 60)), (either(*[either(circle_(8 + dx * 2.7 - dy * 1.2, 7.4 + dy * 2.7 + dx * 1.2, 2), circle_(8 + dx * 2.7 + dy * 1.2, 7.4 + dy * 2.7 - dx * 1.2, 2)) for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))]), (72, 186, 82)), (circle_(8, 7.4, 1), (160, 232, 140))],
    "moon": [(minus(circle_(7.6, 8, 5.8), circle_(10.6, 6.4, 5)), (150, 130, 250)), (star(12.2, 5, 1.7), (255, 230, 130)), (star(10.4, 10.2, 1.1), (255, 230, 130))],
    "bolt": [(poly((9.6, 1.6), (3.6, 9), (7.4, 9), (6, 14.6), (12.6, 6.6), (8.6, 6.6)), (255, 214, 30)), (poly((9, 3.4), (5, 8.4), (7, 8.4)), (255, 244, 160))],
    "flower": [(either(*[circle_(8 + math.cos(a * math.pi / 3) * 3.7, 8 + math.sin(a * math.pi / 3) * 3.7, 2.4) for a in range(6)]), (255, 150, 206)), (circle_(8, 8, 2.2), (255, 206, 70)), (circle_(7.4, 7.4, 0.7), (255, 240, 170))],
    "fish": [(oval(7, 8, 4.9, 3.4), (60, 160, 240)), (poly((10.8, 8), (14.6, 4.6), (14.6, 11.4)), (40, 126, 214)), (poly((6, 5), (9.4, 5), (7, 2.8)), (40, 126, 214)), (circle_(4.6, 7.3, 1), W), (circle_(4.4, 7.4, 0.5), K), (oval(7.6, 9.4, 2.4, 1), (150, 212, 255))],
}
for name, parts in ICONS.items():
    layers(f"tile/{name}", 32, *parts)
    s = Shape(f"tile_{name}")
    # a thick plate with rounded corners
    s.box(1, 2, 6.5, 15, 14, 10, "white").box(2, 1, 6.5, 14, 15, 10, "white").box(1.5, 1.5, 6.6, 14.5, 14.5, 9.9, "white")
    s.box(1.4, 1.6, 10, 14.6, 14.4, 11.5, "teal")
    s.picture(f"tile/{name}", 2.4, 2.4, 13.6, 13.6, 6.45).save()

# ---------------------------------------------------------------- 2048: a tile for every number

DIGITS = {"0": "757", "1": "262", "2": "0", "3": "0"}
FONT = dict(zip("0123456789", ["111101101101111", "010110010010111", "111001111100111", "111001111001111", "101101111001001", "111100111001111", "111100111101111", "111001010010010", "111101111101111", "111101111001111"]))
TILES = [(238, 228, 218), (237, 218, 186), (242, 177, 121), (245, 149, 99), (246, 124, 95), (246, 94, 59), (237, 207, 114), (237, 200, 80), (120, 206, 110), (62, 180, 130), (60, 176, 226), (72, 122, 236), (128, 92, 232), (190, 80, 214), (60, 58, 78)]
for i, color in enumerate(TILES):
    text = str(2 << i)
    pixel, wide = 2 if len(text) < 4 else 1, len(text) * 4 - 1
    left, top = (32 - wide * pixel * (2 if len(text) < 3 else 1)) // 2, 0
    zoom = pixel * (2 if len(text) < 3 else 1)
    zoom = {1: 4, 2: 4, 3: 2, 4: 2, 5: 1}[len(text)]
    left, top = (32 - wide * zoom) // 2, (32 - 5 * zoom) // 2
    ink = (112, 102, 92) if i < 2 else W

    def face(x, y, text=text, color=color, zoom=zoom, left=left, top=top, ink=ink):
        cx, cy = (x - left) // zoom, (y - top) // zoom
        if 0 <= cy < 5 and 0 <= cx < len(text) * 4 - 1 and cx % 4 < 3 and FONT[text[cx // 4]][cy * 3 + cx % 4] == "1":
            return ink + (255,)
        edge = min(x, y, 31 - x, 31 - y)
        shine = 1.10 if y < 3 else 0.86 if y > 28 else 1.04 - y / 400
        return tuple(c * shine for c in color) + (255 if edge > 1 or x + y > 2 and (31 - x) + y > 2 and x + 31 - y > 2 and 62 - x - y > 2 else 0,)
    png(f"num/{text}", 32, 32, face)
    COLORS[f"num{i}"] = tuple(int(c * 0.78) for c in color)
    s = Shape(f"num_{i + 1}")
    s.box(0.7, 1.2, 6, 15.3, 14.8, 9, f"num{i}").box(1.2, 0.7, 6, 14.8, 15.3, 9, f"num{i}").picture(f"num/{text}", 0.7, 0.7, 15.3, 15.3, 5.95).save()
COLORS["slot"] = (90, 82, 96)
COLORS["board"] = (58, 52, 68)
Shape("num_slot").box(0.7, 0.7, 8, 15.3, 15.3, 9, "slot").save()
Shape("board").box(0, 0, 7, 16, 16, 9, "board").save()
COLORS["felt"] = (44, 104, 96)
Shape("felt").box(0, 0, 7, 16, 16, 9, "felt").save()

# ---------------------------------------------------------------- 駐車場脱出, seen from above: the front is north

COLORS["asphalt"] = (74, 78, 88)
# nine by nine places
png("lot", 144, 144, lambda x, y: tuple(c + random.uniform(-5, 5) for c in ((206, 206, 198) if (x % 16 in (0, 15) and y % 16 in (0, 1, 2, 3, 12, 13, 14, 15) or y % 16 in (0, 15) and x % 16 in (0, 1, 2, 3, 12, 13, 14, 15)) else COLORS["asphalt"])) + (255,))
model("lot", {"all": "lot"}, [box(-16, -16, 7, 32, 32, 9, {"north": ("all", [0, 0, 16, 16])})])


def car(name, back, build):
    s = Shape(name, True)
    for z in (-3 if back < 25 else -8, back - 6):
        s.mirror(0.6, 0, z, 3, 4, z + 4.5, "rubber").mirror(0.5, 1.2, z + 1.4, 0.7, 2.8, z + 3, "steel")
    build(s)
    s.save()


def sedan(s):
    s.box(1.6, 1.4, -5.6, 14.4, 5.4, 21.6, "white", tint=True).box(2.4, 1.2, -6.4, 13.6, 4.6, 22.4, "white", tint=True)
    s.box(2.6, 5.4, 2.6, 13.4, 8.6, 16.4, "navy").box(3.2, 8.4, 5, 12.8, 9.4, 14.4, "white", tint=True)
    s.box(3, 5.45, 1.4, 13, 7.6, 2.6, "sky").box(3.2, 5.45, 16.4, 12.8, 7.4, 17.4, "sky")
    s.mirror(2.4, 3, -6.7, 5, 4.6, -6.3, "glow").mirror(2.4, 3, 22.3, 5, 4.4, 22.7, "red").box(5.8, 2, -6.7, 10.2, 3.4, -6.35, "dark")
    s.mirror(0.4, 5, 3.4, 1.8, 6.2, 4.8, "white", tint=True).box(7, 5.42, -5, 9, 5.6, 1.4, "white")


def truck(s):
    s.box(1.8, 1.2, -13.6, 14.2, 9.4, -2, "white", tint=True).box(2.4, 5, -14, 13.6, 8.6, -13.5, "sky").box(2.2, 9.4, -12, 13.8, 10.2, -3, "white", tint=True)
    s.mirror(2.4, 2.2, -14.1, 5, 3.8, -13.5, "glow").box(5.6, 1.6, -14, 10.4, 3.4, -13.5, "dark")
    s.box(1.2, 2.4, -1, 14.8, 12.6, 29.6, "snow").box(1, 11.6, -1.2, 15, 12.4, 29.8, "white", tint=True).box(1, 3, -1.2, 15, 4, 29.8, "white", tint=True)
    s.mirror(2, 2.6, 29.6, 4.4, 4, 30, "red").box(6.6, 12.62, 4, 9.4, 12.8, 24, "white", tint=True)


car("car", 21, sedan)
car("truck", 29, truck)

# ---------------------------------------------------------------- ピン抜き

Shape("pin").box(-12, 7, 7, 26, 9, 9, "steel").box(-14, 6.4, 6.4, -11, 9.6, 9.6, "gold").box(-13.4, 7.4, 5.8, -11.6, 8.6, 6.4, "yellow").box(26, 5, 7, 32, 7, 9, "gold").box(26, 9, 7, 32, 11, 9, "gold").box(30, 5, 7, 32, 11, 9, "gold").box(24.6, 5, 7, 26.6, 11, 9, "gold").save()
png("drop/water", 16, 16, lambda x, y: lerp((120, 210, 255), (36, 116, 236), y / 15) + (215,) if (x * 3 + y * 5) % 19 else (226, 246, 255, 235))
png("drop/lava", 16, 16, lambda x, y: (255, 226, 96, 255) if math.sin(x * 1.1 + math.sin(y * 0.9) * 2) > 0.72 else lerp((255, 140, 36), (206, 42, 16), y / 15) + (255,))
for n in ("water", "lava"):
    s = Shape(f"drop_{n}")
    t = s._tex(f"drop/{n}")
    for b in ((2, 0, 2, 14, 12, 14), (0, 2, 2, 16, 10, 14), (2, 2, 0, 14, 10, 16), (4, 12, 4, 12, 15, 12), (6, 15, 6, 10, 17.5, 10)):
        s.elements.append(box(*b, {f: (t, [0, 0, 16, 16]) for f in ("north", "south", "east", "west", "up", "down")}))
    s.save()
s = Shape("drop_tnt")
for x in (2.6, 8, 13.4):
    s.round(2.6, 1, 14, "red", "bone", (x, 8)).box(x - 0.4, 14, 7.6, x + 0.4, 17, 8.4, "dark")
s.box(-0.2, 5, 5.2, 16.2, 6.6, 10.8, "dark").box(-0.2, 9, 5.2, 16.2, 10.6, 10.8, "dark").box(7.2, 17, 7.2, 8.8, 18.6, 8.8, "ember").save()
s = Shape("drop_gold")
r = random.Random(3)
for i in range(16):
    x, z, y = r.uniform(3, 13), r.uniform(4, 12), (i // 4) * 2.1
    s.box(x - 2.6, y, z - 2.6, x + 2.6, y + 1.4, z + 2.6, "gold" if i % 3 else "yellow", turn=("y", r.choice((0, 22.5, 45, -22.5)), (round(x, 2), y, round(z, 2))))
s.box(6, 8.6, 6, 10, 12, 10, "red", turn=("y", 45, (8, 8, 8))).save()


def stones(x, y):
    row = y // 8
    edge = y % 8 == 7 or (x + (8 if row % 2 else 0)) % 16 == 15
    r = random.Random(row * 31 + (x + (8 if row % 2 else 0)) // 16)
    return tuple((52 if edge else c + r.uniform(-9, 9)) + random.uniform(-3, 3) for c in (92, 96, 116)) + (255,)


png("castle", 64, 64, stones)
model("castle", {"all": "castle"}, [box(-16, -16, 7, 32, 32, 9, {"north": ("all", [0, 0, 16, 16])})])
Shape("throne").box(1, 0, 3, 15, 3, 15, "crimson").box(0, 0, 13, 16, 24, 16, "gold").box(2, 3, 12.6, 14, 22, 13.2, "crimson").mirror(0, 3, 4, 2.4, 8, 13, "gold").mirror(0, 24, 13, 3, 27, 16, "gold").box(6, 24, 13, 10, 28, 16, "red").save()

# ---------------------------------------------------------------- balls and rocks

pent = lambda x, y: tuple(c + random.uniform(-4, 4) for c in ((46, 48, 60) if star(8, 8, 3.6, 5, 0.86)(x + .5, y + .5) or min(math.hypot(x + .5 - a, y + .5 - b) for a in (0, 16) for b in (0, 16)) < 3 else (246, 246, 250))) + (255,)
png("ball", 16, 16, pent)
s = Shape("ball")
t = s._tex("ball")
for b in ((0, 3, 3, 16, 13, 13), (3, 0, 3, 13, 16, 13), (3, 3, 0, 13, 13, 16), (1.6, 1.6, 3, 14.4, 14.4, 13), (1.6, 3, 1.6, 14.4, 13, 14.4), (3, 1.6, 1.6, 13, 14.4, 14.4)):
    s.elements.append(box(*b, {f: (t, [0, 0, 16, 16]) for f in ("north", "south", "east", "west", "up", "down")}))
s.save()
cracks = [(random.uniform(0, 32), random.uniform(0, 32)) for _ in range(9)]


def magma(x, y):
    """Lumps of rock with light between them."""
    near = sorted(min(math.hypot(x - a - dx, y - b - dy) for dx in (-32, 0, 32) for dy in (-32, 0, 32)) for a, b in cracks)
    gap = near[1] - near[0]
    if gap < 1.1:
        return (255, 214, 92, 255)
    return lerp((236, 96, 26), tuple(c + random.uniform(-7, 7) for c in COLORS["ash"]), min(1, (gap - 1.1) / 1.6)) + (255,)


png("magma", 32, 32, magma)
s = Shape("meteor")
t = s._tex("magma")
r = random.Random(11)
for i in range(7):
    a = [r.uniform(-1, 4) for _ in range(3)]
    b = [16 - r.uniform(-1, 4) for _ in range(3)]
    e = box(*a, *b, {f: (t, [0, 0, 16, 16]) for f in ("north", "south", "east", "west", "up", "down")})
    if i:
        e["rotation"] = {"origin": [8, 8, 8], "axis": "xyz"[i % 3], "angle": r.choice((22.5, 45, -22.5))}
    s.elements.append(e)
s.save()

# ---------------------------------------------------------------- クッキー工場

for name, dough, chips in (("cookie", "cookie", "choco"), ("cookie_gold", "gold", "amber")):
    s = Shape(name)
    # lies on its back: the face is north
    for angle in (0, 22.5, 45, -22.5):
        for w, h in ((7.8, 3.3), (3.3, 7.8)):
            s.box(8 - w, 8 - h, 6, 8 + w, 8 + h, 10, dough, turn=("z", angle, (8, 8, 8)) if angle else None)
    r = random.Random(5)
    for i in range(12):
        a, d = i * 2.4 + r.uniform(-0.3, 0.3), 1 + math.sqrt(i / 12) * 5.6
        x, y = 8 + math.cos(a) * d, 8 + math.sin(a) * d
        s.box(x - 0.9, y - 0.8, 5.3, x + 0.9, y + 0.8, 6.4, chips, turn=("z", r.choice((0, 22.5, 45)), (round(x, 2), round(y, 2), 6)))
    s.save()
Shape("shop_cursor").box(3, 4, 7, 5, 15, 9, "white").box(5, 5.4, 7, 7, 13, 9, "white").box(7, 7, 7, 9, 11, 9, "white").box(9, 6.6, 7, 11.4, 8.6, 9, "white").box(7, 2, 7, 9, 7.4, 9, "white", turn=("z", 22.5, (8, 6, 8))).box(2.4, 3.4, 9, 4.6, 15.6, 9.6, "dark").save()
Shape("shop_granny").box(4, 0, 5, 12, 7, 11, "violet").box(4.4, 7, 4.6, 11.6, 13, 11.4, "peach").box(4, 11, 4.2, 12, 14.4, 11.8, "snow").box(6, 14, 7, 10, 16.6, 11, "snow").mirror(4.8, 9.2, 4.2, 7.4, 11, 4.6, "dark").mirror(5.4, 9.6, 4.1, 6.8, 10.6, 4.3, "sky").box(1, 2, 3, 15, 4, 5, "tan").save()
s = Shape("shop_field").box(1, 0, 1, 15, 3, 15, "brown")
for x in (3, 6.4, 9.8, 13):
    for z in (4, 8, 12):
        s.box(x - 0.5, 3, z - 0.5, x + 0.5, 10, z + 0.5, "amber").box(x - 1, 9, z - 1, x + 1, 13.4, z + 1, "gold")
s.save()
Shape("shop_mine").box(1, 0, 3, 15, 13, 15, "grey").box(4, 0, 2.8, 12, 9, 3.4, "black").mirror(2.6, 0, 2, 4.4, 10, 4, "brown").box(2, 9.4, 2, 14, 11.4, 4, "brown").box(3, 13, 6, 9, 15, 12, "grey").box(10.6, 5, 2.2, 13.4, 7, 3.2, "sky").box(5.6, 0, 0, 10.4, 3.4, 4.4, "steel").box(6.2, 3, 0.6, 9.8, 4.6, 3.8, "choco").save()
Shape("shop_factory").box(1, 0, 3, 15, 8, 15, "red").box(1, 8, 3, 15, 9, 15, "dark").mirror(2.4, 9, 9, 5.4, 15, 12, "snow").mirror(2.2, 14, 8.8, 5.6, 15.4, 12.2, "red").box(6, 0, 2.8, 10, 5, 3.4, "dark").mirror(2, 3, 2.8, 5, 6, 3.4, "glow").save()
s = Shape("shop_portal").box(6.4, 3, 7, 9.6, 13, 9, "purple").box(4.6, 4.6, 7.2, 11.4, 11.4, 8.8, "pink")
for a in (0, 45):
    s.box(3, 0.6, 6.4, 13, 2.6, 9.6, "black", turn=("z", a, (8, 8, 8)) if a else None).box(3, 13.4, 6.4, 13, 15.4, 9.6, "black", turn=("z", a, (8, 8, 8)) if a else None).box(0.6, 3, 6.4, 2.6, 13, 9.6, "black", turn=("z", a, (8, 8, 8)) if a else None).box(13.4, 3, 6.4, 15.4, 13, 9.6, "black", turn=("z", a, (8, 8, 8)) if a else None)
s.save()

# ---------------------------------------------------------------- creatures


def eyes(name, white, iris, angry=0):
    """Two eyes on a 16x8 strip of a square picture."""
    lid = lambda cx, way: poly((cx - 3, 3), (cx + 3, 3), (cx + 3, 3 + (angry if way > 0 else 0)), (cx - 3, 3 + (angry if way < 0 else 0)))
    parts = []
    for cx, way in ((4, 1), (12, -1)):
        parts += [(oval(cx, 8, 2.8, 4.4), white), (oval(cx + way * 0.5, 8.6, 1.5, 2.7), iris), (circle_(cx - 0.4, 6.8, 0.8), W)]
        if angry:
            parts.append((poly((cx - 3.4, 2), (cx + 3.4, 2), (cx + 3.4, 4 + (angry if way > 0 else 0)), (cx - 3.4, 4 + (angry if way < 0 else 0))), K))
    return layers(f"face/{name}", 32, *parts)


# the king: a robe to the ground, a beard, a crown
Shape("king_body").box(3, 0, 4, 13, 5, 12, "crimson").box(3.6, 5, 4.6, 12.4, 13, 11.4, "red").box(2.8, 0, 3.8, 13.2, 1.6, 12.2, "white").box(7, 1, 3.6, 9, 13, 4.8, "white").box(3.2, 11, 4, 12.8, 13.6, 12, "white").box(4, 6, 4.4, 12, 7.4, 11.6, "gold").save()
eyes("king", W, (52, 78, 150))
Shape("king_head").box(4, 13.4, 4, 12, 20.6, 12, "peach").box(4.4, 12, 3.2, 11.6, 16, 5, "snow").box(5.4, 10.6, 3.4, 10.6, 12.4, 4.8, "snow").box(5, 15.4, 3, 11, 16.6, 4.2, "white").box(7, 16, 2.8, 9, 17.6, 4, "skin").mirror(3.6, 14, 6, 4.4, 20.4, 12.2, "snow").picture("face/king", 4.6, 16.4, 11.4, 20, 3.95).box(3.6, 20.4, 3.6, 12.4, 22.6, 12.4, "gold").mirror(3.6, 22.6, 3.6, 5.4, 25, 5.4, "gold").mirror(3.6, 22.6, 10.6, 5.4, 25, 12.4, "gold").box(7, 22.6, 3.5, 9, 25.8, 5, "gold").box(7.2, 20.8, 3.2, 8.8, 22.2, 3.8, "red").save()
for side, x in (("l", 12.4), ("r", 1)):
    Shape(f"king_arm_{side}").box(x, 6, 6, x + 2.6, 12.8, 10, "red").box(x - 0.2, 5, 5.8, x + 2.8, 6.8, 10.2, "white").box(x + 0.2, 3.2, 6.6, x + 2.4, 5.2, 9.4, "peach").save()

# moles: come half out of the hole
for kind, fur, belly in (("mole", "brown", "tan"), ("mole_gold", "gold", "yellow"), ("mole_bomb", "dark", "grey")):
    eyes(kind, W if kind != "mole_bomb" else (255, 220, 90), K if kind != "mole_bomb" else (200, 30, 30), 2.4 if kind == "mole_bomb" else 0)
    s = Shape(kind).box(2.4, 0, 3.4, 13.6, 13, 13.6, fur).box(3.6, 13, 4.6, 12.4, 15, 12.6, fur).box(1.6, 0, 4.6, 14.4, 9, 12.4, fur).box(4.4, 0, 2.9, 11.6, 8, 4, belly)
    s.box(5, 7, 1.4, 11, 10.6, 4, belly).box(6.6, 9, 0.4, 9.4, 11, 2, "pink").box(7, 4.8, 2.4, 9, 7, 3, "white").picture(f"face/{kind}", 3.4, 8.6, 12.6, 13.4, 3.35)
    if kind == "mole":
        s.box(3, 14, 4, 13, 16, 13, "yellow").box(2.4, 13.6, 2.4, 13.6, 14.4, 13.4, "yellow").box(6.6, 14.6, 3.2, 9.4, 17, 4.4, "glow")
    elif kind == "mole_gold":
        s.box(4, 14.6, 5, 12, 16.6, 12, "crimson").mirror(4, 16.6, 5, 5.6, 18.6, 6.6, "crimson").box(7.2, 16.6, 5, 8.8, 19.4, 6.6, "crimson")
    else:
        s.box(7, 15, 7, 9, 18, 9, "bone").box(6.4, 18, 6.4, 9.6, 20.4, 9.6, "ember").box(7.2, 20.4, 7.2, 8.8, 22, 8.8, "glow")
    s.save()
    for side, x in (("l", 13.4), ("r", -0.8)):
        s = Shape(f"{kind}_paw_{side}").box(x, 3.4, 3, x + 3.4, 6.4, 8, "pink")
        for i in range(3):
            s.box(x + 0.2 + i * 1.1, 3.4, 1.4, x + 1 + i * 1.1, 4.8, 3.2, "bone")
        s.save()


def giant(name, skin, dark, cloth, trim, face, head, body=lambda s: None, right=lambda s, x: None):
    """Broad shoulders, short legs, long arms: six bones."""
    s = Shape(f"{name}_body").box(-1, 11, 3, 17, 23, 13, skin).box(0.6, 9, 3.6, 15.4, 12, 12.4, dark).box(1, 12, 2.2, 15, 19, 4, skin).box(0, 7.6, 3.2, 16, 11, 12.8, cloth).box(4.6, 3.6, 2.8, 11.4, 9, 3.6, cloth).box(-0.4, 10, 2.8, 16.4, 11.4, 13.2, trim).box(6.6, 9.6, 2.2, 9.4, 11.8, 3.2, "bone")
    body(s)
    s.save()
    s = Shape(f"{name}_head").box(3, 21, 1, 13, 29.6, 10, skin).box(2.4, 21, 0, 13.6, 24, 8, skin).box(3.4, 28, -0.2, 12.6, 29, 1.6, dark).picture(f"face/{face}", 3.6, 24.4, 12.4, 28.4, 0.95)
    head(s)
    s.save()
    for side, x, sign in (("l", 17, 1), ("r", -6, -1)):
        s = Shape(f"{name}_arm_{side}").box(x, 14, 4.4, x + 5, 23.4, 11.4, skin).box(x - 0.4, 20.6, 4, x + 5.4, 24.4, 12, trim).box(x - 0.2, 5, 4, x + 5.2, 14.4, 11, skin).box(x - 0.4, 8, 3.8, x + 5.4, 11, 11.2, cloth).box(x - 0.4, 2.4, 3.8, x + 5.4, 6, 10.6, dark)
        if side == "r":
            right(s, x)
        s.save()
    for side, x in (("l", 9), ("r", 1)):
        Shape(f"{name}_leg_{side}").box(x, 1.6, 4.4, x + 6, 9.6, 11.6, skin).box(x - 0.4, 0, 2.6, x + 6.4, 2.6, 12, dark).box(x + 0.4, 0.2, 1.8, x + 5.6, 1.6, 3, "bone").save()


eyes("ogre", (255, 236, 150), (190, 40, 30), 3)
eyes("lich", (150, 255, 210), (20, 90, 80), 2.6)


def ogre_head(s):
    s.mirror(3.4, 23, -1, 5, 27, 0.6, "bone").box(5.4, 22, -0.4, 10.6, 23, 0.6, "choco").box(6.4, 24, -1.4, 9.6, 26.4, 1, "moss").mirror(-1, 24.6, 4, 3, 27.4, 6, "olive").mirror(2, 29, 3, 4.4, 32, 5.4, "bone", turn=("z", 22.5, (3, 29, 4))).box(7, 29.4, 4, 9, 32, 9, "choco")


def club(s, x):
    s.box(x + 1, 3, -8, x + 4, 6, 14, "brown").box(x - 0.6, 1.4, -15.6, x + 5.6, 7.6, -5, "choco").box(x - 0.8, 1.2, -14, x + 5.8, 7.8, -12.6, "steel").box(x - 0.8, 1.2, -8, x + 5.8, 7.8, -6.6, "steel")
    for dy, dx in ((7.6, 2.5), (0, 2.5), (4, -1.6), (4, 6)):
        s.box(x + dx - 0.7, 0.4 + dy, -11.4, x + dx + 0.7, 1.9 + dy, -10, "bone")


giant("ogre", "olive", "moss", "brown", "choco", "ogre", ogre_head, lambda s: s.box(3, 19, 1.8, 13, 20, 3, "choco").mirror(4, 17.6, 1.6, 5.6, 20, 2.6, "bone").box(7.2, 17, 1.6, 8.8, 20, 2.6, "bone"), club)


def lich_head(s):
    s.box(4, 21.4, -0.3, 12, 23, 0.6, "black").mirror(5, 21.6, -0.5, 6, 23.2, 0.2, "bone").box(7, 21.6, -0.5, 9, 22.8, 0.2, "bone").box(2.4, 28.6, 0.4, 13.6, 30.6, 10.6, "gold")
    for x in (2.4, 5.6, 8.8, 11.8):
        s.box(x, 30.4, 0.4, x + 1.8, 32, 2.2, "gold")
    s.box(7.2, 28.8, -0.1, 8.8, 30.4, 0.6, "purple")


def scythe(s, x):
    s.box(x + 1.6, 3.4, -15, x + 3.4, 5.2, 24, "choco").box(x + 1.8, -12, -14.6, x + 3.2, 5, -11.6, "steel").box(x + 2, -14, -12, x + 3, -9, -6, "steel").box(x + 1.2, 3, -13.6, x + 3.8, 5.6, -11, "purple")


giant("lich", "teal", "navy", "violet", "gold", "lich", lich_head, lambda s: s.box(-1.6, 1, 12.6, 17.6, 23.6, 13.8, "violet").box(1.6, 13, 1.6, 14.4, 14, 2.6, "bone").box(1.6, 15.4, 1.6, 14.4, 16.4, 2.6, "bone").box(1.6, 17.8, 1.6, 14.4, 18.8, 2.6, "bone").box(7.2, 12.6, 1.5, 8.8, 19.4, 2.4, "bone"), scythe)

# fish: white where they take the colour of the day; the tail is a bone of its own
eyes("fish", W, K)
for kind in ("fish_round", "fish_long", "fish_angel", "shark"):
    s, t = Shape(kind, True), Shape(f"{kind}_tail", True)
    if kind == "fish_round":
        s.box(4, 2, 1, 12, 14, 14, "white", tint=True).box(3, 4, 3, 13, 12, 12, "white", tint=True).box(5, 3.6, 0, 11, 9, 2, "white", tint=True).box(4.6, 1.8, 2, 11.4, 5, 13, "snow").box(3.9, 5, 5, 12.1, 13.6, 7.4, "white").box(7, 14, 4, 9, 17, 11, "orange").mirror(1, 4, 6, 3.2, 8, 10, "orange", turn=("y", 22.5, (3, 6, 6)))
        s.mirror(3.4, 8, 1.4, 4.4, 11.4, 4.6, "white").mirror(3.1, 8.6, 1.6, 3.6, 10.8, 3.6, "black").box(6.4, 5.4, -0.4, 9.6, 6.6, 0.4, "crimson")
        t.box(7, 5, 13.6, 9, 11, 17, "white", tint=True).box(7.2, 2, 16.4, 8.8, 14, 21, "orange")
    elif kind == "fish_long":
        s.box(5, 4, -4, 11, 11.4, 16, "white", tint=True).box(5.6, 3.2, -2, 10.4, 5, 14, "snow").box(5.6, 5, -6.4, 10.4, 10, -4, "white", tint=True).box(4.8, 8, -2, 11.2, 9.2, 14, "white").box(7.4, 11.4, 2, 8.6, 14.4, 10, "sky").mirror(2.4, 4, 2, 5, 5, 6, "sky").mirror(4.6, 7.4, -4.4, 5.2, 9.6, -2.2, "white").mirror(4.4, 7.9, -4.2, 4.9, 9.2, -2.9, "black")
        t.box(7, 5.6, 15.6, 9, 10, 18.4, "white", tint=True).box(7.3, 2.6, 18, 8.7, 13, 22, "sky")
    elif kind == "fish_angel":
        s.box(6, 0, 1, 10, 16, 13, "white", tint=True).box(6.2, 3, -2, 9.8, 12, 2, "white", tint=True).box(5.8, 0.4, 4, 10.2, 15.6, 6, "navy").box(5.8, 0.4, 9, 10.2, 15.6, 11, "navy").box(7.3, 15, 6, 8.7, 22, 11, "white", tint=True, turn=("x", 22.5, (8, 15, 8))).box(7.3, -6, 6, 8.7, 1, 11, "white", tint=True, turn=("x", -22.5, (8, 1, 8))).mirror(5.6, 7.6, -0.4, 6.4, 10, 2, "white").mirror(5.4, 8.1, -0.2, 5.9, 9.6, 1.2, "black").box(7, 5.6, -2.6, 9, 7, -1.8, "crimson")
        t.box(7.2, 5, 12.6, 8.8, 11, 15, "white", tint=True).box(7.4, 1, 14.6, 8.6, 15, 19, "yellow")
    else:
        s.box(3, 3, -8, 13, 12, 14, "white", tint=True).box(3.6, 1.8, -6, 12.4, 5, 13, "white").box(4, 5, -13, 12, 11, -8, "white", tint=True).box(4.4, 3.4, -11, 11.6, 5.4, -7, "crimson").box(6.8, 12, -1, 9.2, 19, 5, "white", tint=True, turn=("x", 22.5, (8, 12, 2))).mirror(-3, 3.4, -2, 3.4, 5, 4, "white", tint=True, turn=("y", 22.5, (3, 4, 0))).mirror(2.6, 8, -8.6, 3.4, 10.4, -6.4, "white").mirror(2.4, 8.6, -8.4, 2.9, 9.9, -7.2, "black")
        for x in (4.8, 6.6, 8.4, 10.2):
            s.box(x, 4.2, -11.6, x + 1.1, 5.6, -11, "white")
        for z in (-4, -2, 0):
            s.mirror(2.8, 5, z, 3.1, 9, z + 0.8, "dark")
        t.box(6, 4.6, 13.6, 10, 9.6, 21, "white", tint=True).box(7, 2, 20, 9, 16, 25, "white", tint=True, turn=("x", 22.5, (8, 8, 21)))
    s.save()
    t.save()

# ---------------------------------------------------------------- 仲間を増やせ!

png("gate", 32, 32, lambda x, y: (255, 255, 255, 215 if min(x, 31 - x) < 1 or min(y, 31 - y) < 1 else 150 if (x + y) % 16 < 3 else 96))
s = Shape("gate", True)
t = s._tex("gate")
s.elements.append(box(-14, 1, 7.4, 30, 36 - 4, 8.6, {f: (t, [0, 0, 16, 16]) for f in ("north", "south")}, 0, True))
s.box(-16, 0, 5.5, -13, 32, 10.5, "snow").box(29, 0, 5.5, 32, 32, 10.5, "snow").box(-16, 29, 5, 32, 32, 11, "white", tint=True).box(-16.0, 0, 5, -12.6, 3, 11, "gold").box(28.6, 0, 5, 32, 3, 11, "gold").box(6, 28, 4.4, 10, 32, 11.6, "gold").save()
eyes("goblin", (255, 240, 120), (150, 30, 30), 2.4)
Shape("goblin").box(4.6, 5, 5, 11.4, 12, 11, "lime").box(4.2, 4, 4.6, 11.8, 7, 11.4, "brown").mirror(5, 0, 5.6, 7.4, 4.4, 10, "moss").box(3.4, 12, 3.4, 12.6, 20, 12, "lime").mirror(-1.6, 14.6, 7, 3.6, 17.6, 8.6, "lime", turn=("z", 22.5, (3.4, 16, 8))).picture("face/goblin", 3.8, 14.2, 12.2, 19, 3.35).box(6.8, 14.4, 1.4, 9.2, 16.2, 3.6, "green").mirror(5, 12.6, 3, 6, 14.4, 3.6, "bone").box(2.2, 6, 1.6, 4.4, 11, 8.6, "lime").box(11.6, 6, 5, 13.8, 11.6, 9, "lime").box(2.4, 6.6, -4, 4.2, 8.4, 2, "brown").box(2.6, 5.8, -9, 4, 9.2, -3.6, "steel").box(5, 19.6, 5, 11, 21.4, 11, "crimson").save()

# ---------------------------------------------------------------- だるまさんがころんだ


def daruma_face(x, y):
    X, Y = x / 4, y / 4
    c = COLORS["bone"] + (255,)
    for shape, color in ((either(poly((2, 3.6), (7, 5), (7, 6.2), (1.6, 5.4)), poly((14, 3.6), (9, 5), (9, 6.2), (14.4, 5.4))), K), (circle_(4.6, 8.2, 2.2), W), (circle_(11.4, 8.2, 2.2), W), (circle_(4.8, 8.4, 1.3), K), (circle_(11.2, 8.4, 1.3), K), (circle_(4.3, 7.8, 0.5), W), (circle_(10.7, 7.8, 0.5), W), (oval(8, 13, 2.6, 0.8), (196, 40, 44)), (either(poly((4, 11.2), (7.4, 10.6), (7.4, 11.6), (3.6, 13.4)), poly((12, 11.2), (8.6, 10.6), (8.6, 11.6), (12.4, 13.4))), K)):
        if shape(X, Y):
            c = color + (255,)
    return c


png("face/daruma", 64, 64, daruma_face)
s = Shape("daruma")
s.round(9, 1, 5, "crimson", "crimson").round(11, 4, 20, "red", "red").round(10, 19, 24, "red", "red").round(8, 23, 27, "red", "red").round(5, 26, 28.4, "red", "red")
s.box(1, 11.4, -4.4, 15, 24, -2.4, "bone").picture("face/daruma", 1.6, 11.8, 14.4, 23.6, -4.45)
for i in range(3):
    s.mirror(-2.2 + i * 0.7, 6 + i * 2.6, -3.4 - i * 0.2, -0.4 + i * 0.7, 9.4 + i * 2.6, -1, "gold")
s.box(4, 5, -4, 12, 10, -2.6, "gold").box(6.8, 5.6, -4.3, 9.2, 9.4, -3.9, "crimson").save()

# ---------------------------------------------------------------- 数字の塔

eyes("slime", W, K)
png("jelly", 16, 16, lambda x, y: lerp((150, 236, 130), (70, 176, 84), y / 15) + (205,))
s = Shape("foe_slime")
t = s._tex("jelly")
for b in ((1, 0, 2, 15, 9, 14), (2, 9, 3, 14, 12, 13), (0, 0, 4, 16, 6, 12)):
    s.elements.append(box(*b, {f: (t, [0, 0, 16, 16]) for f in ("north", "south", "east", "west", "up", "down")}))
s.picture("face/slime", 3, 3, 13, 10.6, 1.9).box(6, 2.4, 1.7, 10, 3.6, 2.1, "crimson").save()
eyes("bat", (255, 90, 90), K, 2)
s = Shape("foe_bat").box(4.6, 6, 5, 11.4, 14, 11, "violet").picture("face/bat", 4.4, 8.4, 11.6, 13, 4.95).mirror(4.6, 13.8, 6, 6.6, 17, 8, "violet").mirror(6, 6.4, 4.7, 6.9, 8, 5.2, "bone")
s.mirror(-3, 7, 7.4, 4.8, 13.4, 8.4, "purple", turn=("z", 22.5, (4.8, 11, 8))).mirror(-9, 9, 7.5, -2, 15, 8.3, "purple", turn=("z", 0, (0, 0, 0))).save()
eyes("bones", K, (255, 90, 60))
Shape("foe_bones").mirror(5, 0, 7, 6.8, 6, 9, "bone").box(4.6, 5.6, 6.4, 11.4, 7, 9.6, "bone").box(7.2, 6, 7, 8.8, 13, 9, "bone").box(4.4, 8, 6, 11.6, 9, 10, "bone").box(4.4, 10, 6, 11.6, 11, 10, "bone").box(4, 12, 6, 12, 13, 10, "bone").box(4, 13, 4, 12, 20, 12, "bone").picture("face/bones", 4.2, 15, 11.8, 19.4, 3.95).box(5.4, 13.4, 3.8, 10.6, 14.8, 4.2, "dark").box(2, 6, 7, 3.8, 13, 9, "bone").box(12.2, 6, 7, 14, 13, 9, "bone").box(2.2, 5.4, -2, 3.6, 7, 8, "brown").box(2, 4.8, -10, 3.8, 7.6, -1.6, "steel").box(3.6, 19.6, 3.6, 12.4, 21.6, 12.4, "steel").box(7.2, 21.6, 4, 8.8, 24, 12, "crimson").save()
eyes("dragon", (255, 220, 60), (180, 20, 20), 2.6)
Shape("foe_dragon").box(3, 0, 4, 13, 11, 15, "crimson").box(4.4, 0.6, 3.6, 11.6, 10, 4.4, "amber").mirror(2, 0, 1.4, 5.6, 3, 6, "crimson").box(5, 10, 2, 11, 16, 8, "crimson").box(3.6, 14, -2, 12.4, 21.6, 7, "crimson").box(4.4, 13.6, -6, 11.6, 17.4, -1.6, "crimson").picture("face/dragon", 3.8, 16.6, 12.2, 21.2, -2.05).mirror(4, 21, 3, 5.8, 25.6, 5, "bone").mirror(5, 12.8, -5.8, 6, 14, -5, "bone").mirror(5.4, 16.2, -6.2, 6.4, 17, -5.8, "black").mirror(-7, 7, 10, 3.2, 17, 11, "ember", turn=("y", 22.5, (3, 10, 10))).box(7, 11, 14, 9, 13, 16, "amber").box(6.4, 1, 14.6, 9.6, 4, 23, "crimson").save()
Shape("bonus_potion").box(4, 0, 4, 12, 8, 12, "sky").box(3.2, 1, 3.2, 12.8, 7, 12.8, "sky").box(4.4, 1, 3.1, 11.6, 5, 3.3, "pink").box(6, 8, 6, 10, 12, 10, "snow").box(5.4, 12, 5.4, 10.6, 13.4, 10.6, "white").box(6.4, 13.4, 6.4, 9.6, 16, 9.6, "tan").save()
s = Shape("trap_spikes").box(0, 0, 3, 16, 2, 13, "dark")
for x in (2, 6, 10, 14):
    for z in (5.6, 10.4):
        s.box(x - 1.3, 2, z - 1.3, x + 1.3, 4.6, z + 1.3, "steel").box(x - 0.8, 4.6, z - 0.8, x + 0.8, 7.4, z + 0.8, "steel").box(x - 0.4, 7.4, z - 0.4, x + 0.4, 9.6, z + 0.4, "white")
s.save()
eyes("hero", W, (40, 110, 200))
Shape("hero").mirror(5, 0, 6, 7.6, 5, 10, "navy").box(4.4, 5, 5.6, 11.6, 12, 10.4, "blue").box(4.2, 5, 5.4, 11.8, 6.4, 10.6, "brown").box(3.8, 12, 3.8, 12.2, 20, 12.2, "peach").picture("face/hero", 4, 14, 12, 18.6, 3.75).box(3.4, 17.8, 3.4, 12.6, 21.6, 12.6, "amber").mirror(3.2, 13, 7, 4.2, 19, 12.4, "amber").box(3.8, 5, 10.4, 12.2, 12.4, 11.4, "red").box(1.8, 6, 6, 4.2, 11.6, 9.6, "blue").box(11.8, 6, 6, 14.2, 11.6, 9.6, "blue").box(2, 5.6, -1, 4, 7.4, 7, "gold").box(2.2, 5.2, -12, 3.8, 7.8, -1, "steel").box(0.8, 5.8, -1.6, 5.2, 7.2, -0.6, "gold").box(12.4, 4, 3.4, 15.4, 12, 4.8, "sky").box(13.2, 5.4, 3.1, 14.6, 10.6, 3.5, "gold").save()

# ---------------------------------------------------------------- ブタ競馬: the jockey wears the colour

eyes("pig", W, K)
Shape("racer_body", True).box(3, 6, -2, 13, 15, 16, "pink").box(4, 8, -9, 12, 16, -1.6, "pink").box(5.4, 9, -11, 10.6, 12.4, -9, "peach").mirror(6.2, 10, -11.3, 7.2, 11.4, -10.9, "choco").picture("face/pig", 4.2, 12, 11.8, 15.8, -9.05).mirror(3.4, 15, -6, 6, 18, -4, "pink").box(7.2, 12, 16, 8.8, 14, 18.4, "pink").box(2.6, 13, 2, 13.4, 15.6, 11, "white", tint=True).mirror(2.4, 8, 5, 3.2, 14, 8, "brown").box(5, 15.6, 4, 11, 22, 9, "white", tint=True).mirror(3, 13, 3, 5, 18, 6, "snow").box(5, 22, 3.4, 11, 27.6, 9.4, "peach").box(4.6, 25, 3, 11.4, 29, 9.8, "white", tint=True).box(4.6, 25, 0.6, 11.4, 26, 3.2, "white", tint=True).mirror(3.4, 18, -2, 5, 20, 5, "white", tint=True).save()
Shape("racer_front").mirror(3.4, 0, -1, 6.4, 6.6, 2.4, "pink").mirror(3.2, 0, -1.2, 6.6, 1.6, 2.6, "choco").save()
Shape("racer_back").mirror(3.4, 0, 11.6, 6.4, 6.6, 15, "pink").mirror(3.2, 0, 11.4, 6.6, 1.6, 15.2, "choco").save()

# ---------------------------------------------------------------- odds and ends

s = Shape("beam").box(-16, 6, 6, 32, 10, 10, "brown")
for i, x in enumerate(range(-15, 27, 6)):
    s.box(x, 5.4, 5.4, x + 2.4, 10.6, 10.6, "red" if i % 2 else "white").box(x + 3.6, 10, 7.2, x + 5, 12.4, 8.8, "steel").box(x + 3.6, 7.2, 3.6, x + 5, 8.8, 6, "steel")
s.save()
Shape("hub").round(6, 0, 20, "steel", "dark").round(7.4, 2, 5, "gold", "gold").round(7.4, 14, 17, "gold", "gold").box(6, 20, 6, 10, 23, 10, "red").save()
eyes("bomb", W, (200, 30, 30), 3)
s = Shape("bomb").round(7, 2, 13, "black", "black").round(5, 0.6, 15, "black", "black").box(6, 15, 6, 10, 17, 10, "steel").box(7.2, 17, 7.2, 8.8, 21, 8.8, "bone", turn=("z", 22.5, (8, 17, 8))).box(5.4, 20, 6.8, 8, 22.6, 9.2, "ember").box(5.9, 22.4, 7.2, 7.5, 24, 8.8, "glow").picture("face/bomb", 3, 4.6, 13, 11.6, 0.95)
s.save()
Shape("chair").box(-1, 0, -1, 17, 2, 17, "crimson").mirror(-1.3, 0, -1.3, 1.6, 9, 1.6, "gold").mirror(-1.3, 0, 14.4, 1.6, 9, 17.3, "gold").box(-1, 2, -1, 17, 7, 17, "red").box(-1, 7, -1, 17, 8.4, 1.4, "gold").mirror(-1, 7, 1, 1.4, 11, 15, "gold").box(-1, 7, 14.6, 17, 24, 17, "gold").box(1, 9, 14, 15, 22, 14.8, "red").mirror(-1, 24, 14.6, 1.6, 26.4, 17, "yellow").save()


def pit(x, y):
    d, a = math.hypot(x - 31.5, y - 31.5) / 32, math.atan2(y - 31.5, x - 31.5)
    if d > 0.97:
        return (0, 0, 0, 0)
    if d > 0.86:
        return lerp((150, 90, 240), (255, 180, 255), 0.5 + 0.5 * math.sin(a * 6)) + (255,)
    swirl = 0.5 + 0.5 * math.sin(a * 3 + d * 14)
    return lerp((8, 6, 16), (64, 34, 110), swirl * d * 0.8) + (255,)


png("pit", 64, 64, pit)
model("pit", {"all": "pit"}, [box(0, 7.9, 0, 16, 8.1, 16, {"up": ("all", [0, 0, 16, 16])})])
png("ice", 16, 16, lambda x, y: (235, 250, 255, 200) if min(x, y, 15 - x, 15 - y) < 1 or (x - y) % 11 == 3 and 3 < x < 12 else (150, 214, 255, 96))
s = Shape("ice")
t = s._tex("ice")
for b in ((1, 0, 1, 15, 31, 15), (0, 0, 3, 16, 20, 13), (3, 0, 0, 13, 24, 16)):
    s.elements.append(box(*b, {f: (t, [0, 0, 16, 16]) for f in ("north", "south", "east", "west", "up")}))
s.box(-1, 0, -1, 17, 2, 17, "snow").save()

# ================================================================ the lobby, which belongs to the core

ROOT, SPACE = ROOT.parents[6] / "junkgames-core/src/main/resources/assets/junkgames", "junkgames"
material.done = set()

# a stall around the guide of a category, in its colour; its floor is at -16 and its front looks north
s = Shape("booth", tinted=True)
s.box(-15, -16, -4, 31, -15, 28, "tan").box(-16, -16, -5, 32, -15.4, 29, "white", tint=True)
s.box(-13, -15, 26, 29, 25, 27, "navy").box(-13, 3, 25.6, 29, 4.4, 26, "gold").box(-13, 23, 25.4, 29, 25, 26, "gold")
for z in (-4, 25):
    s.mirror(-15, -15, z, -12, 30, z + 3, "white", tint=True).mirror(-15.6, -15, z - 0.6, -11.4, -12, z + 3.6, "gold").mirror(-15.4, 22, z - 0.4, -11.6, 23.4, z + 3.4, "gold")
s.mirror(-15, -15, 2, -9, -4, 22, "tan").mirror(-15.6, -4, 1.4, -8.4, -2.6, 22.6, "white", tint=True)
for i in range(8):
    x = -16 + i * 6
    s.box(x, 30, -5, x + 6, 31.4, 29, "white", tint=i % 2 == 0).box(x, 25.5 if i % 2 else 24.5, -6, x + 6, 31.4, -5, "white", tint=i % 2 == 0)
# wares and lamps
s.mirror(-13.6, -2.6, 5, -10.4, 1, 8.2, "red").mirror(-13.2, -2.6, 11, -10.8, 2, 13.4, "sky").mirror(-13.6, -2.6, 16, -10.4, 0, 19.4, "yellow")
s.mirror(-9.4, 26, -3, -6.6, 28.8, -0.2, "glow").mirror(-8.4, 28.8, -2, -7.6, 30, -1.2, "dark")
s.save()

# what floats above the stalls; the middle is at (8, 8, 8)
layers("sign/play", 32, (rect(0, 0, 16, 16), (60, 120, 236)), (circle_(8, 8, 5.6), (255, 255, 255)), (poly((6.2, 4.8), (11.6, 8), (6.2, 11.2)), (236, 64, 72)))
Shape("sign_ad").box(2.5, -1, 6.6, 13.5, 17, 9.4, "black").box(2, -0.4, 7, 14, 16.4, 9, "steel").picture("sign/play", 3.4, 1.6, 12.6, 15.2, 6.55).picture("sign/play", 3.4, 1.6, 12.6, 15.2, 9.45, "south").box(6.8, -0.4, 6.4, 9.2, 0.8, 9.6, "steel").save()
Shape("sign_survival").box(1, 1, 2.5, 15, 8, 13.5, "brown").box(1, 8.6, 2.5, 15, 13, 13.5, "tan").box(0.6, 8, 2.1, 15.4, 8.8, 13.9, "dark").mirror(0.6, 0.8, 2.1, 2.6, 13.3, 13.9, "gold").box(6.6, 6, 1.4, 9.4, 10, 2.6, "gold").box(7.4, 7, 1.2, 8.6, 8.4, 1.5, "black").save()
s = Shape("sign_pvp")
for angle, z in ((45, 6.6), (-45, 8.6)):
    t = ("z", angle, (8, 8, 8))
    s.box(6.8, 3, z, 9.2, 18, z + 1, "steel", turn=t).box(7.6, 3, z - 0.2, 8.4, 19.4, z + 1.2, "white", turn=t).box(4.6, 1.6, z - 0.5, 11.4, 3.2, z + 1.5, "gold", turn=t).box(7.2, -2.4, z - 0.1, 8.8, 1.6, z + 1.1, "choco", turn=t).box(6.8, -4, z - 0.4, 9.2, -2.2, z + 1.4, "red", turn=t)
s.save()
s = Shape("sign_action")
# row by row, from the top
for i, (x1, x2) in enumerate(((7, 13), (6.2, 12), (5.4, 11), (4.6, 10), (3.8, 13), (3, 12), (7, 11), (6.4, 9.8), (5.8, 8.4), (5.2, 7))):
    s.box(x1, 16 - i * 2, 6.4, x2, 18 - i * 2, 9.6, "yellow" if i < 6 else "gold")
s.save()
s = Shape("sign_race").box(1.4, -3, 7.2, 3, 19, 8.8, "tan").box(1, 18.6, 6.8, 3.4, 20.6, 9.2, "gold")
for i in range(5):
    for j in range(4):
        s.box(3 + i * 2.6, 8 + j * 2.6, 7.5 + (0.5, 0, -0.5, 0, 0.5)[i], 5.6 + i * 2.6, 10.6 + j * 2.6, 8.5 + (0.5, 0, -0.5, 0, 0.5)[i], "black" if (i + j) % 2 else "white")
s.save()
Shape("sign_role").box(2, 2, 6, 14, 14, 10, "red").box(3.4, 0.4, 6.4, 12.6, 2, 10, "red").box(3, 14, 6.4, 13, 15.4, 10, "crimson").mirror(3, 14, 6.6, 5.2, 18, 9, "bone", turn=("z", 22.5, (4, 14, 8))).mirror(3.6, 8, 5.5, 6.8, 10.4, 6.2, "glow").mirror(4.9, 8.4, 5.2, 6, 9.8, 5.6, "black").mirror(3, 10.8, 5.2, 7, 12, 6.2, "black", turn=("z", -22.5, (5, 11, 6))).box(6.9, 5.8, 4.8, 9.1, 8, 6.2, "crimson").box(4.4, 3, 5.5, 11.6, 5, 6.2, "black").mirror(4.6, 3, 5.1, 5.8, 6, 6, "white").save()
Shape("sign_brain").round(5.6, 6, 15, "yellow", "yellow").round(4, 4, 17, "glow", "glow").round(3, 0, 4.2, "steel", "steel").round(3.4, 0.6, 1.4, "dark", "dark").round(3.4, 2.4, 3.2, "dark", "dark").round(1.6, -1.2, 0, "black", "black").save()
Shape("sign_party").box(2, 0, 2, 14, 10, 14, "pink").box(1.4, 10, 1.4, 14.6, 13, 14.6, "purple").box(6.8, -0.2, 1.2, 9.2, 13.3, 14.8, "yellow").box(1.2, -0.2, 6.8, 14.8, 13.3, 9.2, "yellow").mirror(3.4, 13, 6.8, 7.6, 16.4, 9.2, "yellow", turn=("z", -22.5, (8, 13, 8))).box(6.8, 13, 6.6, 9.2, 15, 9.4, "gold").save()
Shape("sign_parkour").box(4.6, 0, 1.6, 11.4, 5.6, 14, "red").box(4.8, 5.6, 7.4, 11.2, 13, 14.2, "red").box(4.2, -1.6, 0.8, 11.8, 0.2, 14.6, "white").box(4.5, 11.6, 7, 11.5, 13.6, 14.6, "white").box(6, 5.4, 3.4, 10, 6.4, 7.4, "white").mirror(3, 6, 9, 4.8, 8, 17, "snow").mirror(3, 8.2, 9, 4.8, 10.2, 19, "white").mirror(3, 10.4, 9, 4.8, 12.4, 21, "snow").save()
layers("sign/question", 32, (rect(0, 0, 16, 16), (255, 196, 54)), (rect(0, 0, 16, 1), (190, 122, 24)), (rect(0, 15, 16, 16), (190, 122, 24)), (rect(0, 0, 1, 16), (190, 122, 24)), (rect(15, 0, 16, 16), (190, 122, 24)),
       (either(minus(minus(circle_(8, 6, 3.6), circle_(8, 6, 1.6)), rect(0, 6.4, 7, 16)), rect(7, 7.6, 9, 10.6), rect(7, 11.6, 9, 13.6)), (255, 255, 255)))
s = Shape("sign_other")
t = s._tex("sign/question")
s.elements.append(box(1, 1, 1, 15, 15, 15, {f: (t, [0, 0, 16, 16]) for f in ("north", "south", "east", "west", "up", "down")}))
s.save()
Shape("trophy").round(5.6, -16, -13, "black", "black").round(4.4, -13, -11.6, "gold", "gold").round(1.5, -11.6, -4, "gold", "gold").round(2.4, -8, -6.6, "yellow", "yellow").round(4, -4, -1, "gold", "gold").round(6, -1, 9, "gold", "amber").round(6.7, 9, 11, "yellow", "amber").mirror(-1.6, 6, 7, 2, 7.8, 9, "gold").mirror(-1.6, 1, 7, 0.2, 7, 9, "gold").mirror(-1.6, 0, 7, 2.4, 1.8, 9, "gold").box(6.4, 2, 1.7, 9.6, 6.4, 2.4, "white").save()

print(len(SHAPES), "shapes")

#!/usr/bin/env python3
"""Builds the AreaCosmetics resource pack: models, textures, item definitions, pets.json and the zip.

    pip install pillow && python3 tools/make_pack.py

Everything is drawn here in code. Lengths are pixels (1/16 block). Hats: the head is x -4..4, y 0..8,
z -4..4 (the skin's outer layer reaches 0.5 further). Pets: ground at y 0, front towards -z.
"""
import colorsys
import json
import math
import random
import shutil
import zipfile
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
PACK, DIST = ROOT / "pack", ROOT / "dist"
NS = "areacosmetics"
TEXELS = 2          # texture pixels per model pixel
ATLAS = 512
MOVING = 128        # size of the animated texture
FRAMES, TICKS = 40, 2   # one loop is 4 seconds; every animation has to end where it starts
FACES = ("north", "south", "west", "east", "up", "down")
MIN_FORMAT, MAX_FORMAT = 46, 104   # 1.21.4 (item model definitions) to 26.4.1; 26.2 is 88, 26.3 is 97


# ------------------------------------------------------------------ colours

def rgb(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def ramp(base):
    """Seven tones, dark to light. Shadows drift towards blue-violet, lights towards yellow."""
    h, s, v = colorsys.rgb_to_hsv(*(c / 255 for c in rgb(base)))
    out = []
    for i in range(-3, 4):
        to = 0.72 if i < 0 else 0.13
        d = ((to - h + 0.5) % 1) - 0.5
        hh = (h + d * abs(i) * (0.045 if i < 0 else 0.035)) % 1
        ss = min(1, s * (1 + 0.10 * -i) + (0.025 * -i if i < 0 else 0)) if i < 0 else s * (1 - 0.13 * i)
        vv = v * (1 + 0.135 * i) if i < 0 else v + (1 - v) * 0.27 * i
        out.append(tuple(round(c * 255) for c in colorsys.hsv_to_rgb(hh, max(0, min(1, ss)), max(0, min(1, vv)))))
    return out


C = dict(
    fox="#ee8434", foxdark="#4a2c33", cream="#fff0dc", inner="#f2a7a0", navy="#34406e", ink="#231d30",
    orange="#ffa033", scarf="#e0517f", corgi="#dd9a4e", tongue="#f4859a", green="#1f7a62", teal="#2f9d8d",
    aqua="#7fe0cf", belly="#fbe8bd", gold="#f7bd3a", quartz="#f1ebe3", steel="#a7adbd", dark="#383b4c",
    cyan="#5fe9f7", pink="#f7a3c6", blossom="#ffc9de", deep="#e8679c", white="#fffaf6", wood="#7d5237",
    leaf="#6fae45", violet="#6a4bc4", purple="#b46bf5", yellow="#fcc734", lamp="#ffe26e", obsidian="#3a2f55",
    ice="#c9f4ff", magenta="#ff6fcf", petalwhite="#fff1f6", mint="#a9ecd2")


# ------------------------------------------------------------------ geometry

# Top left, top right and bottom left corner of each face seen from outside; 0 = from, 1 = to
CORNERS = {"north": ((1, 1, 0), (0, 1, 0), (1, 0, 0)), "south": ((0, 1, 1), (1, 1, 1), (0, 0, 1)), "west": ((0, 1, 0), (0, 1, 1), (0, 0, 0)),
           "east": ((1, 1, 1), (1, 1, 0), (1, 0, 1)), "up": ((0, 1, 0), (1, 1, 0), (0, 1, 1)), "down": ((0, 0, 1), (1, 0, 1), (0, 0, 0))}

class El:
    def __init__(self, a, b, color, mat="fur", glow=0, rot=None, art=None, tone=0.0, skip=(), anim=None):
        self.a, self.b = [min(p, q) for p, q in zip(a, b)], [max(p, q) for p, q in zip(a, b)]
        self.color, self.mat, self.glow, self.rot = color, mat, glow, rot
        self.art, self.tone, self.skip, self.anim = art or {}, tone, set(skip), anim

    def point(self, face, fx, fy):
        """Where a spot on a face (0..1 from its top left corner) sits in the shape."""
        c = CORNERS[face]
        p = [(self.b if v else self.a)[i] for i, v in enumerate(c[0])]
        for k, f in ((1, fx), (2, fy)):
            q = [(self.b if v else self.a)[i] for i, v in enumerate(c[k])]
            p = [v + (w - o) * f for v, w, o in zip(p, q, [(self.b if v else self.a)[i] for i, v in enumerate(c[0])])]
        if self.rot:
            o, axis, ang = self.rot
            p = [v + w for v, w in zip(rot_xyz([v - w for v, w in zip(p, o)], [ang if ax == axis else 0 for ax in "xyz"]), o)]
        return p

    def size(self, face):
        x, y, z = (q - p for p, q in zip(self.a, self.b))
        return {"north": (x, y), "south": (x, y), "west": (z, y), "east": (z, y), "up": (x, z), "down": (x, z)}[face]


class Shape:
    """A list of boxes with a few drawing helpers."""

    def __init__(self):
        self.els = []

    def box(self, x0, y0, z0, x1, y1, z1, color, mat="fur", **k):
        self.els.append(El((x0, y0, z0), (x1, y1, z1), color, mat, **k))
        return self

    def round(self, x0, y0, z0, x1, y1, z1, color, mat="fur", r=0.5, art=None, **k):
        """Box with bevelled edges: three overlapping boxes. Art goes on the outermost plate of its side."""
        (x0, x1), (y0, y1), (z0, z1) = sorted((x0, x1)), sorted((y0, y1)), sorted((z0, z1))
        art = art or {}
        pick = lambda *f: {n: art[n] for n in f if n in art}
        self.box(x0 + r, y0 + r, z0, x1 - r, y1 - r, z1, color, mat, art=pick("north", "south"), **k)
        self.box(x0, y0 + r, z0 + r, x1, y1 - r, z1 - r, color, mat, art=pick("west", "east"), **k)
        self.box(x0 + r, y0, z0 + r, x1 - r, y1, z1 - r, color, mat, art=pick("up", "down"), **k)
        return self

    def both(self, fn):
        """Runs fn for the east (+1) and west (-1) side."""
        for s in (1, -1):
            fn(s)
        return self

    def turned(self, start, origin, axis, angle):
        """Turns every box added since index start around one axis (22.5 degree steps)."""
        for e in self.els[start:]:
            e.rot = (origin, axis, angle)
        return self

    def flower(self, x, y, z, side, size=1.0, color="blossom", turn=0.0, heart="gold"):
        """Cherry blossom facing north/south/east/west/up: petals around a raised heart."""
        start, s, d = len(self.els), size, 0.32 * size
        ax = {"north": 2, "south": 2, "east": 0, "west": 0, "up": 1}[side]
        sg = {"north": -1, "south": 1, "east": 1, "west": -1, "up": 1}[side]
        u, v = [i for i in range(3) if i != ax]

        def plate(cu, cv, w, h, d0, d1, col, mat="petal", tone=0.0):
            a, b, c = [0] * 3, [0] * 3, (x, y, z)
            a[u], b[u] = c[u] + cu - w / 2, c[u] + cu + w / 2
            a[v], b[v] = c[v] + cv - h / 2, c[v] + cv + h / 2
            a[ax], b[ax] = c[ax] + sg * d0, c[ax] + sg * d1
            self.els.append(El(a, b, col, mat, tone=tone))

        o = 0.98 * s
        plate(0, o, 1.3 * s, 1.25 * s, 0, d * 1.5, color, tone=0.6)
        plate(0, -o, 1.3 * s, 1.25 * s, 0, d * 1.5, color, tone=-0.3)
        plate(o, 0, 1.25 * s, 1.3 * s, 0, d * 1.25, color, tone=0.2)
        plate(-o, 0, 1.25 * s, 1.3 * s, 0, d * 1.25, color, tone=0.2)
        plate(0, 0, 1.5 * s, 1.5 * s, 0, d, "deep", tone=0.3)
        plate(0, 0, 0.72 * s, 0.72 * s, 0, d * 2.4, heart, "smooth", tone=0.8)
        if turn:
            self.turned(start, (x, y, z), "xyz"[ax], turn)
        return self


# ------------------------------------------------------------------ painting

def paint(img, ox, oy, w, h, el, face, seed):
    """Draws one face: tone ramp + light from above + material pattern, then the pixel art on top."""
    rnd = random.Random(seed)
    tones = ramp(C.get(el.color, el.color))
    mat = el.mat
    streak = [rnd.uniform(-1, 1) for _ in range(w)]
    for y in range(h):
        for x in range(w):
            fy, fx = (y + 0.5) / h, (x + 0.5) / w
            if face == "up":
                t = 0.95
            elif face == "down":
                t = -1.7
            else:
                t = (0.5 - fy) * 2.0 * min(1, h / 8)
                if h > 3 and y == 0:
                    t += 0.55
                if h > 3 and y == h - 1:
                    t -= 0.6
            n = rnd.uniform(-1, 1)
            if mat == "fur":
                t += n * 0.42 + streak[x] * 0.34
            elif mat == "smooth":
                t += n * 0.16
            elif mat == "petal":
                r = math.hypot(fx - 0.5, fy - 0.5)
                t += (r - 0.35) * 1.5 + n * 0.2
            elif mat == "cloth":
                t += (0.28 if (x + y) % 2 else -0.28) + n * 0.25
            elif mat == "metal":
                band = (x * 0.8 + y + seed % 7) % 11
                t += 1.15 if band < 1.6 else 0.35 if band < 2.8 else 0
                if x == 0 or x == w - 1:
                    t += 0.45
                t += n * 0.1
            elif mat == "scale":
                t += 0.6 if (y % 3 == 0 and (x + (y // 3) * 2) % 4 < 2) else -0.35 if y % 3 == 2 else 0
                t += n * 0.18
            elif mat == "stone":
                t += n * 0.5
            elif mat == "glow":
                r = max(abs(fx - 0.5), abs(fy - 0.5))
                t = 2.4 - r * 3.4 + n * 0.12
            elif mat == "gem":
                t = 2.2 if fx + fy < 0.72 else -0.9 if fx + fy > 1.35 else 0.4
            elif mat == "glass":
                edge = x in (0, w - 1) or y in (0, h - 1)
                shine = (x + y in (w // 2 - 1, w // 2) and x > 1 and y > 1) or (x + y == w // 2 + 3 and 2 < x < 6)
                if not (edge or shine):
                    continue
                t = 2 if shine else 0.6
            t += el.tone
            img.putpixel((ox + x, oy + y), tones[max(0, min(6, 3 + round(t)))] + (255,))
    art = el.art.get(face)
    if callable(art):
        for y in range(h):
            for x in range(w):
                c = art(x, y, w, h, img.getpixel((ox + x, oy + y)))
                if c:
                    img.putpixel((ox + x, oy + y), c + (255,))
    elif art:
        rows, key = art
        if len(rows) != h or any(len(r) != w for r in rows):
            raise SystemExit(f"art for {el.color}/{face} is {len(rows[0])}x{len(rows)}, the face is {w}x{h}")
        for y, row in enumerate(rows):
            for x, ch in enumerate(row):
                if ch == ".":
                    continue
                c = key[ch]
                t = 3
                if isinstance(c, tuple):
                    c, t = c
                img.putpixel((ox + x, oy + y), ramp(C.get(c, c))[t] + (255,))


# Shared face colours: outline, iris, highlight ...
FACE = {"#": ("ink", 3), "o": ("#5a3a2c", 3), "w": ("#ffffff", 3), "l": ("#b9d8ff", 3), "p": ("inner", 4), "c": ("cream", 4),
        "C": ("cream", 2), "k": ("ink", 2), "m": ("#8a4a4e", 3), "b": ("#f99bb0", 4)}


class Face(tuple):
    """Pixel art with eyes. Pets with one of these blink."""
    CLOSED = {26}                                               # frames of the loop

    def blink(self):
        """x, y -> where to copy the colour from, or None for the closed lid."""
        rows, eye, out = self[0], set("#owlWLkgGv"), {}
        for y, row in enumerate(rows):
            for x, ch in enumerate(row):
                if ch in eye:
                    step = -1 if x < len(row) / 2 else 1
                    n = x
                    while 0 <= n < len(row) and row[n] in eye:
                        n += step
                    out[x, y] = (max(0, min(len(row) - 1, n)), y)
        ys = [y for _, y in out]
        lid = (min(ys) + max(ys) + 1) // 2 + 1
        for (x, y) in out:
            if y == lid:
                out[x, y] = None
        return out


def mirror(rows):
    return [r + r[::-1] for r in rows]


def eyes(rows, extra=None):
    """The left half is mirrored. W is a highlight on the left eye only, L on the right eye only, so both sit on the same side."""
    out = []
    for r in rows:
        half = r[::-1].replace("W", "#").replace("L", "w")
        out.append(r.replace("W", "w").replace("L", "#") + half)
    return Face((out, {**FACE, **(extra or {})}))


# ------------------------------------------------------------------ moving light

# An animation is fn(t, (x, y, z), colour) -> colour. t runs from 0 to 1 and then starts over.

def mix(a, b, k):
    k = max(0.0, min(1.0, k))
    return tuple(round(p + (q - p) * k) for p, q in zip(a, b))


def lift(c, k):
    """Brighter for k > 0, darker for k < 0."""
    return mix(c, (255, 255, 255), k) if k > 0 else mix(c, (18, 14, 34), -k)


def wave(v):
    return 0.5 + 0.5 * math.cos(v * math.tau)


def bump(v, width):
    """1 at whole numbers, falling to 0 within width on both sides."""
    d = abs((v + 0.5) % 1 - 0.5)
    return max(0.0, 1 - d / width) ** 1.5


def pulse(phase=0.0, speed=1, low=-0.35, high=0.45):
    return lambda t, p, c: lift(c, low + (high - low) * wave(t * speed + phase))


def sweep(d, length, strength=0.75, width=0.09, share=0.45, start=0.0):
    """A glint that crosses the shape in direction d, then a pause."""
    return lambda t, p, c: lift(c, strength * bump_once(((t + start) % 1) / share * 1.3 - 0.15 - (sum(a * b for a, b in zip(p, d)) / length + 0.5), width))


def bump_once(v, width):
    return max(0.0, 1 - abs(v) / width) ** 1.3


def flicker(t):
    """Restless but loops."""
    a = t * math.tau
    return (math.sin(a * 5) * math.sin(a * 11 + 1) + 0.6 * math.sin(a * 17 + 2) * math.sin(a * 3)) / 1.6


# ------------------------------------------------------------------ hats

def hat_party():
    s = Shape()
    pink, cream, gold = ramp("#f0679f"), ramp("#fff2df"), ramp(C["gold"])

    def swirl(off):
        def f(x, y, w, h, old):
            k = (x + y * 1.4 + off) % 10
            tone = 4 if y < h * 0.5 else 3
            if k < 5:
                return pink[tone]
            if 6.8 < k < 8 and (y + off) % 5 < 1.2:
                return gold[4]
            return cream[tone]
        return f
    y, layers = 9.0, [(7.5, 1.5), (6.5, 1.5), (5.5, 1.5), (4.5, 1.5), (3.5, 1.5), (2.5, 1.5), (1.5, 1.0)]
    for i in range(12):                                         # frilly paper edge
        a = i % 3
        x = -3.4 + a * 3.4
        c = "cream" if i % 2 else "cyan"
        if i < 6:
            z = -4.5 if i < 3 else 3.5
            s.box(x - 1.5, 8.2, z, x + 1.5, 9.6, z + 1, c, "cloth")
        else:
            xx = -4.5 if i < 9 else 3.5
            s.box(xx, 8.2, x - 1.5, xx + 1, 9.6, x + 1.5, c, "cloth")
    for i, (w, h) in enumerate(layers):
        f = {n: swirl(i * 3 + j * 4) for j, n in enumerate(("north", "west", "south", "east"))}
        s.box(-w / 2, y, -w / 2, w / 2, y + h, w / 2, "pink", "smooth", art=f)
        y += h
    s.round(-1.75, y - 0.8, -1.75, 1.75, y + 2.7, 1.75, "gold", "fur", r=0.5, tone=0.6)
    s.turned(0, (0, 8, 0), "z", -22.5)
    for e in s.els:                                             # sits on the side of the head
        e.a[0] += 1.2; e.b[0] += 1.2
        e.rot = ((1.2, 8, 0), "z", -22.5)
    return s


def hat_miner():
    s = Shape()

    def worn(x, y, w, h, old):
        return ramp("#8f97a3")[4] if (x * 7 + y * 13) % 61 == 0 and h > 4 else None
    side = {n: worn for n in ("north", "south", "west", "east", "up")}
    s.round(-5.5, 6.0, -5.5, 5.5, 11.0, 5.5, "yellow", "smooth", r=1.0, art=side)
    s.box(-4, 10.8, -4, 4, 11.7, 4, "yellow", "smooth", tone=0.4)
    s.box(-6.2, 5.6, -7.6, 6.2, 6.5, 6.2, "yellow", "smooth", tone=-0.2)
    s.box(-5.2, 5.7, -8.6, 5.2, 6.4, -7.6, "yellow", "smooth", tone=0.3)
    for x in (-3.4, 0, 3.4):
        s.box(x - 0.6, 10.9, -4.6, x + 0.6, 12.3, 4.6, "yellow", "smooth", tone=0.8)
    s.box(-5.7, 6.5, -5.7, 5.7, 7.5, 5.7, "wood", "cloth")
    s.round(-2.5, 7.2, -7.2, 2.5, 11.4, -5.2, "dark", "metal")
    s.box(-1.75, 7.9, -7.8, 1.75, 10.7, -7.0, "gold", "metal")
    s.box(-1.25, 8.4, -8.1, 1.25, 10.2, -7.7, "lamp", "glow", glow=15, anim=lambda t, p, c: lift(c, 0.1 + 0.42 * flicker(t)))
    s.box(-0.5, 7.4, 5.6, 0.5, 11, 6.2, "dark", "smooth")
    s.box(-1.5, 7.0, 5.6, 1.5, 9.0, 6.8, "dark", "metal")
    s.box(-0.4, 7.6, 6.7, 0.4, 8.2, 7.0, "#ff5a4d", "glow", glow=10, anim=lambda t, p, c: lift(c, 0.35 if t * 2 % 1 < 0.5 else -0.75))
    return s


def hat_blossom():
    s = Shape()
    for z in (-5.3, 4.5):
        s.box(-4.9, 6.6, z, 4.9, 7.5, z + 0.8, "wood", "fur")
        s.box(-4.0, 7.2, z - 0.1, 3.0, 7.9, z + 0.7, "leaf", "fur")
    for x in (-5.3, 4.5):
        s.box(x, 6.6, -4.9, x + 0.8, 7.5, 4.9, "wood", "fur")
        s.box(x - 0.1, 7.2, -3.0, x + 0.7, 7.9, 4.0, "leaf", "fur")

    def leaf(x, y, z, axis, ang, w=1.0, l=2.4):
        n = len(s.els)
        s.box(x - w / 2, y, z - 0.2, x + w / 2, y + l, z + 0.2, "leaf", "fur", tone=0.4)
        s.turned(n, (x, y, z), axis, ang)
    leaf(-4.6, 7.4, -5.3, "z", 45); leaf(4.9, 6.6, -5.3, "z", -45, 1.1); leaf(-0.4, 7.7, -5.4, "z", 22.5, 0.9, 2.0)
    leaf(5.2, 7.5, 3.4, "x", 22.5); leaf(-5.2, 7.4, 2.4, "x", -22.5); leaf(2.2, 7.6, 5.2, "z", -45)
    s.flower(-2.7, 7.5, -5.35, "north", 1.35, "blossom", 22.5)
    s.flower(0.9, 7.1, -5.4, "north", 1.0, "petalwhite", 45)
    s.flower(3.6, 7.6, -5.35, "north", 1.2, "pink", -22.5)
    s.flower(5.35, 7.3, -2.6, "east", 1.05, "petalwhite", 22.5)
    s.flower(5.4, 7.7, 1.0, "east", 1.35, "blossom", 45)
    s.flower(5.35, 7.0, 4.0, "east", 0.9, "pink", 0)
    s.flower(-5.35, 7.6, -3.2, "west", 1.15, "pink", 45)
    s.flower(-5.4, 7.2, 0.2, "west", 1.0, "blossom", 22.5)
    s.flower(-5.35, 7.6, 3.4, "west", 1.3, "petalwhite", -22.5)
    s.flower(-2.4, 7.3, 5.35, "south", 1.2, "blossom", 45)
    s.flower(1.0, 7.6, 5.4, "south", 1.05, "pink", 22.5)
    s.flower(3.8, 7.1, 5.35, "south", 1.15, "petalwhite", -22.5)
    # A small branch grows up on one side
    n = len(s.els)
    s.box(-5.2, 7.2, -1.6, -4.4, 12.4, -0.8, "wood", "fur")
    s.turned(n, (-4.8, 7.2, -1.2), "x", -22.5)
    s.box(-5.3, 10.2, -4.4, -4.6, 10.9, -2.6, "wood", "fur")
    s.flower(-4.8, 12.3, -4.3, "north", 1.2, "blossom", 22.5)
    s.flower(-5.4, 10.6, -4.6, "west", 1.0, "petalwhite", 45)
    s.flower(-5.3, 9.6, -1.9, "west", 0.85, "pink", 22.5)
    s.round(-5.5, 13.6, -4.4, -4.3, 14.8, -3.2, "deep", "petal", r=0.25)
    leaf(-4.4, 11.6, -3.6, "z", -45, 0.9, 2.2)
    return s


def hat_headphones():
    s = Shape()

    def bar(i):
        """One column of the equaliser: lit up to a level that bounces with the beat (2 per second)."""
        a = (0.0, 0.31, 0.62)[i]

        def f(t, p, c):
            beat = (1 - (t * 8 + (0, 0.25, 0.5)[i]) % 1) ** 1.6
            level = 2.75 + 3.0 * (0.25 + 0.5 * beat + 0.25 * wave(t * 3 + a))
            return lift(c, 0.45 if p[1] > level - 0.55 else 0.15) if p[1] < level else mix(c, (30, 27, 44), 0.86)
        return f
    ring = lambda t, p, c: lift(c, -0.25 + 0.8 * bump(math.atan2(p[1] - 4.2, p[2]) / math.tau - t * 2, 0.22))
    s.round(-3.8, 9.2, -1.6, 3.8, 10.9, 1.6, "dark", "smooth", tone=0.3)
    s.box(-3.4, 8.6, -1.25, 3.4, 9.3, 1.25, "deep", "cloth")
    s.box(-2.8, 10.8, -0.5, 2.8, 11.1, 0.5, "cyan", "glow", glow=15, anim=lambda t, p, c: lift(c, -0.2 + 0.8 * bump(p[0] / 8 - t * 2, 0.2)))

    def side(k):
        n = len(s.els)
        s.box(k * 4.35 - 2.0, 8.9, -1.5, k * 4.35 + 2.0, 10.3, 1.5, "dark", "smooth")
        s.turned(n, (k * 4.35, 9.6, 0), "z", -45 * k)
        s.box(k * 4.9, 5.8, -1.3, k * 6.2, 8.8, 1.3, "steel", "metal")
        s.round(k * 4.4, 1.6, -2.6, k * 5.6, 6.8, 2.6, "deep", "cloth")
        s.round(k * 5.4, 1.1, -3.1, k * 7.4, 7.3, 3.1, "quartz", "smooth", r=0.6)
        s.box(k * 7.2, 1.9, -2.3, k * 7.75, 6.5, 2.3, "cyan", "glow", glow=15, anim=ring)
        s.box(k * 7.4, 2.45, -1.75, k * 8.0, 5.95, 1.75, "dark", "smooth")
        for i in range(3):
            z = -1.25 + i * 0.95
            s.box(k * 7.9, 2.75, z, k * 8.25, 5.75, z + 0.6, ("magenta", "purple", "cyan")[i], "glow", glow=15, tone=-0.4, anim=bar(i))
    s.both(side)
    n = len(s.els)                                              # microphone
    s.box(6.0, 1.2, -6.4, 6.6, 1.8, -2.4, "dark", "smooth")
    s.round(4.6, 0.9, -7.4, 6.6, 2.2, -6.2, "dark", "cloth", r=0.3)
    s.box(6.55, 1.3, -7.0, 6.75, 1.8, -6.6, "magenta", "glow", glow=15, anim=pulse(0, 2, -0.7, 0.5))
    return s


def hat_wizard():
    s = Shape()
    gold = ramp(C["gold"])

    def stars(seed):
        r = random.Random(seed)

        def f(x, y, w, h, old, spots=None):
            for sx, sy in f.p:
                d = abs(x - round(sx * w)) + abs(y - round(sy * h))
                if d == 0:
                    return gold[6]
                if d == 1:
                    return gold[3]
            return None
        f.p = [(r.uniform(.12, .85), r.uniform(.2, .75)) for _ in range(2)]
        return f
    sides = lambda k: {n: stars(k * 10 + i) for i, n in enumerate(("north", "south", "west", "east"))}
    v = "violet"
    s.box(-8, 8.3, -5.5, 8, 9.2, 5.5, v, "cloth", tone=-0.2)
    s.box(-5.5, 8.3, -8, 5.5, 9.2, 8, v, "cloth", tone=-0.2)
    s.box(-7, 8.35, -7, 7, 9.15, 7, v, "cloth", tone=-0.2)
    for a in (-1, 1):                                           # gold hem, dipping at front and back
        s.box(-5.5, 7.9, a * 8, 5.5, 8.9, a * 8.5, "gold", "smooth")
        s.box(a * 8, 8.2, -5.5, a * 8.5, 9.2, 5.5, "gold", "smooth")
    s.round(-4.9, 9.0, -4.9, 4.9, 12.2, 4.9, v, "cloth", art=sides(1))
    s.box(-5.2, 9.2, -5.2, 5.2, 10.7, 5.2, "deep", "cloth")
    s.box(-1.5, 8.9, -5.75, 1.5, 11.1, -5.1, "gold", "metal")
    s.box(-0.75, 9.5, -5.95, 0.75, 10.5, -5.6, "cyan", "gem", glow=8, anim=pulse(0.2, 1, -0.2, 0.6))
    s.round(-3.8, 12.0, -3.8, 4.0, 14.7, 3.8, v, "cloth", art=sides(2), tone=0.15)
    s.round(-2.6, 14.5, -2.8, 3.6, 17.0, 2.8, v, "cloth", art=sides(3), tone=0.3)
    s.round(-1.0, 16.6, -2.0, 4.0, 18.8, 2.0, v, "cloth", tone=0.4)
    s.round(1.4, 17.6, -1.5, 5.6, 19.4, 1.5, v, "cloth", tone=0.5)
    s.round(4.2, 16.4, -1.0, 6.6, 18.7, 1.0, v, "cloth", r=0.4, tone=0.3)
    s.box(5.35, 15.4, -0.2, 5.75, 16.5, 0.2, "gold", "smooth")
    for d in ((1.7, 0.55, 0.45), (0.55, 1.7, 0.45), (0.95, 0.95, 0.65)):
        s.box(5.55 - d[0], 14.3 - d[1], -d[2], 5.55 + d[0], 14.3 + d[1], d[2], "lamp", "glow", glow=15, anim=pulse(0, 2, -0.25, 0.55))
    gold_stars = lambda t, p, c: lift(c, -0.45 + 0.95 * wave(t * 2 + (p[0] * 0.37 + p[1] * 0.61 + p[2] * 0.23) // 1.7 * 0.37)) if c in (gold[6], gold[3]) else None
    for e in s.els:
        if any(callable(a) for a in e.art.values()):            # the embroidered stars twinkle
            e.anim = gold_stars
    return s


def ear(s, x, y, z, k, w, color, tip, inner="inner", depth=1.5, steps=4, high=1.25, lean=0):
    """Stepped pointed ear at x, k = side."""
    n = len(s.els)
    for i in range(steps):
        ww = w * (1 - i / steps * 0.78)
        shift = k * i * 0.18
        c = tip if i >= steps - 1 else color
        s.box(x + shift - ww / 2, y + i * high, z - depth / 2, x + shift + ww / 2, y + (i + 1) * high + 0.02, z + depth / 2, c, "fur", tone=0.15 * i)
        if i < steps - 1 and ww > 1.4:
            s.box(x + shift - ww / 2 + 0.55, y + i * high + (0.3 if i == 0 else 0), z - depth / 2 - 0.18, x + shift + ww / 2 - 0.55, y + (i + 1) * high, z - depth / 2, inner, "fur")
    if lean:
        s.turned(n, (x, y, z), "z", lean)


def hat_foxears():
    s = Shape()

    def side(k):
        x = k * 3.1
        s.round(x - 2.5, 7.9, -1.5, x + 2.5, 9.6, 1.5, "fox", "fur", tone=0.1)
        for i, (w, y0, y1) in enumerate(((4.4, 9.3, 10.8), (3.7, 10.7, 12.2), (2.9, 12.1, 13.5), (2.0, 13.4, 14.7), (1.1, 14.6, 15.6))):
            c, sh = "foxdark" if i > 2 else "fox", k * i * 0.28
            s.box(x + sh - w / 2, y0, -0.95 + i * 0.08, x + sh + w / 2, y1, 0.95 - i * 0.08, c, "fur", tone=0.12 * i)
            if i < 3:
                s.box(x + sh - w / 2 + 0.75, y0, -1.2 + i * 0.08, x + sh + w / 2 - 0.75, y1 - (0.3 if i == 2 else 0), -0.9, "inner", "fur", tone=0.2)
        s.box(x - k * 1.4 - 0.7, 8.8, -1.75, x - k * 1.4 + 0.7, 11.6, -1.1, "cream", "fur", tone=0.4)
        s.box(x - 0.6, 8.8, -1.85, x + 0.6, 10.7, -1.1, "cream", "fur", tone=0.2)
        s.box(x + k * 1.2 - 0.5, 8.8, -1.75, x + k * 1.2 + 0.5, 9.9, -1.1, "cream", "fur")
    s.both(side)
    s.box(-1.0, 8.4, -0.5, 1.0, 9.0, 0.5, "foxdark", "smooth")
    s.flower(-1.9, 9.5, -2.0, "north", 0.95, "blossom", 22.5)
    return s


def hat_crown():
    s = Shape()
    s.round(-4.9, 8.3, -4.9, 4.9, 11.2, 4.9, "green", "cloth", r=0.6)
    s.box(-0.8, 11, -4.9, 0.8, 11.8, 4.9, "gold", "metal").box(-4.9, 11, -0.8, 4.9, 11.8, 0.8, "gold", "metal")
    for z in (-5.9, 4.9):
        s.box(-5.9, 7.7, z, 5.9, 10.2, z + 1, "gold", "metal")
        s.box(-6.1, 7.4, z - 0.2, 6.1, 8.2, z + 1.2, "gold", "metal", tone=0.7)
    for x in (-5.9, 4.9):
        s.box(x, 7.7, -4.9, x + 1, 10.2, 4.9, "gold", "metal")
        s.box(x - 0.2, 7.4, -5.0, x + 1.2, 8.2, 5.0, "gold", "metal", tone=0.7)

    def spike(x, z, tall, gem=None):
        s.box(x - 1.1, 10.1, z - 0.5, x + 1.1, 10.1 + tall * 0.45, z + 0.5, "gold", "metal") if abs(z) > abs(x) else \
            s.box(x - 0.5, 10.1, z - 1.1, x + 0.5, 10.1 + tall * 0.45, z + 1.1, "gold", "metal")
        s.box(x - 0.55, 10.1, z - 0.55, x + 0.55, 10.1 + tall, z + 0.55, "gold", "metal", tone=0.3)
        s.round(x - 0.85, 9.9 + tall, z - 0.85, x + 0.85, 11.6 + tall, z + 0.85, gem or "quartz", "gem" if gem else "smooth", r=0.3, glow=9 if gem else 0)
    for z in (-5.4, 5.4):
        spike(0, z, 3.8, "cyan" if z < 0 else None)
        for x in (-5.4, 5.4):
            spike(x, z * 0.999, 2.4)
    for x in (-5.4, 5.4):
        spike(x, 0, 3.0)
    s.box(-1.2, 8.3, -6.4, 1.2, 10.1, -5.8, "#ff5f8f", "gem", glow=8)
    s.both(lambda k: s.box(k * 3.0 - 0.7, 8.6, -6.25, k * 3.0 + 0.7, 9.8, -5.8, "cyan", "gem", glow=8))
    s.both(lambda k: s.box(k * 5.8, 8.6, -0.8, k * 6.25, 9.9, 0.8, "purple", "gem", glow=8))
    s.both(lambda k: [s.box(k * 5.8, 8.8, z - 0.45, k * 6.15, 9.7, z + 0.45, "quartz", "smooth") for z in (-3.0, 3.0)])
    s.box(-0.9, 8.6, 5.8, 0.9, 9.9, 6.25, "green", "gem", glow=8)
    shine = sweep((0.62, 0.45, 0.62), 26, 0.85, 0.075)
    for i, e in enumerate(s.els):
        if e.color == "gold":
            e.anim = shine
        elif e.mat == "gem":
            e.anim = lambda t, p, c, k=i * 0.29: lift(c, 0.95 * bump(t - k, 0.07) + 0.18 * wave(t + k) - 0.1)
    return s


def hat_halo():
    s = Shape()

    def ring(y0, y1, inner, outer, color, tone, glow=15):
        def run(t, p, c):                                       # two lights chase each other around the ring
            a = math.atan2(p[2], p[0]) / math.tau
            return lift(c, 0.8 * bump((a - t) * 2, 0.34) - 0.12)
        L = math.tan(math.pi / 8) * outer * 2
        for ang in (0, 45):
            n = len(s.els)
            for k in (-1, 1):
                s.box(-L / 2, y0, k * inner, L / 2, y1, k * outer, color, "glow", glow=glow, tone=tone, anim=run)
                s.box(k * inner, y0, -L / 2, k * outer, y1, L / 2, color, "glow", glow=glow, tone=tone, anim=run)
            if ang:
                s.turned(n, (0, y0, 0), "y", 45)
    ring(12.0, 13.3, 4.7, 6.3, "#ffb526", -0.3)
    ring(12.3, 13.0, 4.5, 6.5, "#ffe05c", 0.2)

    def star(x, y, z, r):
        for d in ((r, r * .28, r * .28), (r * .28, r, r * .28), (r * .28, r * .28, r), (r * .5, r * .5, r * .28)):
            s.box(x - d[0], y - d[1], z - d[2], x + d[0], y + d[1], z + d[2], "#ffe05c", "glow", glow=15, anim=pulse(x * 0.13 + y * 0.07, 2, -0.3, 0.7))
    star(-5.6, 14.3, -3.8, 1.5); star(5.9, 11.0, -3.0, 1.0); star(4.4, 14.6, 4.0, 1.2); star(-4.8, 10.8, 4.4, 0.8)
    return s


def hat_visor():
    s = Shape()
    a, b, c = rgb("#43e4ff"), rgb("#a77bff"), rgb("#ff62c8")

    def neon(x, y, w, h, old):
        t = x / max(1, w - 1)
        p, q, u = (a, b, t * 2) if t < 0.5 else (b, c, t * 2 - 1)
        col = [p[i] + (q[i] - p[i]) * u for i in range(3)]
        k = (x + y) % 13
        lift = 0.75 if k in (3, 4) else 0.35 if k == 6 else 0.22 if y == 0 else -0.12 if y == h - 1 else 0
        return tuple(round(v + (255 - v) * lift) if lift > 0 else round(v * (1 + lift)) for v in col)
    def flow(t, p, col):                                        # colours drift sideways, a scan line runs across
        u = ((p[0] + 4.75) / 19 + t) % 1 * 3
        i = int(u)
        base = mix((a, b, c)[i], (a, b, c)[(i + 1) % 3], u - i)
        scan = bump_once((4.75 - p[0]) / 9.5 - (t * 2 % 1) * 1.5 + 0.2 + (p[1] - 3.6) * 0.06, 0.13)
        return lift(base, 0.85 * scan + (0.18 if p[1] > 4.5 else 0 if p[1] > 3 else -0.12))
    side_light = lambda t, p, col: lift(col, -0.35 + 0.95 * bump(p[2] / 9 - t * 2, 0.28))
    s.round(-5.5, 2.6, -6.2, 5.5, 6.4, -4.6, "dark", "smooth", r=0.5)
    s.box(-4.75, 3.25, -6.65, 4.75, 5.75, -6.1, "cyan", "glow", glow=15, art={"north": neon, "up": neon, "down": neon}, anim=flow)
    s.box(-5.25, 3.6, -6.4, -4.7, 5.4, -5.6, "magenta", "glow", glow=15).box(4.7, 3.6, -6.4, 5.25, 5.4, -5.6, "cyan", "glow", glow=15)
    s.box(-1.2, 2.2, -6.3, 1.2, 3.0, -5.0, "dark", "smooth", tone=0.4)
    s.box(-3.5, 6.1, -5.9, 3.5, 6.9, -4.8, "dark", "smooth", tone=0.5)

    def side(k):
        col = "cyan" if k > 0 else "magenta"
        s.box(k * 4.6, 3.3, -5.4, k * 5.4, 5.7, 3.2, "dark", "smooth")
        s.box(k * 5.3, 4.25, -4.6, k * 5.6, 4.75, 0.4, col, "glow", glow=15, anim=side_light)
        s.round(k * 4.6, 2.4, -0.2, k * 6.3, 6.4, 3.8, "dark", "metal", r=0.5)
        s.box(k * 6.2, 3.4, 0.8, k * 6.5, 5.4, 2.8, col, "glow", glow=15, anim=pulse(0, 2, -0.3, 0.5))
        n = len(s.els)
        s.box(k * 5.2, 6.0, 1.4, k * 5.8, 9.8, 2.2, "dark", "metal")
        s.box(k * 5.1, 9.6, 1.3, k * 5.9, 10.4, 2.3, col, "glow", glow=15, anim=pulse(0.5 if k > 0 else 0, 2, -0.6, 0.6))
        s.turned(n, (k * 5.5, 6, 1.8), "x", 22.5)
    s.both(side)
    s.box(-4.6, 3.6, 4.6, 4.6, 5.4, 5.2, "dark", "cloth").box(-5.2, 3.6, 3.0, -4.6, 5.4, 5.2, "dark", "cloth").box(4.6, 3.6, 3.0, 5.2, 5.4, 5.2, "dark", "cloth")
    for e in s.els:                                             # down to eye height
        e.a[1] -= 0.9; e.b[1] -= 0.9
        if e.rot:
            o, axis, ang = e.rot
            e.rot = ((o[0], o[1] - 0.9, o[2]), axis, ang)
    return s


def hat_beacon():
    s = Shape()
    rise = lambda t, p, c: lift(c, 0.85 * bump((p[1] - 12) / 6 - t * 3, 0.36) - 0.22)
    beat = lambda t, p, c: lift(c, -0.25 + 0.7 * wave(t * 3 + 0.1))
    s.box(-4.5, 8.4, -4.5, 4.5, 9.3, 4.5, "quartz", "stone")
    s.box(-3.8, 9.2, -3.8, 3.8, 10.2, 3.8, "obsidian", "stone")
    for x in (-1, 1):
        for z in (-1, 1):
            s.box(x * 3.4, 10.1, z * 3.4, x * 4.1, 16.4, z * 4.1, "ice", "smooth")
            s.box(x * 3.6, 8.2, z * 3.6, x * 4.8, 9.8, z * 4.8, "gold", "metal")
    for y in (10.1, 16.0):
        for z in (-1, 1):
            s.box(-3.4, y, z * 3.45, 3.4, y + 0.6, z * 4.05, "ice", "smooth", tone=0.5)
            s.box(z * 3.45, y, -3.4, z * 4.05, y + 0.6, 3.4, "ice", "smooth", tone=0.5)
    for z in (-1, 1):
        s.box(-3.4, 10.7, z * 3.75, 3.4, 16.0, z * 3.76, "ice", "glass", skip=("up", "down", "east", "west"))
        s.box(z * 3.75, 10.7, -3.4, z * 3.76, 16.0, 3.4, "ice", "glass", skip=("up", "down", "north", "south"))
    s.round(-2.0, 10.8, -2.0, 2.0, 14.8, 2.0, "#4fe0ff", "glow", r=0.5, glow=15, tone=-0.5, anim=beat)
    n = len(s.els)
    s.box(-1.7, 11.1, -1.7, 1.7, 14.5, 1.7, "#b5f7ff", "glow", glow=15, anim=beat)
    s.turned(n, (0, 12.8, 0), "y", 45)
    for y0, y1, r, c in ((14.6, 19.0, 1.0, "#a5f4ff"), (19.0, 22.5, 0.75, "#7debff"), (22.5, 25.0, 0.5, "#4fdcfa")):
        s.box(-r, y0, -r, r, y1, r, c, "glow", glow=15, tone=-0.6, anim=rise)
    for i, (x, y, z, r) in enumerate(((1.9, 18, -1.6, .4), (-1.9, 20.4, .8, .45), (1.3, 23, 1.4, .35), (-1.2, 25.6, -.6, .4), (.5, 26.8, .5, .3))):
        s.box(x - r, y - r, z - r, x + r, y + r, z + r, "cyan", "glow", glow=15, anim=pulse(-y / 6, 3, -0.55, 0.7))
    return s


HATS = dict(party=hat_party, miner=hat_miner, blossom=hat_blossom, headphones=hat_headphones, wizard=hat_wizard,
            foxears=hat_foxears, crown=hat_crown, halo=hat_halo, visor=hat_visor, beacon=hat_beacon)


# ------------------------------------------------------------------ pets

class Pet:
    def __init__(self, hover=0.0, scale=1.0, swing=0.6):
        self.hover, self.scale, self.swing, self.parts = hover, scale, swing, []

    def part(self, pid, role, pivot):
        s = Shape()
        self.parts.append((pid, role, pivot, s))
        return s

    def legs(self, x, zf, zb, top, draw):
        """Four legs, diagonal pairs swing together."""
        for pid, role, sx, z in (("leg_fl", "leg_a", x, zf), ("leg_br", "leg_a", -x, zb), ("leg_fr", "leg_b", -x, zf), ("leg_bl", "leg_b", x, zb)):
            draw(self.part(pid, role, (sx, top, z)), sx, z)


def socks(low, high):
    lo, hi = ramp(C[low]), ramp(C[high])

    def f(x, y, w, h, old):
        edge = h * 0.45 + (x * 5 % 3 - 1) * 0.6
        return lo[3 if (x + y) % 3 else 4] if y > edge else None
    return {n: f for n in ("north", "south", "west", "east", "down")}


def pet_fox():
    p = Pet(scale=0.8)
    b = p.part("body", "body", (0, 5, 0))
    under = ramp(C["cream"])

    def belly(x, y, w, h, old):
        return under[3 if (x + y) % 4 else 2] if y >= h - 2 else None
    b.round(-3, 2.5, -3.5, 3, 7.5, 4, "fox", art={"west": belly, "east": belly, "down": lambda *a: under[2]})
    b.round(-2.2, 3.0, -4.6, 2.2, 7.4, -3.0, "cream", tone=0.3)
    b.round(-2.3, 5.5, -3.8, 2.3, 9.0, -1.2, "fox", tone=-0.4)
    b.box(-1.4, 2.4, -4.9, 1.4, 5.0, -4.2, "cream", tone=0.1).box(-0.7, 1.9, -4.7, 0.7, 2.6, -4.1, "cream")
    h = p.part("head", "head", (0, 7, -2))
    face = eyes([
        "........", "........", "...##...", "..####..", "..#LW#..", "..#o##..", "..#oo#..", "c..##..c", "ccc....c", "cbbc..cc", "cbbcc.cc", "Cccccccc"])
    h.round(-4.5, 6.5, -8, 4.5, 13.5, -1.5, "fox", art={"north": face})
    h.both(lambda k: h.box(k * 4.2, 7.0, -6.8, k * 5.3, 9.6, -3.6, "cream", tone=0.2).box(k * 5.1, 7.8, -6.0, k * 5.9, 9.0, -4.2, "cream"))
    h.round(-1.75, 7.0, -9.75, 1.75, 9.25, -7.5, "cream", r=0.25)
    h.box(-0.75, 8.5, -10.15, 0.75, 9.4, -9.3, "ink", "smooth", tone=0.8)
    h.box(-0.5, 7.2, -9.85, 0.5, 7.7, -9.6, "#8a4a4e", "smooth")
    h.both(lambda k: ear(h, k * 3.0, 13.0, -4.4, k, 3.6, "fox", "foxdark", depth=1.7, steps=4, high=1.15))
    h.box(-1.2, 13.4, -7.0, 0.4, 14.3, -5.6, "fox", tone=0.5).box(0, 13.4, -6.4, 1.3, 14.0, -5.0, "fox", tone=0.3)
    h.flower(-3.7, 13.1, -5.75, "north", 0.95, "blossom", 22.5)
    p.legs(1.8, -2.2, 2.6, 3.4, lambda s, x, z: s.box(x - 1.1, 0, z - 1.1, x + 1.1, 3.6, z + 1.1, "fox", art=socks("foxdark", "fox")).box(x - 1.1, 0, z - 1.5, x + 1.1, 1.0, z - 1.1, "foxdark"))
    t = p.part("tail", "tail", (0, 6, 3.6))
    t.round(-1.2, 5, 3.2, 1.2, 7.4, 5.6, "fox").round(-2.1, 5.2, 4.8, 2.1, 9.6, 8.8, "fox", r=0.6, tone=0.1)
    t.round(-2.4, 7.4, 6.6, 2.4, 12.0, 10.6, "fox", r=0.7, tone=0.3).round(-1.9, 10.8, 7.2, 1.9, 14.0, 10.6, "cream", r=0.6, tone=0.3).box(-0.9, 13.8, 7.8, 0.9, 15.0, 9.6, "cream", tone=0.7)
    return p


def pet_corgi():
    p = Pet(scale=0.8)
    cream = ramp(C["cream"])
    b = p.part("body", "body", (0, 5, 0))

    def side(x, y, w, h, old):
        return cream[4 if (x + y) % 5 else 3] if y > h * 0.62 + math.sin(x * 0.9) * 0.9 else None

    def rump(x, y, w, h, old):                                  # heart-shaped cream patch
        u, v = (x + 0.5) / w * 2 - 1, 1 - (y + 0.5) / h * 2
        return cream[5 if v > 0.2 else 4] if (u * u + (v * 0.9 - abs(u) * 0.55) ** 2) < 0.62 else None
    b.round(-3.5, 2, -4, 3.5, 7.5, 5.5, "corgi", art={"west": side, "east": side, "south": rump, "down": lambda *a: cream[2]})
    b.round(-2.7, 2.2, -5.2, 2.7, 7.6, -3.5, "cream", tone=0.3)
    b.box(-1.8, 1.7, -5.5, 1.8, 5.0, -4.9, "cream", tone=0.2)
    b.round(-2.8, 6.0, -5.0, 2.8, 10.0, -1.8, "corgi", tone=-0.2)
    b.box(-3.9, 6.8, -4.6, 3.9, 8.0, -2.4, "green", "cloth", tone=0.5)
    b.box(-0.9, 5.4, -5.95, 0.9, 7.2, -5.35, "gold", "metal")
    h = p.part("head", "head", (0, 7.5, -3))
    face = eyes([
        "......cc", "......cc", "...##..c", "..####.c", "..#LW#cc", "..#o##cc", "..#oo#cc", "c..##ccc", "ccbbcccc", "ccbbcccc", "cccccccc", "Cccccccc"])
    h.round(-4.5, 7, -9, 4.5, 14, -2.5, "corgi", art={"north": face})
    h.box(-0.9, 13.6, -8.2, 0.9, 14.2, -5.0, "cream", tone=0.5)
    h.both(lambda k: h.round(k * 4.1, 7.2, -8.0, k * 5.4, 10.6, -4.0, "cream", tone=0.2, r=0.4))
    h.round(-2.25, 7.0, -11.25, 2.25, 9.75, -8.5, "cream", r=0.25, tone=0.3)
    h.box(-0.9, 9.0, -11.7, 0.9, 10.1, -10.7, "ink", "smooth", tone=0.8)
    h.box(-1.5, 6.9, -11.35, 1.5, 7.5, -10.6, "#8a4a4e", "smooth")
    h.box(-0.8, 5.5, -11.6, 0.8, 7.3, -11.0, "tongue", "smooth", tone=0.3)

    def e(k):
        h.round(k * 3.1 - 1.6, 13.2, -6.2, k * 3.1 + 1.6, 17.0, -4.6, "corgi", r=0.4, tone=0.1)
        h.box(k * 3.1 - 0.95, 13.6, -6.45, k * 3.1 + 0.95, 16.4, -6.1, "inner", tone=0.1)
        h.box(k * 3.1 - 0.9, 16.8, -6.0, k * 3.1 + 0.9, 17.7, -4.8, "corgi", tone=0.5)
    h.both(e)
    p.legs(2.1, -2.6, 3.8, 2.6, lambda s, x, z: s.box(x - 1.2, 0, z - 1.2, x + 1.2, 2.9, z + 1.2, "cream").box(x - 1.2, 0, z - 1.6, x + 1.2, 0.9, z - 1.2, "cream", tone=0.3))
    t = p.part("tail", "tail", (0, 7, 5.2))
    t.round(-1.2, 6.2, 4.8, 1.2, 8.6, 7.2, "corgi", r=0.4, tone=0.3).box(-0.7, 7.4, 6.6, 0.7, 9.4, 7.8, "cream", tone=0.4)
    return p


def pet_penguin():
    p = Pet(scale=0.8, swing=0.3)
    cream, navy = ramp(C["white"]), ramp(C["navy"])
    b = p.part("body", "body", (0, 5, 0))

    def bib(x, y, w, h, old):
        u, v = abs((x + 0.5) / w * 2 - 1), (y + 0.5) / h
        return cream[4 if v < 0.5 else 3 if v < 0.85 else 2] if u < 0.72 - max(0, v - 0.8) * 1.2 else None
    b.round(-4, 1, -3.5, 4, 9, 3.5, "navy", art={"north": bib}, r=0.5)
    b.box(-3.4, 1.4, -3.9, 3.4, 6.6, -3.4, "white", tone=0.1).box(-2.6, 1.0, -3.8, 2.6, 1.6, -3.0, "white", tone=-0.5)
    b.box(-1.4, 1.2, 3.3, 1.4, 2.6, 5.2, "navy", tone=-0.2)
    st = ramp("#fff0f4")

    def knit(x, y, w, h, old):
        return st[4] if (x // 2) % 4 == 3 else None
    b.round(-4.7, 7.8, -4.3, 4.7, 9.7, 4.3, "scarf", "cloth", r=0.4, art={n: knit for n in ("north", "south", "east", "west")})
    b.box(1.2, 3.6, -5.0, 3.6, 8.6, -4.0, "scarf", "cloth", art={"north": lambda x, y, w, h, o: st[4] if h - 4 <= y < h - 2 else None})
    b.box(1.2, 3.0, -4.9, 1.8, 3.6, -4.1, "scarf", "cloth", tone=0.8).box(2.1, 3.0, -4.9, 2.7, 3.6, -4.1, "scarf", "cloth", tone=0.8).box(3.0, 3.0, -4.9, 3.6, 3.6, -4.1, "scarf", "cloth", tone=0.8)
    h = p.part("head", "head", (0, 9.5, 0))
    W = {"C": ("white", 4), "c": ("white", 5), "b": ("#ff9fb8", 4)}
    face = eyes([
        "........", ".CCCCC..", "Ccc##ccC", "Cc####cc", "Cc#LW#cc", "Cc#WW#cc", "Cc####cc", "Ccc##ccc", "cbbccccc", ".bbccccc", ".Ccccccc", "..CCCCCC"], W)
    h.round(-4.5, 9.2, -4, 4.5, 16.2, 3.5, "navy", art={"north": face})
    h.box(-1.1, 10.9, -5.5, 1.1, 11.8, -3.9, "orange", "smooth", tone=0.4).box(-0.8, 10.35, -5.0, 0.8, 10.95, -3.9, "orange", "smooth", tone=-0.8)
    n = len(h.els)
    h.box(-0.5, 15.8, -0.8, 0.5, 18.0, 0.2, "navy", tone=0.6).turned(n, (0, 15.8, 0), "x", 22.5)
    h.box(0.1, 15.8, -0.4, 0.9, 17.2, 0.6, "navy", tone=0.3)
    for pid, role, k in (("foot_l", "leg_a", 1), ("foot_r", "leg_b", -1)):
        f = p.part(pid, role, (k * 2, 1.4, 0))
        f.box(k * 2 - 1.5, 0, -3.8, k * 2 + 1.5, 1.2, 1.0, "orange", "smooth", tone=0.1)
        for i in (-1, 0, 1):
            f.box(k * 2 + i * 1.0 - 0.4, 0, -4.5, k * 2 + i * 1.0 + 0.4, 0.8, -3.7, "orange", "smooth", tone=0.6)
    for pid, k in (("wing_l", 1), ("wing_r", -1)):
        w = p.part(pid, pid, (k * 4, 7.6, 0))
        w.box(k * 3.9, 3.0, -1.9, k * 5.0, 7.9, 2.0, "navy", tone=0.15).box(k * 4.1, 1.9, -1.3, k * 5.1, 3.2, 1.4, "navy")
    return p


def pet_dragon():
    p = Pet(hover=0.75, scale=0.8)
    cream = ramp(C["belly"])
    b = p.part("body", "body", (0, 5.5, 0))
    b.round(-3, 3, -3, 3, 8.5, 3.5, "teal", "scale")
    for i in range(4):
        b.box(-2.1, 3.0 + i * 1.3, -3.45 + (0.15 if i in (0, 3) else 0), 2.1, 4.15 + i * 1.3, -2.9, "belly", "smooth", tone=0.3 - (3 - i) * 0.15)
    b.both(lambda k: b.round(k * 2.1 - 1.2, 1.2, -2.8, k * 2.1 + 1.2, 4.0, -0.2, "teal", "scale", r=0.3).box(k * 2.1 - 1.2, 0.9, -3.2, k * 2.1 + 1.2, 1.9, -0.8, "belly", "smooth"))
    b.both(lambda k: b.box(k * 2.4, 5.2, -4.4, k * 3.6, 6.6, -2.4, "teal", "scale", tone=0.3).box(k * 2.5, 5.3, -4.8, k * 3.5, 6.3, -4.3, "belly", "smooth"))
    for y, z, r in ((8.3, -0.4, 1.0), (7.8, 2.4, 0.9)):
        b.box(-0.4, y, z - r, 0.4, y + 1.0, z + r, "deep", "smooth").box(-0.4, y + 0.9, z - r * .4, 0.4, y + 1.8, z + r * .7, "deep", "smooth", tone=0.7)
    h = p.part("head", "head", (0, 8.5, -1))
    D = {"k": ("ink", 1), "g": ("#ffb52e", 3), "G": ("#ffe08a", 3), "t": ("teal", 4), "b": ("#ff9fb8", 3)}
    face = eyes([
        "........", "........", "..###...", ".#LWg#..", ".#Wkg#..", ".#gkg#..", ".#GkG#..", "..###...", ".bb.....", ".bb.....", "........", "........"], D)
    h.round(-4.5, 8.5, -7.5, 4.5, 15.5, -0.5, "teal", "scale", art={"north": face})
    h.round(-2.5, 8.5, -9.5, 2.5, 11.25, -6.8, "teal", "scale", r=0.25, tone=0.5)
    h.box(-2.2, 8.2, -9.2, 2.2, 8.9, -6.4, "belly", "smooth")
    h.both(lambda k: h.box(k * 1.0, 10.3, -9.75, k * 1.7, 10.8, -9.4, "ink", "smooth", tone=0.5))
    h.both(lambda k: h.box(k * 1.55, 7.9, -9.35, k * 2.05, 8.6, -8.85, "white", "smooth"))

    def horn(k):
        h.box(k * 2.7 - 0.8, 15.0, -3.4, k * 2.7 + 0.8, 16.8, -1.8, "gold", "smooth")
        h.box(k * 3.1 - 0.6, 16.6, -2.7, k * 3.1 + 0.6, 18.2, -1.3, "gold", "smooth", tone=0.4)
        h.box(k * 3.3 - 0.4, 17.9, -1.9, k * 3.3 + 0.4, 19.2, -0.9, "belly", "smooth", tone=0.6)
        for i in range(3):                                      # frill behind the cheek
            h.box(k * 4.3, 9.3 + i * 1.5, -3.2, k * (6.3 - i * 0.5), 10.4 + i * 1.5, -2.6, "deep", "smooth", tone=0.2 + i * 0.3)
    h.both(horn)
    h.box(-0.45, 15.2, -5.6, 0.45, 16.6, -3.6, "deep", "smooth").box(-0.45, 16.4, -4.8, 0.45, 17.3, -3.6, "deep", "smooth", tone=0.7)
    for pid, k in (("wing_l", 1), ("wing_r", -1)):
        w = p.part(pid, pid, (k * 2.5, 7.8, 1.2))
        w.box(k * 2.3, 7.4, 0.8, k * 4.4, 8.6, 1.7, "teal", "scale")
        w.box(k * 4.0, 8.0, 0.8, k * 5.0, 12.4, 1.7, "teal", "scale", tone=0.2)
        w.box(k * 4.6, 11.8, 0.85, k * 11.6, 12.8, 1.65, "teal", "scale", tone=0.4)
        w.box(k * 11.2, 11.0, 0.9, k * 12.2, 13.6, 1.6, "gold", "smooth")
        for i, (x0, x1, low) in enumerate(((4.9, 7.0, 6.6), (6.9, 9.2, 7.4), (9.1, 11.4, 8.8))):
            w.box(k * x0, low, 1.1, k * x1, 12.0, 1.4, "aqua", "smooth", tone=0.25 * i - 0.1)
            w.box(k * (x1 - 0.55), low - 0.9, 0.95, k * (x1 + 0.05), 12.0, 1.55, "teal", "scale", tone=0.3)
    t = p.part("tail", "tail", (0, 4.6, 3))
    t.round(-1.7, 3.1, 2.6, 1.7, 6.2, 5.6, "teal", "scale").round(-1.3, 3.4, 5.2, 1.3, 5.8, 8.2, "teal", "scale", tone=0.2).round(-0.9, 4.2, 7.8, 0.9, 6.6, 10.2, "teal", "scale", r=0.3, tone=0.4)
    t.box(-0.35, 6.0, 4.0, 0.35, 7.1, 5.2, "deep", "smooth").box(-0.35, 5.6, 6.2, 0.35, 6.7, 7.4, "deep", "smooth", tone=0.4)
    t.box(-0.4, 5.4, 9.6, 0.4, 8.4, 11.6, "deep", "smooth", tone=0.2).box(-1.8, 7.0, 10.0, 1.8, 8.6, 11.2, "deep", "smooth", tone=0.4).box(-0.9, 8.4, 10.2, 0.9, 9.8, 11.0, "deep", "smooth", tone=0.9)
    return p


def pet_robot():
    p = Pet(hover=0.7, scale=0.8)
    b = p.part("body", "body", (0, 6, 0))
    seam = ramp("#b9b4bd")

    def panel(x, y, w, h, old):
        return seam[2] if y == h // 2 or (x in (2, w - 3) and y > h // 2) else None
    b.round(-3.5, 4, -2.5, 3.5, 9, 3, "quartz", "smooth", r=0.5, art={n: panel for n in ("west", "east", "south")})
    b.box(-3.7, 6.0, -2.2, 3.7, 6.7, 2.7, "gold", "metal")
    b.round(-1.75, 5.0, -3.25, 1.75, 8.25, -2.25, "dark", "metal", r=0.25)
    b.box(-1.0, 5.75, -3.5, 1.0, 7.5, -3.1, "cyan", "glow", glow=15, anim=pulse(0, 1, -0.3, 0.45))
    b.round(-1.9, 8.8, -1.6, 1.9, 9.8, 1.8, "dark", "metal", r=0.3)
    b.round(-2.3, 2.9, -1.9, 2.3, 4.2, 2.3, "dark", "metal", r=0.3).box(-1.7, 2.2, -1.4, 1.7, 3.0, 1.8, "gold", "metal")
    for y, r, c in ((1.2, 1.3, "#dffcff"), (0.3, 0.95, "cyan"), (-0.7, 0.55, "#3fc4ee")):
        b.box(-r, y, -r + 0.2, r, y + 1.0, r + 0.2, c, "glow", glow=15, anim=lambda t, p, c: lift(c, 0.15 + 0.5 * flicker(t + p[1] * 0.025) + 0.3 * bump(p[1] / 3 + t * 8, 0.4)))
    b.round(-2.2, 4.8, 2.8, 2.2, 8.4, 4.4, "green", "metal", r=0.4).box(-1.2, 5.6, 4.3, -0.4, 7.6, 4.6, "cyan", "glow", glow=12).box(0.4, 5.6, 4.3, 1.2, 7.6, 4.6, "magenta", "glow", glow=12)
    wink = lambda t, p, c: (c if abs(p[1] - 13.2) < 0.36 else (52, 47, 74)) if int(t * FRAMES) in Face.CLOSED else None
    h = p.part("head", "head", (0, 9.8, 0))
    h.round(-5, 9.6, -4, 5, 16.6, 3.5, "quartz", "smooth", r=1.0)
    h.box(-4.0, 16.4, -3.0, 4.0, 17.1, 2.5, "quartz", "smooth", tone=0.6)
    h.round(-4.25, 10.5, -4.6, 4.25, 15.75, -3.6, "ink", "smooth", r=0.25, art={"north": lambda x, y, w, hh, o: ramp("#4a4668")[4] if x + y in (4, 5, 8) else None})
    h.both(lambda k: h.box(k * 2.2 - 0.95, 12.3, -4.95, k * 2.2 + 0.95, 14.6, -4.55, "cyan", "glow", glow=15, tone=0.2, anim=wink).box(k * 2.2 - 0.5 + 0.55, 13.6, -5.05, k * 2.2 + 0.7, 14.3, -4.9, "white", "glow", glow=15, tone=1, anim=wink))
    h.box(-0.9, 11.4, -4.9, 0.9, 11.85, -4.55, "cyan", "glow", glow=15).box(-1.3, 11.75, -4.9, -0.8, 12.2, -4.55, "cyan", "glow", glow=15).box(0.8, 11.75, -4.9, 1.3, 12.2, -4.55, "cyan", "glow", glow=15)
    h.both(lambda k: h.box(k * 3.3 - 0.55, 11.5, -4.8, k * 3.3 + 0.55, 11.95, -4.55, "magenta", "glow", glow=12))
    h.both(lambda k: h.round(k * 4.8, 11.2, -1.9, k * 6.0, 15.0, 1.9, "gold", "metal", r=0.4).box(k * 5.9, 12.1, -1.0, k * 6.4, 14.1, 1.0, "magenta", "glow", glow=15, anim=pulse(0.5, 1, -0.3, 0.45)))
    h.box(-0.6, 17.0, -0.8, 0.6, 18.4, 0.4, "dark", "metal")
    sp = p.part("propeller", "spin", (0, 18.6, -0.2))
    sp.round(-1.0, 18.2, -1.2, 1.0, 19.5, 0.8, "gold", "metal", r=0.3)
    for k, c in ((1, "deep"), (-1, "cyan")):
        sp.box(k * 0.7, 18.6, -1.1, k * 5.2, 19.0, 0.7, c, "smooth", tone=0.3).box(k * 4.2, 18.55, -1.5, k * 6.0, 19.05, 1.1, c, "smooth", tone=0.7)
    for pid, k in (("arm_l", 1), ("arm_r", -1)):
        a = p.part(pid, pid, (k * 4.4, 8.0, 0.2))
        a.round(k * 3.8, 7.1, -0.8, k * 5.4, 8.8, 1.2, "gold", "metal", r=0.3)
        a.box(k * 4.3, 5.8, -0.3, k * 5.1, 7.3, 0.7, "dark", "metal").round(k * 3.9, 3.6, -1.1, k * 5.7, 6.2, 1.5, "quartz", "smooth", r=0.4)
        a.box(k * 3.8, 4.6, -1.0, k * 5.8, 5.1, 1.4, "green", "metal")
    return p


def pet_wisp():
    p = Pet(hover=0.75, scale=0.8)
    lo, hi = rgb("#ff9cc6"), rgb("#fff6fa")

    def fade(top, bot):
        """Soft pink-to-white blend over the whole body, dithered into steps."""
        def f(x, y, w, h, old):
            yy = top - (top - bot) * (y + 0.5) / h
            t = max(0, min(1, (yy - 2.0) / 8.5))
            t = min(5, int(t * 5 + ((x * 3 + y * 5) % 4) / 4)) / 5
            return tuple(round(a + (c - a) * t) for a, c in zip(lo, hi))
        return f

    def soft(s, x0, y0, z0, x1, y1, z1, r, face=None):
        sides = ("north", "south", "west", "east")

        def arts(a, c, up=True):
            f = fade(c, a)
            return {**{n: f for n in sides}, "up": lambda x, y, w, h, o: fade(c + .1, c)(x, y, w, h, o), "down": lambda x, y, w, h, o: fade(a, a - .1)(x, y, w, h, o)}
        n, mid = arts(y0 + r, y1 - r), arts(y0, y1)
        wide = n
        if face:
            rows, key = face
            base = n["north"]
            n = dict(n)

            def f(x, y, w, h, o):
                ch = rows[y][x]
                if ch == ".":
                    return base(x, y, w, h, o)
                c, t = key[ch]
                return ramp(C.get(c, c))[t]
            f.face = face
            n["north"] = f
        s.box(x0 + r, y0 + r, z0, x1 - r, y1 - r, z1, "blossom", "smooth", glow=5, art=n)
        s.box(x0, y0 + r, z0 + r, x1, y1 - r, z1 - r, "blossom", "smooth", glow=5, art=wide)
        s.box(x0 + r, y0, z0 + r, x1 - r, y1, z1 - r, "blossom", "smooth", glow=5, art=mid)
    b = p.part("body", "body", (0, 7, 0))
    W = {"#": ("#4a2347", 3), "v": ("#8a4a86", 4), "w": ("#ffffff", 3), "m": ("#b8487e", 3), "s": ("#ffffff", 3)}
    face = eyes([
        "........", "........", "..###...", ".#####..", ".#LWW#..", ".##WW#..", ".#####..", ".#vv##..", "..###...", "........",
        ".....m..", "......mm", "........", "........"], W)
    soft(b, -5, 3, -4.5, 5, 12, 4.5, 1.0, face)
    b.box(-3.0, 11.8, -2.6, 3.0, 13.0, 2.6, "petalwhite", "smooth", glow=5, tone=0.5)
    b.both(lambda k: b.box(k * 3.2 - 0.95, 5.3, -4.75, k * 3.2 + 0.95, 6.3, -4.45, "#ff7fb0", "glow", glow=13))
    n = len(b.els)
    b.box(-0.4, 12.8, -0.4, 0.4, 15.4, 0.4, "leaf", "smooth").turned(n, (0, 12.8, 0), "z", 22.5)
    n = len(b.els)
    b.box(-0.2, 14.0, -0.9, 3.4, 14.5, 0.9, "leaf", "smooth", tone=0.5).box(3.2, 14.05, -0.5, 4.2, 14.45, 0.5, "leaf", "smooth", tone=0.9).turned(n, (-0.6, 14.2, 0), "z", 22.5)
    b.flower(-1.2, 16.0, -0.5, "north", 1.5, "pink", 22.5).flower(-1.2, 16.0, -0.3, "south", 1.5, "pink", -22.5)
    t = p.part("tail", "tail", (0, 3.4, 0))
    soft(t, -3.75, 1.5, -3.25, 3.75, 3.75, 3.25, 0.5)
    soft(t, -1.9, -0.25, -2.0, 2.6, 1.75, 2.0, 0.5)
    soft(t, 0.4, -1.75, -1.1, 3.0, 0.0, 1.1, 0.25)
    t.box(2.2, -2.0, -0.6, 3.6, -1.0, 0.6, "pink", "smooth", glow=5, tone=0.4)
    for pid, k in (("arm_l", 1), ("arm_r", -1)):
        a = p.part(pid, pid, (k * 4.8, 6.6, -1))
        a.round(k * 4.6, 5.0, -2.2, k * 6.9, 7.2, 0.2, "blossom", "smooth", r=0.4, glow=5, tone=0.5)
    sp = p.part("petals", "spin", (0, 7, 0))
    for i in range(5):
        an = i / 5 * 2 * math.pi
        x, z, y = math.cos(an) * 8.6, math.sin(an) * 8.6, 7 + math.sin(i * 2.4) * 2.6
        n = len(sp.els)
        sp.box(x - 0.95, y - 0.2, z - 0.7, x + 0.95, y + 0.2, z + 0.7, "pink" if i % 2 else "blossom", "petal", glow=6, tone=0.5)
        sp.box(x - 0.5, y - 0.22, z - 1.0, x + 0.5, y + 0.22, z + 1.0, "deep" if i % 2 else "pink", "petal", glow=6, tone=0.5)
        sp.turned(n, (x, y, z), "xz"[i % 2], (22.5, -22.5, 45)[i % 3])
    return p


PETS = dict(fox=pet_fox, penguin=pet_penguin, corgi=pet_corgi, dragon=pet_dragon, robot=pet_robot, wisp=pet_wisp)


# ------------------------------------------------------------------ output

def inside(e, face, others):
    """True if a face is completely buried in another box with the same rotation."""
    ax = {"north": 2, "south": 2, "west": 0, "east": 0, "up": 1, "down": 1}[face]
    high = face in ("south", "east", "up")
    a, b = list(e.a), list(e.b)
    a[ax] = b[ax] = (e.b[ax] + 0.01) if high else (e.a[ax] - 0.01)
    return any(o is not e and o.rot == e.rot and o.mat != "glass" and all(o.a[i] <= a[i] + 1e-6 and o.b[i] >= b[i] - 1e-6 for i in range(3)) for o in others)


def face_of(e, face):
    """The pixel art with eyes on this side, also if it is painted over a blend."""
    art = e.art.get(face)
    return art if isinstance(art, Face) else getattr(art, "face", None)


class Builder:
    def __init__(self):
        self.img = Image.new("RGBA", (ATLAS, ATLAS), (0, 0, 0, 0))
        self.frames = [Image.new("RGBA", (MOVING, MOVING), (0, 0, 0, 0)) for _ in range(FRAMES)]
        self.models, self.count = {}, 0

    def add(self, name, shape, shift, display=None, share=None):
        """shift maps shape space to model space. share: reuse the painted faces of these boxes."""
        els = []
        for i, e in enumerate(shape.els):
            faces = {}
            for f in FACES:
                if f in e.skip or inside(e, f, shape.els):
                    continue
                key = (id(e), f)
                if key not in self.uv:
                    w, h = (max(1, round(v * TEXELS)) for v in e.size(f))
                    self.uv[key] = [w, h, e, f, self.count]
                    self.count += 1
                faces[f] = key
            els.append((e, faces))
        self.models[name] = (els, shift, display or {})

    uv = {}

    @staticmethod
    def moves(v):
        return v[2].anim is not None or face_of(v[2], v[3]) is not None

    @staticmethod
    def place(items, size):
        """Rows of falling height. Returns the rows used."""
        x = y = row = 0
        for v in items:
            w, h = v[0], v[1]
            if x + w > size:
                x, y, row = 0, y + row, 0
            if y + h > size:
                raise SystemExit("texture is full, raise ATLAS or MOVING")
            v += [x, y]
            x, row = x + w, max(row, h)
        return y + row

    def pack(self):
        """Paints every face once. Faces that never change go to the big texture, the others get FRAMES pictures."""
        still, moving = [], []
        for v in sorted(self.uv.values(), key=lambda v: (-v[1], -v[0], v[4])):
            w, h, e, f, n = v
            img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
            paint(img, 0, 0, w, h, e, f, n * 7919 + 17)
            seq = self.animate(img, e, f) if self.moves(v) else None
            if seq and any(q.tobytes() != img.tobytes() for q in seq):
                moving.append((v, seq))
            else:
                still.append((v, img))
        self.used = self.place([v for v, _ in still], ATLAS)
        self.used_moving = self.place([v for v, _ in moving], MOVING)
        for v, img in still:
            self.img.paste(img, (v[5], v[6]))
            v.append("0")
        for v, seq in moving:
            for frame, img in zip(self.frames, seq):
                frame.paste(img, (v[5], v[6]))
            v.append("1")

    @staticmethod
    def animate(img, e, face):
        w, h = img.size
        out = []
        art = face_of(e, face)
        lid = art.blink() if art else {}
        at = {(x, y): e.point(face, (x + 0.5) / w, (y + 0.5) / h) for x in range(w) for y in range(h)} if e.anim else {}
        for n in range(FRAMES):
            q = img.copy()
            if n in Face.CLOSED:
                for (x, y), src in lid.items():
                    q.putpixel((x, y), img.getpixel(src) if src else ramp(C["ink"])[3] + (255,))
            for (x, y), p in at.items():
                old = q.getpixel((x, y))
                new = e.anim(n / FRAMES, p, old[:3]) if old[3] else None
                if new:
                    q.putpixel((x, y), tuple(new) + (255,))
            out.append(q)
        return out

    def json(self, name):
        els, shift, display = self.models[name]
        out = []
        r = lambda v: round(v, 4) + 0.0
        for e, faces in els:
            j = {"from": [r(a + s) for a, s in zip(e.a, shift)], "to": [r(b + s) for b, s in zip(e.b, shift)]}
            if e.rot:
                o, axis, ang = e.rot
                j["rotation"] = {"origin": [r(a + s) for a, s in zip(o, shift)], "axis": axis, "angle": ang}
            if e.glow:
                j["light_emission"] = e.glow
            j["faces"] = {}
            for f, key in faces.items():
                w, h, _, _, _, x, y, texture = self.uv[key]
                k = 16 / (ATLAS if texture == "0" else MOVING)
                j["faces"][f] = {"uv": [r(x * k), r(y * k), r((x + w) * k), r((y + h) * k)], "texture": "#" + texture}
            if j["faces"]:
                out.append(j)
        textures = {"0": f"{NS}:item/cosmetics", "particle": f"{NS}:item/cosmetics"}
        if any(q["texture"] == "#1" for j in out for q in j["faces"].values()):
            textures["1"] = f"{NS}:item/cosmetics_moving"
        return {"textures": textures, "gui_light": "side", "display": display, "elements": out}


def rot_xyz(p, deg):
    x, y, z = p
    a, b, c = (math.radians(d) for d in deg)
    x, y = x * math.cos(c) - y * math.sin(c), x * math.sin(c) + y * math.cos(c)
    x, z = x * math.cos(b) + z * math.sin(b), -x * math.sin(b) + z * math.cos(b)
    y, z = y * math.cos(a) - z * math.sin(a), y * math.sin(a) + z * math.cos(a)
    return x, y, z


def corners(shapes, shift):
    for s in shapes:
        for e in s.els:
            for i in range(8):
                p = [(e.b if i >> k & 1 else e.a)[k] for k in range(3)]
                if e.rot:
                    o, axis, ang = e.rot
                    d = [q - c for q, c in zip(p, o)]
                    p = [q + c for q, c in zip(rot_xyz(d, [ang if ax == axis else 0 for ax in "xyz"]), o)]
                yield [q + c for q, c in zip(p, shift)]


def fit(shapes, shift, rotation, size, bottom=None):
    """A display transform that centres the item and scales it to size (16 = one slot or block)."""
    pts = [rot_xyz([c - 8 for c in p], rotation) for p in corners(shapes, shift)]
    lo, hi = [min(p[i] for p in pts) for i in range(3)], [max(p[i] for p in pts) for i in range(3)]
    k = min(4, size / max(hi[0] - lo[0], hi[1] - lo[1]))
    t = [-(a + b) / 2 * k for a, b in zip(lo, hi)]
    if bottom is not None:
        t[1] = bottom - lo[1] * k
    return {"rotation": list(rotation), "translation": [round(v, 3) for v in t], "scale": [round(k, 4)] * 3}


def displays(shapes, shift, turn=(22, 208, 0)):
    return {"gui": fit(shapes, shift, turn, 15.2), "ground": fit(shapes, shift, (0, 0, 0), 9, bottom=0), "fixed": fit(shapes, shift, (0, 180, 0), 14),
            "thirdperson_righthand": fit(shapes, shift, (0, 0, 0), 8), "thirdperson_lefthand": fit(shapes, shift, (0, 0, 0), 8),
            "firstperson_righthand": fit(shapes, shift, (0, 200, 0), 8), "firstperson_lefthand": fit(shapes, shift, (0, 200, 0), 8)}


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, separators=(",", ":")) + "\n", encoding="utf-8")


def main():
    b = Builder()
    for name, fn in HATS.items():
        s, shift = fn(), (8, 4, 8)
        d = displays([s], shift)
        d["head"] = {"rotation": [0, 0, 0], "translation": [0, 0, 0], "scale": [1.6, 1.6, 1.6]}
        b.add(f"hat/{name}", s, shift, d)
    pets = {}
    keep = []
    for name, fn in PETS.items():
        p = fn()
        keep.append(p)
        for pid, role, pivot, s in p.parts:
            b.add(f"pet/{name}_{pid}", s, [8 - v for v in pivot])
        whole = Shape()
        whole.els = [e for part in p.parts for e in part[3].els]
        keep.append(whole)
        pts = list(corners([whole], (0, 0, 0)))
        shift = [8 - (min(q[i] for q in pts) + max(q[i] for q in pts)) / 2 for i in range(3)]
        b.add(f"pet/{name}", whole, shift, displays([whole], shift))
        pets[name] = {"hover": p.hover, "scale": p.scale, "swing": p.swing, "parts": [{"id": i, "role": r, "pivot": [round(v, 3) for v in pv]} for i, r, pv, _ in p.parts]}
    b.pack()

    shutil.rmtree(PACK, ignore_errors=True)
    a = PACK / "assets" / NS
    (a / "textures/item").mkdir(parents=True)
    b.img.save(a / "textures/item/cosmetics.png")
    strip = Image.new("RGBA", (MOVING, MOVING * FRAMES))
    for i, frame in enumerate(b.frames):
        strip.paste(frame, (0, i * MOVING))
    strip.save(a / "textures/item/cosmetics_moving.png", optimize=True)
    write(a / "textures/item/cosmetics_moving.png.mcmeta", {"animation": {"frametime": TICKS, "interpolate": True}})
    for name in b.models:
        write(a / f"models/{name}.json", b.json(name))
        write(a / f"items/{name}.json", {"model": {"type": "minecraft:model", "model": f"{NS}:{name}"}})
    (PACK / "pack.mcmeta").write_text(json.dumps({"pack": {
        "description": "AreaSurvival cosmetics", "pack_format": MIN_FORMAT,
        "supported_formats": {"min_inclusive": MIN_FORMAT, "max_inclusive": MAX_FORMAT}, "min_format": MIN_FORMAT, "max_format": MAX_FORMAT}}, indent=2) + "\n")
    icon = Path(__file__).with_name("pack.png")
    if icon.exists():
        shutil.copy(icon, PACK / "pack.png")
    (ROOT / "src/main/resources/pets.json").write_text(json.dumps(pets, indent=2) + "\n")

    problems = check(a)
    DIST.mkdir(exist_ok=True)
    out = DIST / "AreaCosmetics-pack.zip"
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for f in sorted(p for p in PACK.rglob("*") if p.is_file()):
            info = zipfile.ZipInfo(f.relative_to(PACK).as_posix(), (2026, 1, 1, 0, 0, 0))
            info.compress_type, info.external_attr = zipfile.ZIP_DEFLATED, 0o644 << 16
            z.writestr(info, f.read_bytes())
    for name in b.models:
        print(f"{name:22} {len(b.json(name)['elements']):3} boxes")
    print(f"texture {ATLAS}x{ATLAS}, {b.used} rows used; animated {MOVING}x{MOVING}x{FRAMES}, {b.used_moving} rows used; zip {out.stat().st_size // 1024} KB; problems: {problems or 'none'}")
    if problems:
        raise SystemExit(1)


def check(a):
    bad = []
    for f in a.rglob("items/**/*.json"):
        m = json.loads(f.read_text())["model"]["model"].split(":")[1]
        if not (a / f"models/{m}.json").exists():
            bad.append(f"{f.name}: no model {m}")
    for f in a.rglob("models/**/*.json"):
        j = json.loads(f.read_text())
        for t in j["textures"].values():
            if not (a / f"textures/{t.split(':')[1]}.png").exists():
                bad.append(f"{f.name}: no texture {t}")
        for e in j["elements"]:
            if any(not -16 <= v <= 32 for v in e["from"] + e["to"]):
                bad.append(f"{f.name}: out of range {e['from']} {e['to']}")
            if any(p > q for p, q in zip(e["from"], e["to"])):
                bad.append(f"{f.name}: inside out {e['from']}")
            if "rotation" in e and e["rotation"]["angle"] not in (-45, -22.5, 0, 22.5, 45):
                bad.append(f"{f.name}: angle {e['rotation']['angle']}")
            for q in e["faces"].values():
                if any(not 0 <= v <= 16 for v in q["uv"]):
                    bad.append(f"{f.name}: uv {q['uv']}")
        for d in j["display"].values():
            if any(abs(v) > 80 for v in d["translation"]) or any(abs(v) > 4 for v in d["scale"]):
                bad.append(f"{f.name}: display out of range")
    return bad


if __name__ == "__main__":
    main()

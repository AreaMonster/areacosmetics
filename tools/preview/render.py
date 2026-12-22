#!/usr/bin/env python3
"""Renders the finished pack: python render.py [quick]. Needs playwright, pillow and `npm i && npm run build` here."""
import os
import base64, io, json, sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
from playwright.sync_api import sync_playwright

HERE = Path(__file__).resolve().parent; ROOT = HERE.parent.parent; A = ROOT / "pack/assets/areacosmetics"; OUT = ROOT / "dist"
SKINS = Path(os.environ.get("SKINS_JSON", "skins.json"))
uri = lambda p: "data:image/png;base64," + base64.b64encode(p.read_bytes()).decode()
models = {p.relative_to(A / "models").with_suffix("").as_posix(): json.loads(p.read_text()) for p in (A / "models").rglob("*.json")}
pets = json.loads((ROOT / "src/main/resources/pets.json").read_text())
HATS = "party miner blossom headphones wizard foxears crown halo visor beacon".split()
LABEL = dict(foxears="Fox ears", party="Party hat", miner="Miner helmet", blossom="Blossom crown", headphones="Headphones", wizard="Wizard hat", crown="Crown", halo="Halo", visor="Laser visor", beacon="Beacon")
F = os.environ.get("FONT_DIR", "fonts") + "/"


def font(size):
    from fontTools.ttLib import TTFont
    p = Path("/tmp/lilita.ttf")
    if not p.exists():
        f = TTFont(F + "lilita.woff2"); f.flavor = None; f.save(p)
    return ImageFont.truetype(str(p), size)


def backdrop(w, h):
    im = Image.new("RGB", (w, h)); a, b = (24, 84, 71), (11, 42, 38)
    px = im.load()
    for y in range(h):
        c = tuple(round(p + (q - p) * y / h) for p, q in zip(a, b))
        for x in range(w):
            d = 6 if ((x // 24 + (y // 24)) % 2) else 0
            px[x, y] = tuple(v + d for v in c)
    return im


with sync_playwright() as p:
    b = p.chromium.launch(args=["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader"])
    g = b.new_page(); g.on("pageerror", lambda e: print("ERR", e)); g.set_content("<body></body>"); g.add_script_tag(path=str(HERE / "view.bundle.js"))
    skin = json.loads(SKINS.read_text())["AreaMonster"] if SKINS.exists() else uri(A / "textures/item/cosmetics.png")
    g.evaluate("d=>view.setup(d)", dict(models=models, pets=pets, texture=uri(A / "textures/item/cosmetics.png"), skin=skin))
    shot = lambda **k: Image.open(io.BytesIO(base64.b64decode(g.evaluate("o=>view.shot(o)", k).split(",")[1]))).convert("RGBA")

    def sheet(cells, cols, cw, ch, out, title):
        rows = -(-len(cells) // cols); im = backdrop(cols * cw, rows * ch + 90); d = ImageDraw.Draw(im); d.text((30, 20), title, font=font(46), fill="#ffd45e")
        for i, (label, pics) in enumerate(cells):
            x, y = i % cols * cw, 90 + i // cols * ch
            for (pic, px, py) in pics:
                im.paste(pic, (x + px, y + py), pic)
            d.text((x + cw / 2, y + ch - 34), label, font=font(27), fill="white", anchor="mm")
        im.save(OUT / out)
    hats = [(LABEL[n], [(shot(kind="hat", name=n, w=340, h=400, yaw=-28, pitch=10, span=2.1, cy=.42), 0, 0), (shot(kind="hat", name=n, w=170, h=200, yaw=150, pitch=16, span=2.1, cy=.42), 250, 180)]) for n in HATS]
    sheet(hats, 5, 420, 450, "hats.png", "Hats")
    cells = []
    for n in pets:
        hv = pets[n]["hover"] > 0
        cells.append((n.capitalize(), [(shot(kind="pet", name=n, w=400, h=400, yaw=28, pitch=12, span=1.75, cy=.5), 0, 10), (shot(kind="pet", name=n, w=260, h=260, yaw=68, pitch=12, span=1.8, cy=.5, walk=1, t=1.4), 380, 0),
                                       (shot(kind="pet", name=n, w=200, h=200, yaw=205, pitch=20, span=1.8, cy=.5, walk=1, t=4.4), 410, 235)]))
    sheet(cells, 3, 640, 460, "pets.png", "Pets")
    (OUT / "icons").mkdir(exist_ok=True)
    for n in ["hat/" + h for h in HATS] + ["pet/" + q for q in pets]:
        shot(kind="icon", name=n, w=256, h=256).save(OUT / "icons" / (n.replace("/", "_") + ".png"))
    # Pack icon: the crowned fox on the lobby's dark green
    im = backdrop(256, 256).convert("RGBA"); q = shot(kind="icon", name="pet/fox", w=208, h=208); im.alpha_composite(q, (22, 46)); q = shot(kind="icon", name="hat/crown", w=104, h=104); im.alpha_composite(q, (96, 2))
    im.convert("RGB").resize((128, 128), Image.LANCZOS).save(HERE.parent / "pack.png")
    b.close()
icons = sorted((OUT / "icons").glob("*.png")); im = backdrop(8 * 140, 2 * 140)
for i, f in enumerate(icons):
    q = Image.open(f).resize((128, 128)); im.paste(q, (i % 8 * 140 + 6, i // 8 * 140 + 6), q)
im.save("/tmp/icons.png")

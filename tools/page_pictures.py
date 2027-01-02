#!/usr/bin/env python3
"""Makes the pictures for the page: the row of screens at the top, the backup, the colors, the sheet with more screens, and the picture
that stands beside a link to the page. README.md shows them. The moving ones are made by page_films.py.

    tools/page_pictures.py FOLDER [NAME ...]

FOLDER is android/app/build/page, filled by the app itself; how is said at the top of PageTest.kt. Needs Python 3 with Pillow.
"""
import pathlib
import sys
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = pathlib.Path(__file__).resolve().parent.parent
PICTURES = HERE / "docs/pictures"
BACK, INK, SOFT = (0xD6, 0xDA, 0xE8), (0x1A, 0x1B, 0x21), (0x4B, 0x4C, 0x53)
TOP = ["home-light-sea", "photos-light-sea", "albums-light-sea", "details", "albums-dark-sea"]
BACKUP = [("backup-off", "Choose your account"), ("backup-albums", "Pick your albums"), ("restore", "Bring them back")]
MORE = [("clean", "Similar shots, tidied up"), ("cover", "Any photo as the cover"), ("edit", "Correct date and place"),
        ("towns", "All your places"), ("everybody", "Everybody you know"), ("more-dark-sea", "Everything else in one tab")]
LOOKS = ["home-light-leaf", "more-light-clay", "more-light-orchid", "more-dark-leaf", "home-dark-orchid"]


def font(size):
    f = ImageFont.truetype(str(HERE / "android/app/src/main/res/font/gsf.ttf"), size)
    f.set_variation_by_axes([{b"Weight": 600, b"wght": 600}.get(a["name"], a["default"]) for a in f.get_variation_axes()])
    return f


def rounded(size, corner, line=0):
    mask = Image.new("L", (size[0] * 2, size[1] * 2), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size[0] * 2 - 1, size[1] * 2 - 1), corner * 2, fill=None if line else 255, outline=255 if line else None, width=line * 2)
    return mask.resize(size, Image.LANCZOS)


def phone(shot, width, height=0):
    """A screen with round corners and a thin edge."""
    shot = (shot if isinstance(shot, Image.Image) else Image.open(shot)).convert("RGB")
    shot = shot.resize((width or round(shot.width * height / shot.height), height or round(shot.height * width / shot.width)), Image.LANCZOS)
    corner = round(shot.width * .095)
    edge = Image.new("L", shot.size, 0)
    edge.paste(rounded(shot.size, corner, 1).point(lambda a: a * 46 // 255))
    shot.paste((0x60, 0x64, 0x6E), (0, 0), edge)
    shot.putalpha(rounded(shot.size, corner))
    return shot


def place(out, shot, x, y):
    """With a soft shadow, so that light screens stand out."""
    shade = Image.new("L", out.size, 0)
    shade.paste(shot.getchannel("A").point(lambda a: a * 38 // 255), (x, y + 5))
    out.paste((0x20, 0x26, 0x33), (0, 0), shade.filter(ImageFilter.GaussianBlur(10)))
    out.paste(shot, (x, y), shot)


def save(out, name, corner):
    """With round corners, see-through around them: the page can be light or dark. With photos, WebP is many times smaller than PNG."""
    out.putalpha(rounded(out.size, corner))
    if name.endswith(".png"):
        out.save(PICTURES / name, optimize=True)
    else:
        out.save(PICTURES / name, quality=88, method=6)
    print(name, out.size, f"{(PICTURES / name).stat().st_size / 1e6:.2f} MB", flush=True)


def row(name, shots, width, edge, gap, corner):
    """Screens beside each other, all as high as each other."""
    height = round((width - 2 * edge - (len(shots) - 1) * gap) / sum(s.width / s.height for s in shots))
    shots = [phone(s, 0, height) for s in shots]
    out = Image.new("RGB", (sum(s.width for s in shots) + (len(shots) - 1) * gap + 2 * edge, height + 2 * edge), BACK)
    x = edge
    for shot in shots:
        place(out, shot, x, edge)
        x += shot.width + gap
    save(out, name, corner)


def sheet(name, list, columns, width, each, edge, gap, letters, corner):
    """Screens under their titles, [columns] beside each other."""
    f, shots = font(letters), [phone(LOOK / f"{n}.png", each) for n, _ in list]
    title, head, tall = round(letters * 1.75), min(edge, 60), max(s.height for s in shots)
    space = (width - 2 * edge - columns * each) / max(1, columns - 1)
    rows = -(-len(list) // columns)
    out = Image.new("RGB", (width, 2 * head - letters // 4 + rows * (title + tall) + (rows - 1) * gap), BACK)
    draw = ImageDraw.Draw(out)
    for i, (shot, (_, text)) in enumerate(zip(shots, list)):
        x, y = edge + round(i % columns * (each + space)), head - letters // 4 + i // columns * (title + tall + gap)
        assert draw.textlength(text, f) <= each + space - 4, text
        draw.text((x + each / 2, y), text, font=f, fill=INK, anchor="ma")
        place(out, shot, x, y + title)
    save(out, name, corner)


def card():
    """What other sites show beside a link to the page (Settings, Social preview): 1280 by 640, nothing see-through, under 1 MB."""
    out = Image.new("RGB", (1280, 640), BACK)
    draw = ImageDraw.Draw(out)
    icon = Image.open(PICTURES / "icon.png").convert("RGBA").resize((112, 112), Image.LANCZOS)
    out.paste(icon, (64, 104), icon)
    draw.text((60, 236), "Gallery", font=font(104), fill=INK)
    for i, line in enumerate(["For Pixel users", "who love Material You."]):
        draw.text((64, 378 + i * 46), line, font=font(34), fill=SOFT)
    for i, name in enumerate(["albums-light-sea", "home-light-sea", "details"]):
        place(out, phone(LOOK / f"{name}.png", 250), 486 + i * 266, [44, 84, 124][i])
    out.save(PICTURES / "card.png", optimize=True)
    if (PICTURES / "card.png").stat().st_size > 950_000:
        out.quantize(256, dither=Image.Dither.FLOYDSTEINBERG).save(PICTURES / "card.png", optimize=True)
    print("card.png", out.size, (PICTURES / "card.png").stat().st_size)


def look(name):
    return Image.open(LOOK / f"{name}.png").convert("RGB")


if __name__ == "__main__":
    LOOK = pathlib.Path(sys.argv[1])
    PICTURES.mkdir(exist_ok=True)
    for what, make in {
        # the PNG is for the profile page
        "screens": lambda: (row("screens.webp", [look(n) for n in TOP], 2400, 56, 36, 56), row("screens.png", [look(n) for n in TOP], 2400, 56, 36, 56), row("screens-phone.webp", [look(n) for n in TOP[:3]], 1200, 40, 26, 44)),
        "backup": lambda: (sheet("backup.webp", BACKUP, 3, 1600, 387, 110, 0, 34, 45), sheet("backup-phone.webp", BACKUP[1:], 2, 1080, 470, 48, 0, 36, 56)),
        "looks": lambda: (row("looks.webp", [look(n) for n in LOOKS], 1800, 44, 28, 45), row("looks-phone.webp", [look(n) for n in LOOKS[::2]], 1200, 40, 26, 44)),
        "more": lambda: (sheet("more.webp", MORE, 3, 1600, 387, 110, 48, 34, 45), sheet("more-phone.webp", MORE, 2, 1080, 470, 48, 48, 36, 56)),
        "card": card,
    }.items():
        if not sys.argv[2:] or what in sys.argv[2:]:
            make()

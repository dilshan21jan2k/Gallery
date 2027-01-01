#!/usr/bin/env python3
"""Makes the pictures for the page: the row of screens at the top, the features in motion, and the sheet with more of them, each for wide windows
and for phones. They look like those of Surge.

    GALLERY_PHOTOS=... gradle :app:testDebugUnitTest --tests '*LookTest*'                       draws the screens
    GALLERY_PHOTOS=... GALLERY_FILM=1 gradle :app:testDebugUnitTest --tests '*LookTest*.film*'  films the features
    tools/page_pictures.py android/app/build/look                                               puts them together

Needs Pillow and ffmpeg. Only ever with drawn photos: nobody's real pictures belong on the page.
"""
import pathlib, subprocess, sys, tempfile

from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = pathlib.Path(__file__).resolve().parent.parent
PICTURES = HERE / "docs/pictures"
LOOK = pathlib.Path(sys.argv[1])
BACK, INK = (0xD6, 0xDA, 0xE8), (0x1A, 0x1B, 0x21)
TOP = ["tl0", "op1", "op2", "v1", "w4"]
MOVING = [("group", "Drag to make a group"), ("pinch", "Pinch for your size"), ("turn", "Turn it with two fingers"), ("colors", "Your colors, day and night")]
SHOTS = [("n1", "Names on the faces"), ("e8", "People with their contact"), ("v3", "Details and the place"),
         ("ar8", "Covers in your colors"), ("f-private", "Private, encrypted"), ("bk3", "Finds your old backups")]


def font(size):
    f = ImageFont.truetype(str(HERE / "android/app/src/main/res/font/gsf.ttf"), size)
    try:
        f.set_variation_by_axes([{b"Weight": 600, b"wght": 600}.get(a["name"], a["default"]) for a in f.get_variation_axes()])
    except OSError:
        pass
    return f


def rounded(size, corner, line=0):
    mask = Image.new("L", (size[0] * 2, size[1] * 2), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, size[0] * 2 - 1, size[1] * 2 - 1), corner * 2, fill=None if line else 255, outline=255 if line else None, width=line * 2)
    return mask.resize(size, Image.LANCZOS)


def phone(file, width, height=0):
    """A screen with round corners and a thin edge."""
    shot = Image.open(file).convert("RGB")
    shot = shot.resize((width or round(shot.width * height / shot.height), height or round(shot.height * width / shot.width)), Image.LANCZOS)
    dark = sum(shot.getpixel((shot.width // 2, 4))) < 200
    corner = round(shot.width * .095)
    shot.paste((0x40, 0x44, 0x4A) if dark else (0xC9, 0xCC, 0xD3), (0, 0), rounded(shot.size, corner, 1))
    shot.putalpha(rounded(shot.size, corner))
    return shot


def place(out, shot, x, y):
    """With a soft shadow, so that light screens stand out."""
    shade = Image.new("L", out.size, 0)
    shade.paste(shot.getchannel("A").point(lambda a: a * 38 // 255), (x, y + 5))
    out.paste((0x20, 0x26, 0x33), (0, 0), shade.filter(ImageFilter.GaussianBlur(10)))
    out.paste(shot, (x, y), shot)


def save(out, name, corner):
    """With round corners, see-through around them: the page can be light or dark."""
    out.putalpha(rounded(out.size, corner))
    out.save(PICTURES / name, optimize=True)
    print(name, out.size, (PICTURES / name).stat().st_size)


def top(name, width, edge, gap, corner):
    sizes = [Image.open(LOOK / f"{n}.png").size for n in TOP]
    height = round((width - 2 * edge - (len(TOP) - 1) * gap) / sum(w / h for w, h in sizes))
    shots = [phone(LOOK / f"{n}.png", 0, height) for n in TOP]
    out = Image.new("RGB", (sum(s.width for s in shots) + (len(TOP) - 1) * gap + 2 * edge, height + 2 * edge), BACK)
    x = edge
    for shot in shots:
        place(out, shot, x, edge)
        x += shot.width + gap
    save(out, name, corner)


def table(titles, tall, columns, width, each, edge, gap, letters):
    """An empty sheet with the titles, and where each screen goes."""
    f = font(letters)
    title, head = round(letters * 1.75), min(edge, 60)
    space = (width - 2 * edge - columns * each) / max(1, columns - 1)
    rows = -(-len(titles) // columns)
    out = Image.new("RGB", (width, 2 * head - letters // 4 + rows * (title + tall) + (rows - 1) * gap), BACK)
    spots = []
    for i, text in enumerate(titles):
        x, y = edge + round(i % columns * (each + space)), head - letters // 4 + i // columns * (title + tall + gap)
        assert ImageDraw.Draw(out).textlength(text, f) <= each + space - 4, text
        ImageDraw.Draw(out).text((x + each / 2, y), text, font=f, fill=INK, anchor="ma")
        spots.append((x, y + title))
    return out, spots


def sheet(name, columns, width, each, edge, gap, letters, corner):
    shots = [phone(LOOK / f"{n}.png", each) for n, _ in SHOTS]
    out, spots = table([t for _, t in SHOTS], max(s.height for s in shots), columns, width, each, edge, gap, letters)
    for shot, (x, y) in zip(shots, spots):
        place(out, shot, x, y)
    save(out, name, corner)


def moving(name, columns, width, each, edge, gap, letters, corner, step=60):
    """All films beside each other. Each starts again with the longest one."""
    films = [sorted((LOOK / f"film-{n}").glob("*.png")) for n, _ in MOVING]
    first = phone(films[0][0], each)
    base, spots = table([t for _, t in MOVING], first.height, columns, width, each, edge, gap, letters)
    for x, y in spots:
        place(base, first, x, y)
    # A GIF is either see-through or not at each spot, so the corners get the color of the page: one for light pages, one for dark ones.
    for page, color in (("", (255, 255, 255)), ("-dark", (0x0D, 0x11, 0x17))):
        with tempfile.TemporaryDirectory() as work:
            for i in range(max(map(len, films))):
                out = base.copy()
                for film, (x, y) in zip(films, spots):
                    shot = phone(film[min(i, len(film) - 1)], each)
                    out.paste(shot, (x, y), shot)
                whole = Image.new("RGB", out.size, color)
                whole.paste(out, (0, 0), rounded(out.size, corner))
                whole.save(f"{work}/{i:03}.png", compress_level=1)
            to = PICTURES / f"{name}{page}.gif"
            subprocess.run(["ffmpeg", "-y", "-v", "error", "-framerate", str(1000 / step), "-i", f"{work}/%03d.png", "-filter_complex",
                            "split[a][b];[a]palettegen=max_colors=256:stats_mode=full[p];[b][p]paletteuse=dither=none:diff_mode=rectangle", "-loop", "0", str(to)], check=True)
        print(to.name, base.size, to.stat().st_size)


PICTURES.mkdir(exist_ok=True)
top("screens.png", 2400, 56, 36, 56)
sheet("features.png", 3, 2000, 470, 130, 56, 38, 56)
sheet("features-phone.png", 2, 1080, 470, 48, 48, 36, 56)
moving("moving", 4, 1280, 270, 40, 30, 22, 28)
moving("moving-phone", 2, 640, 270, 32, 28, 21, 28)

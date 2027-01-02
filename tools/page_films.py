#!/usr/bin/env python3
"""Makes the moving pictures for the page out of what the app filmed of itself: three phones beside each other that play one after the
other, and another one for narrow screens that shows the same phones in turn. README.md shows them.

    tools/page_films.py FOLDER [NAME ...]

FOLDER is android/app/build/page, filled by the app itself; how is said at the top of PageTest.kt: 25 pictures a second, and where the
fingers are. They become WebP: a GIF has 256 colors, which is too few for photos. Needs Python 3 with Pillow and numpy.
"""
import functools
import io
import multiprocessing
import pathlib
import struct
import sys
import numpy
from PIL import Image, ImageDraw
import page_pictures as look

RATE, TURN = 25, 9  # How many pictures it takes until the next phone is there.
# What the phones show, and what is said above them. A number of seconds stands for a picture that doesn't move.
FILMS = {
    "albums": [("group", "Drag to make a group"), ("pinch", "Pinch for your size"), ("move", "Move photos as you like")],
    "view": [("turn", "Turn it with two fingers"), ("details", "Swipe up for the details"), ("names", "See who it is")],
    "places": [("person", "Everybody has a page"), ("map", "All photos on the map"), ("search", "Find it with one word")],
    "private": [("lock", "Lock an album"), ("inside", "Hide it behind a PIN"), ("privacy", "Lock the whole app", 2.6)],
}


class Screen:
    """What one phone shows, [width] wide."""
    def __init__(self, folder, name, width, still=0):
        self.folder = folder / f"film-{name}"
        self.files = [folder / f"{name}.png"] if still else sorted(self.folder.glob("*.png"))
        self.count = round(still * RATE) if still else len(self.files)
        self.marks = [[]] if still else [[tuple(map(float, p.split(","))) for p in line.split()] for line in (self.folder / "marks.txt").read_text().splitlines()]
        self.first = look.phone(self.files[0], width)
        self.size, self.mask = self.first.size, self.first.getchannel("A")

    @functools.lru_cache(4)
    def frame(self, n):
        n = min(n, len(self.files) - 1)
        shot, marks = look.phone(self.files[n], self.size[0]).convert("RGB"), self.marks[n]
        for i, (x, y) in enumerate(marks):
            since = 0
            while since < 4 and n - since >= 0 and len(self.marks[n - since]) > i:
                since += 1
            big, r = 4, 40
            part = Image.new("RGBA", (r * 2 * big, r * 2 * big), (0, 0, 0, 0))
            size = self.size[0] * .052
            ImageDraw.Draw(part).ellipse([(r - size) * big, (r - size) * big, (r + size) * big, (r + size) * big], fill=(0x20, 0x26, 0x33, 120), outline=(255, 255, 255, 240), width=round(2.2 * big))
            part = part.resize((r * 2, r * 2), Image.LANCZOS)
            part.putalpha(part.getchannel("A").point(lambda a: a * since // 4))
            shot.paste(part, (round(x * self.size[0]) - r, round(y * self.size[1]) - r), part)
        return shot


def soft(t):
    t = min(1, max(0, t))
    return t * t * (3 - 2 * t)


class Film:
    """Each phone plays when it is its turn. At the end all go back to where they began, so that it starts again without a jump."""
    def __init__(self, folder, name, each):
        self.titles = [f[1] for f in FILMS[name]]
        self.screens = [Screen(folder, f[0], each, *f[2:]) for f in FILMS[name]]
        self.starts, n = [], 0
        for s in self.screens:
            self.starts.append(n)
            n += s.count + TURN
        self.count = n

    def now(self, n):
        """Which phone it is, which picture of it, and how far the way to the next one is."""
        i = max(k for k, s in enumerate(self.starts) if s <= n)
        at = n - self.starts[i]
        return i, min(at, self.screens[i].count - 1), soft((at - self.screens[i].count + 1) / TURN)


class Wide(Film):
    corner, letters, quality, step = 45, 34, 64, 1
    def __init__(self, folder, name):
        super().__init__(folder, name, 387)
        tall = max(s.size[1] for s in self.screens)
        self.size = (1600, 94 + tall + 50)
        self.ground, self.spots = Image.new("RGB", self.size, look.BACK), []
        for i, s in enumerate(self.screens):
            self.spots.append((110 + round(i * (387 + 109.5)), 94))
            look.place(self.ground, s.first, *self.spots[-1])
        f = look.font(self.letters)
        for t in self.titles:
            assert f.getlength(t) < 387 + 90, t

    def draw(self, n):
        out, (i, at, way) = self.ground.copy(), self.now(n)
        last = i == len(self.screens) - 1
        for k, s in enumerate(self.screens):
            if k > i:
                continue
            shot = s.frame(at if k == i else s.count - 1)
            if last and way > 0:
                shot = Image.blend(shot, s.frame(0), way)
            out.paste(shot, self.spots[k], s.mask)
        draw, f = ImageDraw.Draw(out), look.font(self.letters)
        following = (i + 1) % len(self.screens)
        for k, t in enumerate(self.titles):
            on = 1 - way if k == i else way if k == following else 0
            quiet = .42
            ink = tuple(round(b + (c - b) * (quiet + (1 - quiet) * on)) for b, c in zip(look.BACK, look.INK))
            draw.text((self.spots[k][0] + 387 / 2, 50), t, font=f, fill=ink, anchor="mm")
        return out


class Narrow(Film):
    # a small screen with many dots hides what is lost; every second picture is enough for it
    corner, letters, quality, step = 37, 40, 50, 2
    def __init__(self, folder, name):
        super().__init__(folder, name, 560)
        self.size = (720, 100 + max(s.size[1] for s in self.screens) + 50)
        self.grounds = []
        for s, t in zip(self.screens, self.titles):
            g = Image.new("RGB", self.size, look.BACK)
            look.place(g, s.first, 80, 100)
            ImageDraw.Draw(g).text((360, 54), t, font=look.font(self.letters), fill=look.INK, anchor="mm")
            self.grounds.append(g)

    def one(self, i, at):
        out = self.grounds[i].copy()
        out.paste(self.screens[i].frame(at), (80, 100), self.screens[i].mask)
        return out

    def draw(self, n):
        i, at, way = self.now(n)
        here = self.one(i, at)
        if way == 0:
            return here
        out, x, there = Image.new("RGB", self.size, look.BACK), round(self.size[0] * way), self.one((i + 1) % len(self.screens), 0)
        out.paste(here, (-x, 0))
        out.paste(there, (self.size[0] - x, 0))
        return out


class Web:
    """Writes a moving WebP. After the first picture, only the parts that changed are stored. While things move, small changes wait until they
    are large enough to be seen; as soon as it stands still all of them are made up for, so that nothing of what was there before shines through."""
    def __init__(self, shape, quality):
        self.shape, self.quality, self.parts, self.was = shape, quality, [], None

    def add(self, shot, time):
        now = numpy.asarray(shot.convert("RGB")).astype(numpy.int16)
        if self.was is None:
            self.was, full = now.copy(), shot.convert("RGBA")
            full.putalpha(self.shape)
            return self.part(full, 0, 0, time, False)
        change = numpy.abs(now - self.was).max(2)
        high, wide = change.shape
        # in squares of 8 dots: what is seen through them needs next to no room, and they are how the colors are stored
        change = numpy.pad(change, ((0, -high % 8), (0, -wide % 8))).reshape(-(-high // 8), 8, -(-wide // 8), 8).max((1, 3)) > (1 if time > 120 else 6)
        if not change.any():
            self.parts[-1][-1] += time
            return
        rows, columns = numpy.flatnonzero(change.any(1)), numpy.flatnonzero(change.any(0))
        top, left, bottom, right = rows[0] * 8, columns[0] * 8, min(high, rows[-1] * 8 + 8), min(wide, columns[-1] * 8 + 8)
        mask = change.repeat(8, 0).repeat(8, 1)[:high, :wide]
        self.was[mask] = now[mask]
        part = shot.convert("RGBA").crop((left, top, right, bottom))
        part.putalpha(Image.fromarray((mask[top:bottom, left:right] * 255).astype(numpy.uint8)))
        self.part(part, left, top, time, True)

    def part(self, shot, x, y, time, over):
        b = io.BytesIO()
        # exact: what is see-through keeps its colors, or the edges of the parts would take on some of the wrong ones
        shot.save(b, "WEBP", quality=self.quality, method=5, exact=True)
        b, at, data = b.getvalue(), 12, b""
        while at < len(b):
            size = struct.unpack_from("<I", b, at + 4)[0]
            size += size % 2 + 8
            if b[at:at + 4] in (b"ALPH", b"VP8 ", b"VP8L"):
                data += b[at:at + size]
            at += size
        few = lambda n: int(n).to_bytes(3, "little")
        self.parts.append([few(x // 2) + few(y // 2) + few(shot.width - 1) + few(shot.height - 1), (b"\0" if over else b"\2") + data, time])

    def save(self, to):
        few = lambda n: int(n).to_bytes(3, "little")
        chunk = lambda name, data: name + struct.pack("<I", len(data)) + data + b"\0" * (len(data) % 2)
        body = b"WEBP" + chunk(b"VP8X", b"\x12\0\0\0" + few(self.shape.width - 1) + few(self.shape.height - 1)) + chunk(b"ANIM", b"\0" * 6)
        body += b"".join(chunk(b"ANMF", place + few(time) + data) for place, data, time in self.parts)
        to.write_bytes(b"RIFF" + struct.pack("<I", len(body)) + body)


def make(job):
    kind, folder, name = job
    film = kind(folder, name)
    web, last, time = Web(look.rounded(film.size, film.corner), film.quality), None, 0
    # A picture that stays the same is kept once, for longer.
    for n in range(0, film.count, kind.step):
        shot = film.draw(n)
        if last and shot.tobytes() != last.tobytes():
            web.add(last, time)
            time = 0
        last = shot
        time += kind.step * 1000 // RATE
    web.add(last, time)
    to = look.PICTURES / f"film-{name}{'-phone' if kind is Narrow else ''}.webp"
    web.save(to)
    return f"{to.name} {film.size} {to.stat().st_size / 1e6:.2f} MB, {film.count / RATE:.1f} s, {len(web.parts)} pictures"


if __name__ == "__main__":
    folder, names = pathlib.Path(sys.argv[1]), sys.argv[2:] or FILMS
    with multiprocessing.Pool(4) as pool:
        for done in pool.imap_unordered(make, [(k, folder, n) for n in names for k in (Wide, Narrow)]):
            print(done, flush=True)

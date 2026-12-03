"""The invented library the demo server serves (review R41): titles, authors, covers and sound made up for this project.

Nothing here comes from a real library. Covers are generated pictures (no text), the "audio" is generated tones: a
different pitch for each chapter, so a chapter change is audible. Everything is built on demand from the numbers below.
"""

import functools
import hashlib
import struct
import zlib
from dataclasses import dataclass

SAMPLE_RATE = 8000  # Hz; mono, 16 bit: 16,000 bytes per second, small enough to stream and to generate on the fly
BYTES_PER_SECOND = SAMPLE_RATE * 2
WAV_HEADER_SIZE = 44

# Tone pitches whose period is a whole number of samples at 8 kHz (so a period can be repeated without a seam).
PITCHES_HZ = [200, 250, 320, 400, 500, 800, 1000]

LIBRARY_ID = "lib_demo_books"
FOLDER_ID = "fol_demo_books"
USER_ID = "usr_demo"


@dataclass(frozen=True)
class Chapter:
    title: str
    seconds: int


@dataclass(frozen=True)
class AudioFile:
    """One audio file of a book: its chapters are consecutive and set its length."""
    ino: str
    chapters: tuple

    @property
    def seconds(self) -> int:
        return sum(c.seconds for c in self.chapters)


@dataclass(frozen=True)
class Book:
    id: str
    title: str
    author: str
    narrator: str
    series: str  # "" for none
    sequence: str
    year: str
    genre: str
    description: str
    files: tuple
    added_days_ago: int
    hue: int = 0  # the cover colour, 0 to 359

    @property
    def seconds(self) -> int:
        return sum(f.seconds for f in self.files)

    @property
    def chapters(self) -> list:
        """(title, start, end) over the whole book, in seconds."""
        out, at = [], 0
        for f in self.files:
            for c in f.chapters:
                out.append((c.title, at, at + c.seconds))
                at += c.seconds
        return out

    @property
    def file_offsets(self) -> list:
        """(file, start offset in seconds) in book order."""
        out, at = [], 0
        for f in self.files:
            out.append((f, at))
            at += f.seconds
        return out


def _chapters(*titles_and_seconds):
    return tuple(Chapter(t, s) for t, s in titles_and_seconds)


def _book(n, title, author, narrator, series, sequence, year, genre, description, files, days, hue):
    return Book(
        id=f"li_demo{n:02d}", title=title, author=author, narrator=narrator, series=series, sequence=sequence,
        year=year, genre=genre, description=description, files=files, added_days_ago=days, hue=hue,
    )


def _one_file(n, *chapters):
    return (AudioFile(ino=f"{900000 + n}", chapters=_chapters(*chapters)),)


BOOKS = [
    _book(1, "The Lantern Orchard", "Ada Quill", "Mira Voss", "The Orchard Cycle", "1", "2019", "Fantasy",
          "A made-up story about a keeper of lanterns in an orchard that grows light. Invented for the demo library.",
          _one_file(1, ("The Gate", 50), ("First Harvest", 55), ("The Long Row", 60)), 3, 38),
    _book(2, "The Orchard at Dusk", "Ada Quill", "Mira Voss", "The Orchard Cycle", "2", "2021", "Fantasy",
          "The second made-up book of the orchard. Invented for the demo library.",
          _one_file(2, ("Embers", 55), ("The Wind Fruit", 60), ("Nightfall", 65)), 10, 28),
    _book(3, "Salt and Starlight", "Bram Lantern", "Tomas Reed", "", "", "2020", "Adventure",
          "A made-up sea voyage told in three short parts. Invented for the demo library.",
          _one_file(3, ("Leaving Port", 70), ("Open Water", 70), ("The Fixed Star", 70)), 18, 205),
    _book(4, "A Quiet Engine", "Cleo Marrow", "Ines Calder", "", "", "2018", "Science Fiction",
          "A made-up tale of a machine that learns to be still. Invented for the demo library.",
          _one_file(4, ("Idle", 45), ("Warmup", 45), ("Rest", 50)), 30, 265),
    _book(5, "The Cartographer's Apprentice", "Dov Penhallow", "Tomas Reed", "Maps of Nowhere", "1", "2022", "Mystery",
          "A made-up mystery about a map that changes. Invented for the demo library.",
          _one_file(5, ("A Blank Sheet", 60), ("The First Line", 60), ("Where It Ends", 60)), 45, 150),
    _book(6, "Paper Moons", "Cleo Marrow", "Ines Calder", "", "", "2017", "Literary Fiction",
          "A made-up story in two files, to try playing across files. Invented for the demo library.",
          (
              AudioFile(ino="900061", chapters=_chapters(("Cut", 50), ("Fold", 50))),
              AudioFile(ino="900062", chapters=_chapters(("Hang", 50), ("Fall", 50))),
          ), 60, 320),
    _book(7, "Field Notes From Nowhere", "Dov Penhallow", "Mira Voss", "Maps of Nowhere", "2", "2023", "Mystery",
          "More made-up notes from the same invented place. Invented for the demo library.",
          _one_file(7, ("Arrival", 55), ("Survey", 55), ("Departure", 55)), 75, 170),
    _book(8, "The Last Lighthouse Keeper", "Bram Lantern", "Tomas Reed", "", "", "2016", "Historical Fiction",
          "A made-up keeper, a made-up light, one long night. Invented for the demo library.",
          _one_file(8, ("Dusk", 60), ("The Lamp", 60), ("Dawn", 60)), 90, 55),
]

BOOKS_BY_ID = {b.id: b for b in BOOKS}
COLLECTIONS = [("col_demo_cozy", "Cozy listens", ["li_demo03", "li_demo04", "li_demo06"])]


def find_file(book_id: str, ino: str):
    """(book, file, start offset in seconds) for an audio file's id, or None."""
    book = BOOKS_BY_ID.get(book_id)
    if book is None:
        return None
    for f, offset in book.file_offsets:
        if f.ino == ino:
            return book, f, offset
    return None


# --- sound -------------------------------------------------------------------------------------------------------

def _tone_period(pitch_hz: int) -> bytes:
    """One period of a square-ish tone at a quiet level, as 16 bit little-endian samples."""
    n = SAMPLE_RATE // pitch_hz
    samples = [(3000 if i < n // 2 else -3000) for i in range(n)]
    return struct.pack("<" + "h" * n, *samples)


_PERIODS = {p: _tone_period(p) for p in PITCHES_HZ}


def wav_header(data_bytes: int) -> bytes:
    return (
        b"RIFF" + struct.pack("<I", 36 + data_bytes) + b"WAVEfmt " + struct.pack("<IHHIIHH", 16, 1, 1, SAMPLE_RATE, BYTES_PER_SECOND, 2, 16)
        + b"data" + struct.pack("<I", data_bytes)
    )


def wav_size(audio_file: AudioFile) -> int:
    return WAV_HEADER_SIZE + audio_file.seconds * BYTES_PER_SECOND


def _pcm(audio_file: AudioFile, start: int, end: int) -> bytes:
    """The sound bytes [start, end) of the file's data: each chapter has its own pitch."""
    out = bytearray()
    at = 0
    for index, chapter in enumerate(audio_file.chapters):
        length = chapter.seconds * BYTES_PER_SECOND
        lo, hi = max(start, at), min(end, at + length)
        if lo < hi:
            period = _PERIODS[PITCHES_HZ[index % len(PITCHES_HZ)]]
            phase = (lo - at) % len(period)
            repeats = (hi - lo + phase) // len(period) + 2
            out += (period * repeats)[phase:phase + (hi - lo)]
        at += length
    return bytes(out)


def wav_range(audio_file: AudioFile, start: int, end: int) -> bytes:
    """The bytes [start, end) of the whole WAV file (header included); end is exclusive and at most wav_size."""
    header = wav_header(audio_file.seconds * BYTES_PER_SECOND)
    out = bytearray()
    if start < WAV_HEADER_SIZE:
        out += header[start:min(end, WAV_HEADER_SIZE)]
    if end > WAV_HEADER_SIZE:
        out += _pcm(audio_file, max(start, WAV_HEADER_SIZE) - WAV_HEADER_SIZE, end - WAV_HEADER_SIZE)
    return bytes(out)


# --- covers ------------------------------------------------------------------------------------------------------

def _hsv(h: int, s: float, v: float):
    import colorsys
    r, g, b = colorsys.hsv_to_rgb(h / 360.0, s, v)
    return int(r * 255), int(g * 255), int(b * 255)


@functools.lru_cache(maxsize=None)
def cover_png(book: Book, size: int = 400) -> bytes:
    """A generated cover: a vertical gradient in the book's colour, with big shapes. No text, no real artwork."""
    top, bottom = _hsv(book.hue, 0.65, 0.95), _hsv((book.hue + 40) % 360, 0.8, 0.35)
    seed = int(hashlib.sha256(book.id.encode()).hexdigest()[:8], 16)
    cx, cy, radius = size * (0.3 + (seed % 40) / 100), size * (0.3 + ((seed >> 8) % 30) / 100), size // 5
    rows = bytearray()
    for y in range(size):
        t = y / (size - 1)
        base = tuple(int(top[i] * (1 - t) + bottom[i] * t) for i in range(3))
        row = bytearray([0])  # PNG filter type 0
        for x in range(size):
            inside = (x - cx) ** 2 + (y - cy) ** 2 < radius ** 2
            band = (y // (size // 8)) % 2 == 0 and y > size * 0.7
            if inside:
                row += bytes((250, 245, 220))
            elif band:
                row += bytes(min(255, c + 40) for c in base)
            else:
                row += bytes(base)
        rows += row

    def chunk(kind: bytes, data: bytes) -> bytes:
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    return (
        b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(bytes(rows), 6)) + chunk(b"IEND", b"")
    )

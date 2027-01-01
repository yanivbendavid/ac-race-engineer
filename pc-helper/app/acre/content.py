"""Finds the game and reads names, corner names and AI (ideal) lines."""
import configparser
import json
import os
import re
import struct
import sys
from functools import lru_cache
from pathlib import Path

_ID = re.compile(r"^(?!\.+$)[\w\-. +&()']{1,100}$")


def safe_id(s):
    """Ids come from files and the game; never let one walk out of its folder."""
    return bool(s) and bool(_ID.match(s))


def _steam_roots():
    if sys.platform == "win32":
        import winreg
        for hive, key, val in ((winreg.HKEY_CURRENT_USER, r"Software\Valve\Steam", "SteamPath"),
                               (winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\WOW6432Node\Valve\Steam", "InstallPath")):
            try:
                with winreg.OpenKey(hive, key) as k:
                    yield Path(winreg.QueryValueEx(k, val)[0])
            except OSError:
                pass
    yield Path(r"C:\Program Files (x86)\Steam")


def find_game():
    seen = []
    for root in _steam_roots():
        seen.append(root)
        try:
            vdf = (root / "steamapps" / "libraryfolders.vdf").read_text("utf-8", "replace")
            seen += [Path(p.replace("\\\\", "\\")) for p in re.findall(r'"path"\s+"([^"]+)"', vdf)]
        except OSError:
            pass
    for lib in seen:
        g = lib / "steamapps" / "common" / "assettocorsa"
        if (g / "content" / "tracks").is_dir():
            return g
    return None


def read_json(path):
    raw = Path(path).read_bytes()
    for enc in ("utf-8-sig", "cp1252"):
        try:
            return json.loads(raw.decode(enc), strict=False)
        except (UnicodeDecodeError, ValueError):
            continue
    return None


class AiLine:
    """fast_lane.ai, version 7 (layout from Content Manager's AiSpline.cs)."""

    def __init__(self, path):
        b = Path(path).read_bytes()
        ver, n, _, _ = struct.unpack_from("<4i", b, 0)
        if ver != 7:
            raise ValueError(f"unsupported ideal line version {ver}")
        if n < 20 or 16 + n * 20 + 4 > len(b):
            raise ValueError("ideal line file is damaged")
        self.points = [(x, z) for x, _, z, _, _ in struct.iter_unpack("<4fi", b[16:16 + n * 20])]
        o = 16 + n * 20
        m, = struct.unpack_from("<i", b, o)
        self.left = self.right = None
        if m == n and o + 4 + n * 72 <= len(b):
            ex = list(struct.iter_unpack("<18f", b[o + 4:o + 4 + n * 72]))
            self.left = [e[5] for e in ex]
            self.right = [e[6] for e in ex]


class Content:
    def __init__(self, game):
        self.game = Path(game) if game else None

    def _track_dir(self, track, layout):
        if not self.game or not safe_id(track) or (layout and not safe_id(layout)):
            return None
        d = self.game / "content" / "tracks" / track
        return d / layout if layout else d

    @lru_cache(maxsize=2048)
    def car_name(self, car):
        if self.game and safe_id(car):
            try:
                d = read_json(self.game / "content" / "cars" / car / "ui" / "ui_car.json")
                if d and d.get("name"):
                    return str(d["name"]).strip()
            except OSError:
                pass
        return car.replace("_", " ")

    @lru_cache(maxsize=2048)
    def _track_ui(self, track, layout):
        if self.game and safe_id(track) and (not layout or safe_id(layout)):
            ui = self.game / "content" / "tracks" / track / "ui"
            try:
                return read_json((ui / layout if layout else ui) / "ui_track.json") or {}
            except OSError:
                pass
        return {}

    def track_name(self, track, layout):
        n = self._track_ui(track, layout).get("name")
        return str(n).strip() if n else (track + (" " + layout if layout else "")).replace("_", " ")

    @lru_cache(maxsize=512)
    def track_length(self, track, layout):
        """Metres, or None. ui_track.json holds free text such as '5793 m' or '5,793 km'."""
        m = re.search(r"\d[\d.,]*", str(self._track_ui(track, layout).get("length", "")))
        if m:
            s = m.group().rstrip(".,")
            v = float(re.sub(r"[.,](?=\d{3}$)", "", s).replace(",", ".")) if s.count(".") + s.count(",") < 2 else 0
            if 0 < v < 100:
                v *= 1000
            if 200 < v < 100000:
                return v
        try:
            pts = self.ai_line(track, layout).points
        except (OSError, ValueError):
            return None
        return sum(((a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2) ** .5
                   for a, b in zip(pts, pts[1:] + pts[:1]))

    def car_photo(self, car, skin=""):
        """The game's own picture of the car: the given skin's, else the first skin that has one."""
        if not self.game or not safe_id(car):
            return None
        skins = self.game / "content" / "cars" / car / "skins"
        try:
            names = sorted(d.name for d in skins.iterdir())
        except OSError:
            return None
        for n in ([skin] if skin in names else []) + names:
            p = skins / n / "preview.jpg"
            try:
                if p.stat().st_size <= 8_000_000 and (b := p.read_bytes()).startswith(b"\xff\xd8\xff"):
                    return b
            except OSError:
                continue
        return None

    @lru_cache(maxsize=512)
    def outline(self, track, layout):
        """The track's shape as flat [x, y, x, y, ...] from 0 to 100, or None."""
        p = self.ai_path(track, layout)
        try:
            with open(p, "rb") as f:
                ver, n, _, _ = struct.unpack("<4i", f.read(16))
                raw = f.read(n * 20) if ver == 7 and 20 <= n < 10 ** 6 else b""
        except (OSError, TypeError, struct.error):
            return None
        if not raw or len(raw) < n * 20:
            return None
        pts = [struct.unpack_from("<f4xf", raw, 20 * (i * n // 90)) for i in range(90)]
        lo = [min(c) for c in zip(*pts)]
        size = max(max(c) - a for c, a in zip(zip(*pts), lo))
        return [round((v - a) / size * 100, 1) for q in pts for v, a in zip(q, lo)] if 0 < size < 1e6 else None

    def ai_path(self, track, layout):
        d = self._track_dir(track, layout)
        return d / "ai" / "fast_lane.ai" if d else None

    def ai_line(self, track, layout):
        p = self.ai_path(track, layout)
        if not p or not p.is_file():
            raise FileNotFoundError("this track has no ideal line")
        return AiLine(p)

    def ai_line_count(self):
        if not self.game:
            return 0
        t = self.game / "content" / "tracks"
        return sum(1 for pat in ("*/ai/fast_lane.ai", "*/*/ai/fast_lane.ai") for _ in t.glob(pat))

    def sections(self, track, layout):
        """[(in, out, name)] from data/sections.ini, as fractions of the lap."""
        d = self._track_dir(track, layout)
        if not d:
            return []
        cp = configparser.ConfigParser(strict=False, interpolation=None,
                                       inline_comment_prefixes=(";", "//"))
        try:
            cp.read_string((d / "data" / "sections.ini").read_text("utf-8-sig", "replace"))
        except (OSError, configparser.Error):
            return []
        out = []
        for s in cp.sections():
            try:
                a, b = float(cp[s]["in"]), float(cp[s]["out"])
                name = cp[s]["text"].strip()
            except (KeyError, ValueError):
                continue
            if name and 0 <= a <= 1 and 0 <= b <= 1 and a != b:
                out.append((a, b, name))
        return out

"""Reads the sessions Content Manager keeps in Progress\\Sessions."""
import configparser
import json
import os
from datetime import datetime
from pathlib import Path


def find_sessions_dir():
    base = os.environ.get("LOCALAPPDATA")
    if not base:
        return None
    d = Path(base) / "AcTools Content Manager" / "Progress" / "Sessions"
    return d if d.is_dir() else None


def _ini(text):
    cp = configparser.ConfigParser(strict=False, interpolation=None, allow_no_value=True)
    try:
        cp.read_string(text or "")
    except configparser.Error:
        pass
    return cp


def _when(path):
    try:
        return datetime.strptime(path.stem[:13], "%y%m%d-%H%M%S").timestamp()
    except ValueError:
        return path.stat().st_mtime


def parse(path):
    """One file -> dict, or None when it holds no laps by the player."""
    path = Path(path)
    d = json.loads(path.read_text("utf-8-sig"))
    if not isinstance(d, dict):
        return None
    ini = _ini(d.get("__raceIni"))
    players = d.get("players") or []
    me = 0  # offline, the player is always the first car
    if ini.get("REMOTE", "ACTIVE", fallback="0") == "1":
        name = ini.get("REMOTE", "NAME", fallback=None)
        me = next((i for i, p in enumerate(players) if name and p.get("name") == name), 0)
    if me >= len(players):
        return None
    track = ini.get("RACE", "TRACK", fallback="") or ""
    layout = ini.get("RACE", "CONFIG_TRACK", fallback="") or ""
    if not track:
        track, _, layout = str(d.get("track") or "").partition("-")
    parts = []
    for s in d.get("sessions") or []:
        laps = [{"n": int(l.get("lap", 0)) + 1, "time_ms": int(l.get("time") or 0),
                 "cuts": int(l.get("cuts") or 0),
                 "sectors": [int(x) for x in l.get("sectors") or []], "tyre": l.get("tyre")}
                for l in s.get("laps") or [] if l.get("car") == me]
        laps = [l for l in laps if l["time_ms"] > 0]
        if laps:
            parts.append({"name": s.get("name") or "", "type": s.get("type"), "laps": laps})
    if not parts:
        return None
    return {"id": path.stem, "date": _when(path), "car": players[me].get("car") or "",
            "skin": str(players[me].get("skin") or ""),
            "track": track, "layout": layout, "parts": parts}


class Sessions:
    """Newest first. Files are immutable, so each is parsed once."""

    def __init__(self, directory):
        self.dir = Path(directory) if directory else None
        self.cache = {}
        self.unreadable = 0

    def all(self):
        if not self.dir or not self.dir.is_dir():
            return []
        out, bad, cache = [], 0, {}
        for p in self.dir.glob("*.json"):
            try:
                key = (p.name, p.stat().st_mtime_ns)
                s = self.cache[key] if key in self.cache else parse(p)
            except (OSError, ValueError, TypeError, AttributeError, KeyError):
                bad += 1
                continue
            cache[key] = s
            if s:
                out.append(s)
        self.cache, self.unreadable = cache, bad
        return sorted(out, key=lambda s: -s["date"])


def session_laps(s):
    return [l for p in s["parts"] for l in p["laps"]]


def best_ms(s):
    return min((l["time_ms"] for l in session_laps(s) if not l["cuts"]), default=None)

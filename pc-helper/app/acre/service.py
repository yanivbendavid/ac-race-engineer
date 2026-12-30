"""Everything the phone can ask for, independent of HTTP."""
import threading
import time
from collections import OrderedDict, defaultdict

from . import VERSION, cm
from .analysis import AnalysisError, Grip, Ideal, LapTrace, Line, report
from .shm import SESSION_NAMES

GRIP_LAPS = 5


class NotFound(Exception):
    pass


class Service:
    def __init__(self, store, content, sessions, recorder=None):
        self.store, self.content, self.sessions, self.recorder = store, content, sessions, recorder
        self.lock = threading.Lock()   # one analysis at a time; results are cached
        self.lines, self.ideals, self.reports = {}, {}, OrderedDict()

    # -- names
    def _named(self, d):
        return {**d, "car_name": self.content.car_name(d["car"]),
                "track_name": self.content.track_name(d["track"], d["layout"])}

    def _lap(self, l):
        return {**self._named(l), "session_name": SESSION_NAMES.get(l["session"], "Session")}

    # -- lists
    def status(self):
        live = self.recorder.live if self.recorder else None
        return {"version": VERSION, "game_found": bool(self.content.game),
                "content_manager_found": bool(self.sessions.dir),
                "sessions": len(self.sessions.all()), "unreadable_sessions": self.sessions.unreadable,
                "tracks_with_ideal_line": self.content.ai_line_count(),
                "recorded_laps": len(self.store.laps(limit=100000)),
                "driving": bool(live and live.status == 2)}

    def session_list(self, limit=50, offset=0):
        rows = self.sessions.all()
        return {"total": len(rows), "sessions": [self._summary(s) for s in rows[offset:offset + limit]]}

    def _summary(self, s):
        laps = cm.session_laps(s)
        return self._named({k: s[k] for k in ("id", "date", "car", "track", "layout")}) | {
            "laps": len(laps), "best_ms": cm.best_ms(s)}

    def session(self, sid):
        s = next((s for s in self.sessions.all() if s["id"] == sid), None)
        if not s:
            raise NotFound("No such session.")
        rec = defaultdict(list)
        for l in self.store.laps((s["car"], s["track"], s["layout"]), 5000):
            rec[l["time_ms"]].append(l["id"])

        def take(ms):  # laps with the same time each keep their own recording
            ids = rec.get(ms)
            return None if not ids else ids.pop() if len(ids) > 1 else ids[0]
        parts = [{**p, "laps": [{**l, "recorded_id": take(l["time_ms"])}
                                for l in p["laps"]]} for p in s["parts"]]
        return self._summary(s) | {"parts": parts}

    def laps(self, limit=100):
        return {"laps": [self._lap(l) for l in self.store.laps(limit=limit)]}

    # -- analysis
    def _line(self, track, layout):
        key = (track, layout)
        if key not in self.lines:
            try:
                ai = self.content.ai_line(track, layout)
            except FileNotFoundError:
                raise AnalysisError("This track has no ideal line in the game's files.")
            except (OSError, ValueError) as e:
                raise AnalysisError(f"The ideal line can't be read: {e}.")
            self.lines[key] = Line(ai.points, ai.left, ai.right)
        return self.lines[key]

    def _ideal(self, line, combo):
        top = self.store.quickest(combo, GRIP_LAPS)
        key = (combo, tuple(l["id"] for l in top))
        if key not in self.ideals:
            grip = Grip([self.store.lap_data(l["id"]) for l in top])
            self.ideals = {k: v for k, v in self.ideals.items() if k[0] != combo}
            self.ideals[key] = Ideal(line, grip, top[0]["time_ms"])
        return key[1], self.ideals[key]

    def analyse(self, lap_id, against="ideal"):
        lap = self.store.lap(lap_id)
        if not lap:
            raise NotFound("No such lap.")
        combo = (lap["car"], lap["track"], lap["layout"])
        with self.lock:
            line = self._line(lap["track"], lap["layout"])
            if against == "ideal":
                ids, ideal = self._ideal(line, combo)
            else:
                other = self.store.quickest(combo)[0]
                ids = (other["id"],)
            key = (lap_id, against, ids)
            if key not in self.reports:
                me = LapTrace(line, self.store.lap_data(lap_id), lap["time_ms"])
                if against == "ideal":
                    ref = ideal.trace(line, me.k0)
                    info = {"kind": "ideal", "estimated": True, "from_laps": len(ids),
                            "adjusted_to_best": ideal.adjusted}
                else:
                    ref = LapTrace(line, self.store.lap_data(other["id"]), other["time_ms"])
                    info = {"kind": "best", "estimated": False, "lap_id": other["id"]}
                self.reports[key] = report(line, me, ref, self.content.sections(*combo[1:])) | {
                    "compared_with": info}
                while len(self.reports) > 8:
                    self.reports.popitem(last=False)
            return {"lap": self._lap(lap)} | self.reports[key]

    # -- screens
    def home(self):
        rows = self.sessions.all()
        out = {"last": None, "goal": None, "earlier": [self._summary(s) for s in rows[1:6]]}
        if rows:
            s = rows[0]
            combo = (s["car"], s["track"], s["layout"])
            before = [cm.best_ms(o) for o in rows[1:] if (o["car"], o["track"], o["layout"]) == combo]
            old = min((b for b in before if b), default=None)
            # The lap shown on the screen if it was recorded, else the best one here.
            best = cm.best_ms(s)
            top = ([l for l in self.store.laps(combo, 5000) if l["time_ms"] == best]
                   or self.store.quickest(combo))
            out["last"] = self._summary(s) | {"previous_best_ms": old,
                                              "review_lap_id": top[0]["id"] if top else None}
        g = self.store.goal()
        if g:
            out["goal"] = self._named(g)
        return out

    def set_goal(self, lap_id, corner_index):
        r = self.analyse(lap_id)
        if not 0 <= corner_index < len(r["corners"]):
            raise NotFound("No such corner.")
        c, l = r["corners"][corner_index], r["lap"]
        self.store.set_goal((l["car"], l["track"], l["layout"]), c["name"], c["fix"], c["loss_s"],
                            lap_id, corner_index)
        return self.home()["goal"]

    def stats(self, combo=None, days=None):
        rows = self.sessions.all()
        if days:
            rows = [s for s in rows if s["date"] >= time.time() - days * 86400]
        cars, laps, ms, metres, unknown = defaultdict(float), 0, 0, 0.0, 0
        for s in rows:
            ls = cm.session_laps(s)
            length = self.content.track_length(s["track"], s["layout"])
            laps += len(ls)
            ms += sum(l["time_ms"] for l in ls)
            if length:
                metres += length * len(ls)
                cars[s["car"]] += length * len(ls)
            else:
                unknown += len(ls)
        if combo is None and rows:
            combo = tuple(rows[0][k] for k in ("car", "track", "layout"))
        trend = [{"date": s["date"], "best_ms": cm.best_ms(s)} for s in reversed(rows)
                 if (s["car"], s["track"], s["layout"]) == combo and cm.best_ms(s)][-10:]
        focus = None
        if combo:
            focus = self._named(dict(zip(("car", "track", "layout"), combo))) | {
                "trend": trend, "best_ms": min((t["best_ms"] for t in trend), default=None),
                "ideal_ms": None, "loss_by_kind": None, "analysis_note": None}
            top = self.store.quickest(combo)
            if top:
                try:
                    r = self.analyse(top[0]["id"])
                    loss = defaultdict(float)
                    for c in r["corners"]:
                        if c["loss_s"] > 0 and c["fix_kind"] != "keep":
                            loss[c["fix_kind"]] += c["loss_s"]
                    focus |= {"ideal_ms": r["reference"]["time_ms"],
                              "loss_by_kind": {k: round(v, 3) for k, v in loss.items()}}
                except AnalysisError as e:
                    focus["analysis_note"] = str(e)
            else:
                focus["analysis_note"] = "Drive a full lap here with the helper running."
        return {"laps": laps, "km": round(metres / 1000), "hours": round(ms / 3.6e6, 1),
                "laps_with_unknown_distance": unknown, "focus": focus,
                "cars": [{"car": c, "car_name": self.content.car_name(c), "km": round(m / 1000)}
                         for c, m in sorted(cars.items(), key=lambda t: -t[1])[:10]]}

    def live(self):
        f = self.recorder.live if self.recorder else None
        if not f or f.status != 2:
            return {"driving": False}
        return {"driving": True, "car": f.car, "track": f.track, "layout": f.layout, "lap": f.laps + 1,
                "time_ms": f.t_ms, "last_ms": f.last_ms, "pos": round(f.pos, 4), "x": round(f.x, 1),
                "y": round(f.z, 1), "kmh": round(f.speed * 3.6), "gas": round(f.gas, 2),
                "brake": round(f.brake, 2), "gear": f.gear}

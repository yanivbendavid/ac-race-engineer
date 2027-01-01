"""Everything the phone can ask for, independent of HTTP."""
import json
import threading
import time
from collections import OrderedDict, defaultdict

from . import VERSION, cm
from .analysis import AnalysisError, Grip, Ideal, LapSet, LapTrace, Line, _interp, _median, report
from .shm import SESSION_NAMES

GRIP_LAPS = 5
RECENT_LAPS = 10
PROGRESS_LAPS, PROGRESS_LEAST = 30, 6
SLOW = 1.10   # laps slower than this times the best were not pushed


class NotFound(Exception):
    pass


class Service:
    def __init__(self, store, content, sessions, recorder=None):
        self.store, self.content, self.sessions, self.recorder = store, content, sessions, recorder
        self.lock = threading.Lock()   # one analysis at a time; results are cached
        self.lines, self.ideals, self.reports = {}, {}, OrderedDict()
        self.traces, self.pace, self.progressed = OrderedDict(), None, (None, None)

    # -- names
    def _named(self, d):
        return {**d, "car_name": self.content.car_name(d["car"]),
                "outline": self.content.outline(d["track"], d["layout"]),
                "track_name": self.content.track_name(d["track"], d["layout"])}

    def _lap(self, l):
        out = self._named(l)
        del out["outline"]   # a list of laps would repeat it on every row
        return {**out, "state": json.loads(l["state"]) if l["state"] else None,
                "session_name": SESSION_NAMES.get(l["session"], "Session")}

    def photo(self, car):
        skin = next((s["skin"] for s in self.sessions.all() if s["car"] == car), "")
        raw = self.content.car_photo(car, skin)
        if not raw:
            raise NotFound("The game has no picture of this car.")
        return raw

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

    def laps(self, limit=100, combo=None):
        return {"laps": [self._lap(l) for l in self.store.laps(combo, limit)]}

    def combos(self):
        """Every car and track driven, the latest first."""
        out = {}
        rows = [((s["car"], s["track"], s["layout"]), len(cm.session_laps(s)), s["date"], cm.best_ms(s))
                for s in self.sessions.all()]
        for key, laps, last, best in rows:
            o = out.setdefault(key, {"laps": 0, "recorded": 0, "last": last, "best_ms": None})
            o["laps"] += laps
            o["best_ms"] = min((b for b in (o["best_ms"], best) if b), default=None)
        for r in self.store.combos():
            o = out.setdefault((r["car"], r["track"], r["layout"]),
                               {"laps": 0, "recorded": 0, "last": r["last"] or 0, "best_ms": None})
            o["recorded"] = r["laps"]
            o["laps"] = max(o["laps"], r["laps"])   # recorded laps are usually in a session too
            o["last"] = max(o["last"], r["last"] or 0)
            o["best_ms"] = min((b for b in (o["best_ms"], r["best_ms"]) if b), default=None)
        return {"combos": [self._named(dict(zip(("car", "track", "layout"), k)) | v)
                           for k, v in sorted(out.items(), key=lambda t: -t[1]["last"])]}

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

    def _trace(self, line, lap):
        if lap["id"] not in self.traces:
            self.traces[lap["id"]] = LapTrace(line, self.store.lap_data(lap["id"]), lap["time_ms"])
            while len(self.traces) > 40:
                self.traces.popitem(last=False)
        return self.traces[lap["id"]]

    def _lap_set(self, combo, laps):
        """Leaves out laps that can't be compared; the first one sets the corners."""
        line = self._line(*combo[1:])
        _, ideal = self._ideal(line, combo)
        traces = {}
        for l in laps:
            try:
                traces[l["id"]] = self._trace(line, l)
            except AnalysisError:
                continue
        if not traces:
            raise AnalysisError("None of these laps can be compared with the ideal line.")
        return LapSet(line, ideal, traces, self.content.sections(*combo[1:]))

    def _pushed(self, combo, since=0.0, keep=RECENT_LAPS):
        """(best clean lap, recent clean laps at a proper pace), newest first."""
        top = self.store.quickest(combo)
        if not top or top[0]["cuts"]:
            return None, []
        rows = [l for l in self.store.laps(combo, 200)
                if not l["cuts"] and l["time_ms"] <= top[0]["time_ms"] * SLOW and l["started"] > since]
        return top[0], rows[:keep]

    def _latest(self):
        """The car and track of the latest session, or of the latest lap."""
        src = (self.sessions.all() or self.store.laps(limit=1) or [None])[0]
        return src and (src["car"], src["track"], src["layout"])

    def progress(self, combo=None):
        """How the time in each corner changed from the oldest good laps to the newest."""
        combo = combo or self._latest()
        if not combo:
            return {"focus": None}
        f = self._named(dict(zip(("car", "track", "layout"), combo))) | {"laps": 0, "corners": [], "note": None}
        _, rows = self._pushed(combo, keep=200)
        rows.reverse()
        f["laps"] = len(rows)
        if len(rows) < PROGRESS_LEAST:
            f["note"] = f"Drive {PROGRESS_LEAST} clean laps here with the helper running to see your progress."
            return {"focus": f}
        if len(rows) > PROGRESS_LAPS:   # always the oldest and newest five, and an even spread between
            mid, k = rows[5:-5], PROGRESS_LAPS - 10
            rows = rows[:5] + [mid[i * len(mid) // k] for i in range(k)] + rows[-5:]
        key = (combo, tuple(l["id"] for l in rows))
        with self.lock:
            if self.progressed[0] != key:
                try:
                    s = self._lap_set(combo, rows)
                except AnalysisError as e:
                    return {"focus": f | {"note": str(e)}}
                used = [l for l in rows if l["id"] in s.times]
                if len(used) < PROGRESS_LEAST:
                    return {"focus": f | {"note": "Too few of your laps here can be compared."}}
                self.progressed = (key, self._changes(s, used))
        return {"focus": f | self.progressed[1]}

    @staticmethod
    def _changes(s, used):
        n, corners = min(5, len(used) // 2), []
        for k, name in enumerate(s.names):
            t = [s.times[l["id"]][k] for l in used]
            a, b = _median(t[:n]), _median(t[-n:])
            # Smaller than the usual difference between your laps is not a change.
            spread = max(_median([abs(x - m) for x in g]) for g, m in ((t[:n], a), (t[-n:], b)))
            d = b - a
            corners.append({"corner": name, "corner_index": k, "change_s": round(d, 3),
                            "trend": "same" if abs(d) < max(.03, spread) else "quicker" if d < 0 else "slower",
                            "times_s": [round(x, 3) for x in t], "lap_id": used[-1]["id"]})
        return {"compared": n, "from": used[0]["started"], "to": used[-1]["started"],
                "corners": sorted(corners, key=lambda c: c["change_s"])}

    def coach(self, combo=None):
        """What several laps have in common, and whether the goal worked. Follows the latest session by default."""
        out = {"focus": None, "goal_result": self._goal_result()}
        combo = combo or self._latest()
        if not combo:
            return out
        f = out["focus"] = self._named(dict(zip(("car", "track", "layout"), combo))) | {
            "laps_used": 0, "habits": [], "best_ms": None, "best_corners_ms": None, "note": None}
        best, recent = self._pushed(combo)
        if len(recent) < 3:
            f["note"] = "Drive 3 clean laps here with the helper running to see your habits."
            return out
        try:
            with self.lock:
                quick = [l for l in self.store.quickest(combo, GRIP_LAPS) if not l["cuts"]]
                s = self._lap_set(combo, [best, *quick, *recent])
            used = [l["id"] for l in recent if l["id"] in s.corners]
            if len(used) < 3:
                raise AnalysisError("Too few of your recent laps can be compared.")
            f |= {"laps_used": len(used), "habits": s.habits(used)}
            if best["id"] in s.times:
                f |= {"best_ms": best["time_ms"], "best_corners_ms": round(s.best_corners_s() * 1000)}
        except AnalysisError as e:
            f["note"] = str(e)
        return out

    def _goal_result(self):
        g = self.store.goal()
        old = g and g["lap_id"] and self.store.lap(g["lap_id"])
        if not old:
            return None
        combo = (g["car"], g["track"], g["layout"])
        _, since = self._pushed(combo, g["created"])
        if not since:
            return {"laps": 0, "gain_s": None}
        try:
            with self.lock:
                s = self._lap_set(combo, [old, *since])
        except AnalysisError:
            return None
        times = [s.times[l["id"]] for l in since if l["id"] in s.times]
        k = g["corner_index"]
        if old["id"] not in s.times or not times or k is None or k >= len(s.names) or s.names[k] != g["corner"]:
            return None
        return {"laps": len(times), "gain_s": round(s.times[old["id"]][k] - _median([t[k] for t in times]), 3)}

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
                other = self.store.quickest(combo)[0] if against == "best" else self.store.lap(against)
                if not other:
                    raise NotFound("No such lap.")
                if (other["car"], other["track"], other["layout"]) != combo:
                    raise AnalysisError("Only laps in the same car on the same track can be compared.")
                ids = (other["id"],)
            key = (lap_id, against, ids)
            if key not in self.reports:
                me = self._trace(line, lap)
                if against == "ideal":
                    ref = ideal.trace(line, me.k0)
                    info = {"kind": "ideal", "estimated": True, "from_laps": len(ids),
                            "adjusted_to_best": ideal.adjusted}
                else:
                    ref = self._trace(line, other)
                    info = {"kind": "best" if against == "best" else "lap", "estimated": False, "lap_id": other["id"],
                            "started": other["started"]}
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
                                              "review_lap_id": top[0]["id"] if top else None} | self._form(s, combo)
        g = self.store.goal()
        if g:
            out["goal"] = self._named(g)
        return out

    def _form(self, s, combo):
        laps = cm.session_laps(s)
        clean = [l["time_ms"] for l in laps if not l["cuts"]]
        pushed = [t for t in clean if t <= min(clean) * SLOW]
        return {"clean_laps": len(clean), "typical_ms": round(_median(pushed)) if len(pushed) > 2 else None,
                "fuel_per_lap": self._fuel_per_lap(combo)}

    def _fuel_per_lap(self, combo):
        used = [json.loads(l["state"])["fuel_used"] for l in self.store.laps(combo, 5) if l["state"]]
        used = [u for u in used if u]
        return round(_median(used), 2) if used else None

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
            if top and not trend and not days and not top[0]["cuts"]:
                focus["best_ms"] = top[0]["time_ms"]   # recorded, but not in Content Manager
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

    def _pace(self, combo):
        """The best lap as distance round the track against time."""
        top = self.store.quickest(combo)
        if not top:
            return None
        if self.pace is None or self.pace[0] != top[0]["id"]:
            d, pos, t = self.store.lap_data(top[0]["id"]), [], []
            for p, s in zip(d["pos"], d["t"]):
                # The first samples can still read as the end of the lap before.
                if (not pos and p < .5) or (pos and p > pos[-1]):
                    pos.append(p)
                    t.append(s)
            self.pace = (top[0]["id"], top[0]["time_ms"], pos, t)
        return self.pace

    def live(self):
        f = self.recorder.live if self.recorder else None
        if not f or f.status != 2:
            return {"driving": False}
        combo, gap = (f.car, f.track, f.layout), None
        p, g = self._pace(combo), self.store.goal()
        if p and p[2] and p[2][0] <= f.pos <= p[2][-1] and not f.in_pit:
            gap = round(f.t_ms / 1000 - _interp(p[2], p[3], f.pos), 2)
            if abs(gap) > 60:
                gap = None
        per_lap = self._fuel_per_lap(combo)
        mine = g and (g["car"], g["track"], g["layout"]) == combo
        names = self._named(dict(zip(("car", "track", "layout"), combo)))
        del names["outline"]
        return {"driving": True, "lap": f.laps + 1, "time_ms": f.t_ms, "last_ms": f.last_ms or None,
                "in_pit": f.in_pit, "kmh": round(f.speed * 3.6), "gear": f.gear, "gap_s": gap,
                "best_ms": p[1] if p else None,
                "fuel_laps": round(f.fuel / per_lap, 1) if per_lap else None, "fuel": round(f.fuel, 1) or None,
                "tyre_c": [round(t) for t in f.tyre_c] if any(f.tyre_c) else None,
                "tyre_psi": [round(t, 1) for t in f.tyre_psi] if any(f.tyre_psi) else None,
                "goal": {"corner": g["corner"], "fix": g["fix"]} if mine else None} | names

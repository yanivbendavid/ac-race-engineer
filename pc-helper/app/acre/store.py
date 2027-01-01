"""Recorded laps, goals and paired phones, in one SQLite file."""
import hashlib
import json
import secrets
import sqlite3
import threading
import time

from .recorder import pack, unpack

SCHEMA = """
CREATE TABLE IF NOT EXISTS laps(id INTEGER PRIMARY KEY, car TEXT NOT NULL, track TEXT NOT NULL,
  layout TEXT NOT NULL, session INTEGER, started REAL, time_ms INTEGER NOT NULL,
  cuts INTEGER NOT NULL, samples INTEGER, data BLOB NOT NULL);
CREATE INDEX IF NOT EXISTS laps_combo ON laps(car, track, layout, time_ms);
CREATE TABLE IF NOT EXISTS goals(id INTEGER PRIMARY KEY, created REAL, car TEXT, track TEXT,
  layout TEXT, corner TEXT, fix TEXT, loss_s REAL);
CREATE TABLE IF NOT EXISTS phones(hash TEXT PRIMARY KEY, name TEXT, created REAL);
"""
META = "id, car, track, layout, session, started, time_ms, cuts, samples, state"


class Store:
    def __init__(self, path):
        self.lock = threading.RLock()
        self.db = sqlite3.connect(str(path), check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        with self.lock, self.db:
            self.db.executescript(SCHEMA)
            have = {r["name"] for r in self.db.execute("PRAGMA table_info(goals)")}
            for col in ("lap_id", "corner_index"):  # added in 0.2.0
                if col not in have:
                    self.db.execute(f"ALTER TABLE goals ADD COLUMN {col} INTEGER")

            if not any(r["name"] == "state" for r in self.db.execute("PRAGMA table_info(laps)")):
                self.db.execute("ALTER TABLE laps ADD COLUMN state TEXT")   # added in 0.5.0

    def _q(self, sql, *a):
        with self.lock:
            return [dict(r) for r in self.db.execute(sql, a)]

    def _w(self, sql, *a):
        with self.lock, self.db:
            return self.db.execute(sql, a).lastrowid

    def add_lap(self, lap):
        return self._w("INSERT INTO laps(car,track,layout,session,started,time_ms,cuts,samples,data,state)"
                       " VALUES(?,?,?,?,?,?,?,?,?,?)", lap.car, lap.track, lap.layout, lap.session,
                       lap.started, lap.time_ms, lap.cuts, len(lap), pack(lap.data), json.dumps(lap.state()))

    def laps(self, combo=None, limit=500):
        if combo:
            return self._q(f"SELECT {META} FROM laps WHERE car=? AND track=? AND layout=?"
                           " ORDER BY id DESC LIMIT ?", *combo, limit)
        return self._q(f"SELECT {META} FROM laps ORDER BY id DESC LIMIT ?", limit)

    def combos(self):
        return self._q("SELECT car, track, layout, COUNT(*) laps, MAX(started) last,"
                       " MIN(CASE WHEN cuts=0 THEN time_ms END) best_ms FROM laps GROUP BY car, track, layout")

    def lap(self, lap_id):
        r = self._q(f"SELECT {META} FROM laps WHERE id=?", lap_id)
        return r[0] if r else None

    def lap_blob(self, lap_id):
        r = self._q("SELECT data FROM laps WHERE id=?", lap_id)
        return r[0]["data"] if r else None

    def lap_data(self, lap_id):
        b = self.lap_blob(lap_id)
        return unpack(b) if b else None

    def quickest(self, combo, limit=1):
        """Clean laps first; laps with cuts only when there is nothing else."""
        return self._q(f"SELECT {META} FROM laps WHERE car=? AND track=? AND layout=?"
                       " ORDER BY cuts>0, time_ms LIMIT ?", *combo, limit)

    def delete_lap(self, lap_id):
        self._w("DELETE FROM laps WHERE id=?", lap_id)

    def set_goal(self, combo, corner, fix, loss, lap_id, corner_index):
        return self._w("INSERT INTO goals(created,car,track,layout,corner,fix,loss_s,lap_id,corner_index)"
                       " VALUES(?,?,?,?,?,?,?,?,?)", time.time(), *combo, corner, fix, loss, lap_id, corner_index)

    def goal(self):
        r = self._q("SELECT * FROM goals ORDER BY id DESC LIMIT 1")
        return r[0] if r else None

    @staticmethod
    def _hash(token):
        return hashlib.sha256(token.encode()).hexdigest()

    def add_phone(self, name):
        token = secrets.token_urlsafe(32)
        self._w("INSERT INTO phones VALUES(?,?,?)", self._hash(token), name, time.time())
        return token

    def knows(self, token):
        return bool(self._q("SELECT 1 FROM phones WHERE hash=?", self._hash(token)))

    def phone_count(self):
        return self._q("SELECT COUNT(*) c FROM phones")[0]["c"]

    def forget_phones(self):
        self._w("DELETE FROM phones")

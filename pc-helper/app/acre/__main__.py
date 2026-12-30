"""Run the helper:  python -m acre [run|check|report|forget-phones]"""
import argparse
import json
import os
import sys
import threading
import time
import traceback
from pathlib import Path

from . import VERSION, cm, content, report
from .analysis import AnalysisError
from .recorder import Recorder
from .server import PORT, Pairing, Server, addresses, discovery, make_handler
from .service import Service
from .shm import SharedMemorySource
from .store import Store


def data_dir():
    d = Path(os.environ.get("ACRE_HOME") or
             Path(os.environ.get("LOCALAPPDATA") or Path.home()) / "AC Race Engineer")
    d.mkdir(parents=True, exist_ok=True)
    return d


def settings(d):
    try:
        s = json.loads((d / "settings.json").read_text("utf-8-sig"))
        return s if isinstance(s, dict) else {}
    except FileNotFoundError:
        return {}
    except ValueError:
        print("settings.json isn't valid, so it was ignored.")
        return {}


def lap_text(ms):
    return f"{ms // 60000}:{ms // 1000 % 60:02d}.{ms % 1000:03d}"


def record(source, recorder, stop, log=print):
    while not stop.is_set():
        try:
            f = source.poll()
            if f is not None:
                recorder.feed(f)
            elif not source.connected:
                recorder.live = None
                stop.wait(.5)
        except Exception:
            log(traceback.format_exc())
            stop.wait(1)
        time.sleep(.005)


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace", line_buffering=True)
    ap = argparse.ArgumentParser(prog="acre")
    ap.add_argument("command", nargs="?", default="run", choices=("run", "check", "report", "forget-phones"))
    ap.add_argument("--game", help="Assetto Corsa folder, if it isn't found")
    ap.add_argument("--sessions", help="Content Manager's Progress\\Sessions folder, if it isn't found")
    ap.add_argument("--port", type=int, default=PORT)
    a = ap.parse_args()

    home = data_dir()
    conf = settings(home)
    if a.game or a.sessions:
        conf |= {k: v for k, v in (("game", a.game), ("sessions", a.sessions)) if v}
        (home / "settings.json").write_text(json.dumps(conf, indent=2), "utf-8")
    game = conf.get("game") or content.find_game()
    cont = content.Content(game)
    sess = cm.Sessions(conf.get("sessions") or cm.find_sessions_dir())
    store = Store(home / "laps.db")
    if a.command == "forget-phones":
        store.forget_phones()
        print("All phones were disconnected. Pair again with the code in the helper's window.")
        return 0

    service = Service(store, cont, sess)
    if a.command == "report":
        private = (Path.home(), home, game, sess.dir)
        try:
            try:
                where = report.write(service, Path(__file__).resolve().parents[2], private)
            except OSError:
                where = report.write(service, home, private)
        except AnalysisError as e:
            print(e)
            return 1
        print(f"Saved: {where}\nIt holds your latest laps and the track's ideal line, and no names or folders.")
        return 0
    st = service.status()
    print(f"AC Race Engineer {VERSION}\n")
    print(f"  Assetto Corsa      {game if game and (Path(game) / 'content').is_dir() else 'NOT FOUND. Start once with: helper.bat --game \"D:\\path\\to\\assettocorsa\"'}")
    print(f"  Ideal lines        {st['tracks_with_ideal_line']} track layouts")
    if sess.dir and sess.dir.is_dir():
        extra = f", {st['unreadable_sessions']} unreadable" if st["unreadable_sessions"] else ""
        print(f"  Content Manager    {st['sessions']} sessions with your laps{extra}")
    else:
        print("  Content Manager    sessions NOT FOUND. Start once with: helper.bat --sessions \"path\"")
    print(f"  Recorded laps      {st['recorded_laps']}")
    src = SharedMemorySource()
    if a.command == "check":
        f = src.poll()
        print(f"  Game telemetry     {'connected' if src.connected else 'game not running'}")
        if f:
            print(f"                     {cont.car_name(f.car)} at {cont.track_name(f.track, f.layout)}")
        src.close()
        return 0

    def on_lap(lap):
        store.add_lap(lap)
        print(f"Recorded {lap_text(lap.time_ms)}  {cont.car_name(lap.car)}, "
              f"{cont.track_name(lap.track, lap.layout)}{'  (track limits)' if lap.cuts else ''}")

    rec = Recorder(on_lap, lambda why: print(f"Lap not recorded: {why}."))
    service.recorder = rec
    print()
    pairing = Pairing(lambda code: print(f"Pairing code for your phone: {code[:3]} {code[3:]}"))
    try:
        srv = Server(("0.0.0.0", a.port), make_handler(service, store, pairing))
    except OSError:
        print(f"\nPort {a.port} is in use. The helper may already be running.")
        return 1
    stop = threading.Event()

    def discover():
        try:
            discovery(a.port, stop, log=print)
        except OSError as e:
            print(f"Phones can't find this PC automatically ({e}). Enter its address instead.")
    for target, args in ((record, (src, rec, stop)), (discover, ()), (srv.serve_forever, ())):
        threading.Thread(target=target, args=args, daemon=True).start()
    where = addresses()
    if where:
        port = "" if a.port == PORT else f":{a.port}"
        print(f"Address of this PC:          {' or '.join(x + port for x in where)}")
        print("Phone can't find it? Close this window, run allow-phone.bat, then start helper.bat again.")
    else:
        print("This PC isn't connected to a home network.")
    print("Ready. Leave this window open while you drive. Press Ctrl+C to stop.\n")
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        print("Stopping.")
    stop.set()
    srv.shutdown()
    return 0


if __name__ == "__main__":
    sys.exit(main())

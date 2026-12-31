"""Run the helper:  python -m acre [start|run|check|report|forget-phones]

start opens the icon by the clock (tray) without a window; run stays in this window."""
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
    ap.add_argument("command", nargs="?", default="run", choices=("start", "tray", "run", "check", "report", "forget-phones"))
    ap.add_argument("--game", help="Assetto Corsa folder, if it isn't found")
    ap.add_argument("--sessions", help="Content Manager's Progress\\Sessions folder, if it isn't found")
    ap.add_argument("--quiet", action="store_true", help="with start: no dialog")
    ap.add_argument("--port", type=int, default=PORT)
    a = ap.parse_args()

    home = data_dir()
    if a.command == "start":
        from . import tray
        tray.launch(home / "helper.log")
        return 0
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
        print("All phones were disconnected. Pair again with the code the helper shows.")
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
    if a.command == "tray":
        print(time.strftime(f"\nAC Race Engineer {VERSION}, %Y-%m-%d %H:%M"))
        return run_tray(Helper(service, store, cont, SharedMemorySource(), a.port), home, a.quiet)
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

    print()
    helper = Helper(service, store, cont, src, a.port)
    try:
        helper.start()
    except OSError:
        print(f"\nPort {a.port} is in use. The helper is probably running already, by the clock."
              + ("\nThe folder was saved. Quit the helper there, then start helper.bat again." if a.game or a.sessions else ""))
        return 1
    if helper.where:
        print(f"Address of this PC:          {helper.address}")
        print("Phone can't find it? Close this window, run allow-phone.bat, then start the helper again.")
    else:
        print("This PC isn't connected to a home network.")
    print("Ready. Leave this window open while you drive. Press Ctrl+C to stop.\n")
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        print("Stopping.")
    helper.stop()
    return 0


class Helper:
    """Records laps and answers phones until it is stopped."""

    def __init__(self, service, store, cont, source, port=PORT):
        self.service, self.store, self.cont, self.source, self.port = service, store, cont, source, port
        self.stopping, self.recorded = threading.Event(), 0
        self.recorder = Recorder(self._on_lap, lambda why: print(f"Lap not recorded: {why}."))
        self.pairing = self.server = None

    def _on_lap(self, lap):
        self.store.add_lap(lap)
        self.recorded += 1
        print(f"Recorded {lap_text(lap.time_ms)}  {self.cont.car_name(lap.car)}, "
              f"{self.cont.track_name(lap.track, lap.layout)}{'  (track limits)' if lap.cuts else ''}")

    @property
    def where(self):
        return addresses()

    @property
    def address(self):
        port = "" if self.port == PORT else f":{self.port}"
        return " or ".join(x + port for x in self.where)

    def start(self):
        """Raises OSError when the port is taken."""
        self.pairing = Pairing()
        self.server = Server(("0.0.0.0", self.port), make_handler(self.service, self.store, self.pairing))
        self.pairing.on_change = lambda code: print(f"Pairing code for your phone: {code[:3]} {code[3:]}")
        self.pairing.on_change(self.pairing.code)
        self.service.recorder = self.recorder
        for target, args in ((record, (self.source, self.recorder, self.stopping)), (self._discover, ()),
                             (self.server.serve_forever, ())):
            threading.Thread(target=target, args=args, daemon=True).start()

    def _discover(self):
        try:
            discovery(self.port, self.stopping, log=print)
        except OSError as e:
            print(f"Phones can't find this PC automatically ({e}). Enter its address instead.")

    def stop(self):
        self.stopping.set()
        self.server.shutdown()

    def state(self):
        live = self.recorder.live
        now = "Recording" if live and live.status == 2 else "Ready, waiting for the game"
        return f"{now}. {self.recorded} new {'lap' if self.recorded == 1 else 'laps'}" if self.recorded else now

    def summary(self):
        """What the dialog by the clock says."""
        st, code = self.service.status(), self.pairing.code
        out = [f"Pairing code:  {code[:3]} {code[3:]}",
               f"Address of this PC:  {self.address}" if self.where else "This PC isn't connected to a home network.", "",
               f"{self.state()}.", f"Recorded laps: {st['recorded_laps']}",
               f"Content Manager sessions: {st['sessions'] if st['content_manager_found'] else 'NOT FOUND'}",
               f"Tracks with an ideal line: {st['tracks_with_ideal_line'] if st['game_found'] else 'GAME NOT FOUND'}", ""]
        if not (st["game_found"] and st["content_manager_found"]):
            out += ["README.txt shows how to set the missing folder.", ""]
        return "\n".join(out + ["The helper keeps running by the clock. If you don't see its icon, click the arrow there."])


def run_tray(helper, home, quiet):
    from . import tray
    try:
        helper.start()
    except OSError:
        if not quiet:
            tray.tell("The helper is already running. Look for its icon by the clock, or close its older window first.", True)
        return 1
    icon = tray.Tray(helper.summary, helper.state, Path(__file__).resolve().parents[2], home / "helper.log")
    asked = home / "asked-autostart"
    if not quiet and not asked.exists():
        asked.touch()
        if not tray.autostart() and tray.ask("Start the helper by itself when Windows starts?\n\n"
                                             "You can change this from its icon by the clock."):
            tray.set_autostart(True)
    icon.loop(show=not quiet)
    helper.stop()
    return 0


if __name__ == "__main__":
    sys.exit(main())

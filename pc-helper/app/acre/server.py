"""HTTP for the phone, on the home network only, plus Wi-Fi discovery."""
import gzip
import ipaddress
import json
import secrets
import socket
import threading
import time
import traceback
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlsplit

from . import VERSION
from .analysis import AnalysisError
from .service import NotFound

PORT = 9680
DISCOVERY_PORT = 9681
ASK = b"AC-RACE-ENGINEER?"


class Pairing:
    """A six-digit code, replaced after use and after five wrong tries."""

    def __init__(self, on_change=lambda code: None):
        self.lock, self.on_change = threading.Lock(), on_change
        self.new()

    def new(self):
        self.code, self.tries = f"{secrets.randbelow(10 ** 6):06d}", 0
        self.wait = 0.0
        self.on_change(self.code)

    def check(self, code):
        with self.lock:
            if time.monotonic() < self.wait:
                return False
            if secrets.compare_digest(str(code).encode(), self.code.encode()):
                self.new()
                return True
            self.tries += 1
            if self.tries >= 5:
                self.new()
                self.wait = time.monotonic() + 30
            return False


def is_local(addr):
    ip = ipaddress.ip_address(addr.split("%")[0])
    ip = getattr(ip, "ipv4_mapped", None) or ip
    return ip.is_private or ip.is_loopback or ip.is_link_local


def _int(q, k, default, lo, hi):
    try:
        return min(hi, max(lo, int(q.get(k, [default])[0])))
    except ValueError:
        return default


def _combo(q):
    return (q["car"][0], q["track"][0], q.get("layout", [""])[0]) if "car" in q and "track" in q else None


def make_handler(service, store, pairing, log=print):
    class Handler(BaseHTTPRequestHandler):
        server_version = "ACRaceEngineer"
        sys_version = ""
        protocol_version = "HTTP/1.1"
        timeout = 30

        def log_message(self, *a):
            pass

        def _send(self, code, body):
            raw = json.dumps(body, separators=(",", ":")).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            if len(raw) > 1000 and "gzip" in self.headers.get("Accept-Encoding", ""):
                raw = gzip.compress(raw, 5)
                self.send_header("Content-Encoding", "gzip")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(raw)

        def _photo(self, raw):
            self.send_response(200)
            self.send_header("Content-Type", "image/jpeg")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers()
            self.wfile.write(raw)

        def _body(self):
            try:
                n = int(self.headers.get("Content-Length", 0))
            except ValueError:
                n = -1
            if not 0 <= n <= 10000:
                self.close_connection = True
                raise ValueError
            d = json.loads(self.rfile.read(n) or b"{}")
            if not isinstance(d, dict):
                raise ValueError
            return d

        def _handle(self, method):
            try:
                if not is_local(self.client_address[0]):
                    self.close_connection = True
                    return self._send(403, {"error": "Only devices on your home network can connect."})
                u = urlsplit(self.path)
                body = self._body() if method == "POST" else {}
                q = parse_qs(u.query)
                path = [p for p in u.path.split("/") if p]
                if path[:1] != ["api"]:
                    raise NotFound("Nothing here.")
                path = path[1:]
                if (method, path) == ("GET", ["hello"]):
                    return self._send(200, {"app": "ac-race-engineer", "version": VERSION,
                                            "name": socket.gethostname()})
                if (method, path) == ("POST", ["pair"]):
                    if not pairing.check(body.get("code", "")):
                        return self._send(403, {"error": "That code isn't right. Use the one shown on your PC."})
                    name = str(body.get("name", "Phone"))[:60]
                    log("Paired with a new phone.")
                    return self._send(200, {"token": store.add_phone(name)})
                kind, _, token = self.headers.get("Authorization", "").partition(" ")
                if kind != "Bearer" or not store.knows(token):
                    return self._send(401, {"error": "Pair this phone with your PC first."})
                if (method, path[:-1]) == ("GET", ["photos"]):
                    return self._photo(service.photo(unquote(path[1])))
                self._send(200, self._route(method, path, q, body))
            except NotFound as e:
                self._send(404, {"error": str(e)})
            except AnalysisError as e:
                self._send(422, {"error": str(e)})
            except (ValueError, KeyError, TypeError):
                self._send(400, {"error": "The request isn't valid."})
            except (ConnectionError, TimeoutError):
                self.close_connection = True
            except Exception:
                log(traceback.format_exc())
                self._send(500, {"error": "Something went wrong on the PC. Its log has the details."})

        def _route(self, method, path, q, body):
            match (method, path):
                case ("GET", ["status"]):
                    return service.status()
                case ("GET", ["home"]):
                    return service.home()
                case ("GET", ["sessions"]):
                    return service.session_list(_int(q, "limit", 50, 1, 200), _int(q, "offset", 0, 0, 10 ** 6))
                case ("GET", ["sessions", sid]):
                    return service.session(sid)
                case ("GET", ["laps"]):
                    return service.laps(_int(q, "limit", 100, 1, 500), _combo(q))
                case ("GET", ["combos"]):
                    return service.combos()
                case ("GET", ["laps", lid, "analysis"]) if lid.isdecimal():
                    against = q.get("against", ["ideal"])[0]
                    if against.isdecimal():
                        against = int(against)
                    elif against not in ("ideal", "best"):
                        raise ValueError
                    return service.analyse(int(lid), against)
                case ("GET", ["stats"]):
                    return service.stats(_combo(q), _int(q, "days", 0, 0, 36500))
                case ("GET", ["coach"]):
                    return service.coach(_combo(q))
                case ("GET", ["progress"]):
                    return service.progress(_combo(q))
                case ("GET", ["live"]):
                    return service.live()
                case ("POST", ["goal"]):
                    return service.set_goal(int(body["lap_id"]), int(body["corner"]))
            raise NotFound("Nothing here.")

        def do_GET(self):
            self._handle("GET")

        def do_POST(self):
            self._handle("POST")
    return Handler


def addresses():
    """This PC's home-network addresses, the one with the main route first."""
    found = []
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        try:
            s.connect(("192.0.2.1", 9))  # picks a route; sends nothing
            found.append(s.getsockname()[0])
        except OSError:
            pass
    try:
        found += socket.gethostbyname_ex(socket.gethostname())[2]
    except OSError:
        pass
    return [a for a in dict.fromkeys(found) if is_local(a) and not a.startswith(("127.", "169.254."))]


class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = False  # on Windows this would let two copies share the port


def discovery(http_port, stop, port=DISCOVERY_PORT, bind="0.0.0.0", log=lambda text: None):
    """Answers a phone's broadcast with this PC's name and port."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.bind((bind, port))
        s.settimeout(.5)
        seen = set()
        while not stop.is_set():
            try:
                msg, who = s.recvfrom(256)
            except OSError:      # timeout, or Windows reporting an earlier unreachable reply
                continue
            if msg.strip() == ASK and is_local(who[0]):
                if who[0] not in seen and len(seen) < 100:
                    seen.add(who[0])
                    log(f"A phone at {who[0]} is looking for this PC.")
                try:
                    s.sendto(json.dumps({"app": "ac-race-engineer", "name": socket.gethostname(),
                                         "port": http_port, "version": VERSION}).encode(), who)
                except OSError:
                    pass

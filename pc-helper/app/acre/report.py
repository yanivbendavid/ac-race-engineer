"""One file with recent laps, for checking the analysis against the real game."""
import base64
import json
import platform
import zipfile
from pathlib import Path

from . import VERSION
from .analysis import AnalysisError
from .recorder import COLUMNS

LAPS = 6


def build(service, private=()):
    """Plain data only: no driver names, paired phones or folders."""
    store = service.store
    newest = store.laps(limit=1)
    if not newest:
        raise AnalysisError("No laps are recorded yet. Drive a full lap with the helper running first.")
    combo = tuple(newest[0][k] for k in ("car", "track", "layout"))
    rows = {l["id"]: l for l in store.laps(combo, LAPS) + store.quickest(combo)}
    out = {"version": VERSION, "system": platform.system(), "release": platform.release(),
           "car": combo[0], "track": combo[1], "layout": combo[2], "columns": COLUMNS,
           "laps": [{k: l[k] for k in ("id", "session", "time_ms", "cuts", "samples", "state")}
                    | {"data": base64.b64encode(store.lap_blob(l["id"])).decode()} for l in rows.values()]}
    try:
        ai = service.content.ai_line(*combo[1:])
        out["ideal_line"] = {k: [[round(v, 3) for v in p] if isinstance(p, tuple) else round(p, 3) for p in a]
                             if (a := getattr(ai, k)) else None for k in ("points", "left", "right")}
        out["sections"] = service.content.sections(*combo[1:])
    except (OSError, ValueError) as e:
        out["ideal_line_error"] = type(e).__name__
    try:
        r = service.analyse(newest[0]["id"])
        out["analysis"] = {k: r[k] for k in ("gap_s", "sectors", "corners", "compared_with")} | {
            "ideal_ms": r["reference"]["time_ms"]}
    except AnalysisError as e:
        out["analysis_error"] = str(e)
    return scrub(json.dumps(out), private)


def scrub(text, private):
    """Error messages can quote a folder, with its backslashes doubled or not."""
    paths = {str(p) for p in private if p}
    for p in sorted(paths | {repr(p)[1:-1] for p in paths}, key=len, reverse=True):
        text = text.replace(json.dumps(p)[1:-1], "(folder)")
    return text


def write(service, folder, private=()):
    text = build(service, private)
    path = Path(folder) / "AC Race Engineer report.zip"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("report.json", text)
    return path

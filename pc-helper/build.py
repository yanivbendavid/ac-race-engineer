"""Makes the Windows zip:  python build.py python-3.13.x-embed-amd64.zip out.zip"""
import sys
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parent
top = "AC Race Engineer/"
with zipfile.ZipFile(sys.argv[1]) as py, zipfile.ZipFile(sys.argv[2], "w", zipfile.ZIP_DEFLATED) as out:
    for i in py.infolist():
        data = py.read(i)
        if i.filename.endswith("._pth"):
            data = data.rstrip() + b"\r\n..\\app\r\n"
        out.writestr(top + "python/" + i.filename, data)
    for f in sorted(p for p in (root / "app").rglob("*") if p.suffix in (".py", ".ico")):
        out.write(f, top + f.relative_to(root).as_posix())
    for bat in ("helper.bat", "allow-phone.bat", "make-report.bat"):
        out.write(root / bat, top + bat)
    out.writestr(top + "README.txt", (root / "README.txt").read_text().replace("\n", "\r\n"))

"""The icon by the Windows clock, made with the Windows API directly. Windows only."""
import ctypes
import os
import subprocess
import sys
import winreg
from ctypes import wintypes as w
from pathlib import Path

NAME = "AC Race Engineer"
RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"
LRESULT = ctypes.c_ssize_t
WNDPROC = ctypes.WINFUNCTYPE(LRESULT, w.HWND, w.UINT, w.WPARAM, w.LPARAM)
WM_DESTROY, WM_CLOSE, WM_COMMAND, WM_ICON = 0x2, 0x10, 0x111, 0x8001
SHOW, FIREWALL, AUTOSTART, LOG, QUIT = 1, 2, 3, 4, 5

user, shell, kernel = (ctypes.WinDLL(n, use_last_error=True) for n in ("user32", "shell32", "kernel32"))


class WNDCLASS(ctypes.Structure):
    _fields_ = [("style", w.UINT), ("proc", WNDPROC), ("cls_extra", ctypes.c_int), ("wnd_extra", ctypes.c_int),
                ("instance", w.HINSTANCE), ("icon", w.HICON), ("cursor", w.HANDLE), ("brush", w.HBRUSH),
                ("menu", w.LPCWSTR), ("name", w.LPCWSTR)]


class NOTIFYICONDATA(ctypes.Structure):
    _fields_ = [("size", w.DWORD), ("hwnd", w.HWND), ("id", w.UINT), ("flags", w.UINT), ("message", w.UINT),
                ("icon", w.HICON), ("tip", w.WCHAR * 128), ("state", w.DWORD), ("state_mask", w.DWORD),
                ("info", w.WCHAR * 256), ("version", w.UINT), ("title", w.WCHAR * 64), ("info_flags", w.DWORD),
                ("guid", ctypes.c_byte * 16), ("balloon_icon", w.HICON)]


def _api(dll, name, result, *args):
    f = getattr(dll, name)
    f.restype, f.argtypes = result, args
    return f


DefWindowProc = _api(user, "DefWindowProcW", LRESULT, w.HWND, w.UINT, w.WPARAM, w.LPARAM)
RegisterClass = _api(user, "RegisterClassW", w.ATOM, ctypes.POINTER(WNDCLASS))
CreateWindow = _api(user, "CreateWindowExW", w.HWND, w.DWORD, w.LPCWSTR, w.LPCWSTR, w.DWORD, ctypes.c_int, ctypes.c_int,
                    ctypes.c_int, ctypes.c_int, w.HWND, w.HMENU, w.HINSTANCE, w.LPVOID)
DestroyWindow = _api(user, "DestroyWindow", w.BOOL, w.HWND)
RegisterWindowMessage = _api(user, "RegisterWindowMessageW", w.UINT, w.LPCWSTR)
GetMessage = _api(user, "GetMessageW", ctypes.c_int, ctypes.POINTER(w.MSG), w.HWND, w.UINT, w.UINT)
TranslateMessage = _api(user, "TranslateMessage", w.BOOL, ctypes.POINTER(w.MSG))
DispatchMessage = _api(user, "DispatchMessageW", LRESULT, ctypes.POINTER(w.MSG))
PostMessage = _api(user, "PostMessageW", w.BOOL, w.HWND, w.UINT, w.WPARAM, w.LPARAM)
PostQuitMessage = _api(user, "PostQuitMessage", None, ctypes.c_int)
LoadImage = _api(user, "LoadImageW", w.HANDLE, w.HINSTANCE, w.LPCWSTR, w.UINT, ctypes.c_int, ctypes.c_int, w.UINT)
GetSystemMetrics = _api(user, "GetSystemMetrics", ctypes.c_int, ctypes.c_int)
CreatePopupMenu = _api(user, "CreatePopupMenu", w.HMENU)
AppendMenu = _api(user, "AppendMenuW", w.BOOL, w.HMENU, w.UINT, ctypes.c_size_t, w.LPCWSTR)
SetMenuDefaultItem = _api(user, "SetMenuDefaultItem", w.BOOL, w.HMENU, w.UINT, w.UINT)
TrackPopupMenu = _api(user, "TrackPopupMenu", w.BOOL, w.HMENU, w.UINT, ctypes.c_int, ctypes.c_int, ctypes.c_int, w.HWND, w.LPVOID)
DestroyMenu = _api(user, "DestroyMenu", w.BOOL, w.HMENU)
GetCursorPos = _api(user, "GetCursorPos", w.BOOL, ctypes.POINTER(w.POINT))
SetForegroundWindow = _api(user, "SetForegroundWindow", w.BOOL, w.HWND)
MessageBox = _api(user, "MessageBoxW", ctypes.c_int, w.HWND, w.LPCWSTR, w.LPCWSTR, w.UINT)
NotifyIcon = _api(shell, "Shell_NotifyIconW", w.BOOL, w.DWORD, ctypes.POINTER(NOTIFYICONDATA))
GetModuleHandle = _api(kernel, "GetModuleHandleW", w.HMODULE, w.LPCWSTR)


def tell(text, warning=False):
    MessageBox(None, text, NAME, (0x30 if warning else 0x40) | 0x10000)   # MB_SETFOREGROUND


def ask(text):
    return MessageBox(None, text, NAME, 0x4 | 0x20 | 0x10000) == 6


def launch(log):
    """Starts the helper again without a window.

    It stays python.exe, not pythonw.exe, so Windows Firewall sees the program it already knows."""
    exe = Path(sys.executable).with_name("python.exe")
    if log.exists() and log.stat().st_size > 1_000_000:
        log.write_text("")
    with log.open("a", encoding="utf-8") as out:
        subprocess.Popen([str(exe), "-u", "-m", "acre", "tray", *sys.argv[2:]], stdin=subprocess.DEVNULL, stdout=out,
                         stderr=out, creationflags=subprocess.CREATE_NO_WINDOW, env=os.environ | {"PYTHONIOENCODING": "utf-8"})


def _start_command():
    return f'"{Path(sys.executable).with_name("pythonw.exe")}" -m acre start --quiet'


def autostart():
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY) as k:
            return winreg.QueryValueEx(k, NAME)[0]
    except OSError:
        return None


def set_autostart(on):
    with winreg.CreateKey(winreg.HKEY_CURRENT_USER, RUN_KEY) as k:
        if on:
            winreg.SetValueEx(k, NAME, 0, winreg.REG_SZ, _start_command())
        elif autostart():
            winreg.DeleteValue(k, NAME)


class Tray:
    def __init__(self, summary, state, folder, log):
        """summary() is the text of the main dialog, state() one short line for the menu."""
        self.summary, self.state, self.folder, self.log = summary, state, folder, log
        self.open = False
        if autostart() and autostart() != _start_command():
            set_autostart(True)   # the folder was moved
        self.proc = WNDPROC(self._message)   # kept, or Python would free it
        self.restarted = RegisterWindowMessage("TaskbarCreated")
        here = GetModuleHandle(None)
        RegisterClass(ctypes.byref(WNDCLASS(proc=self.proc, instance=here, name="ACRaceEngineer")))
        self.hwnd = CreateWindow(0, "ACRaceEngineer", NAME, 0, 0, 0, 0, 0, None, None, here, None)
        if not self.hwnd:
            raise ctypes.WinError(ctypes.get_last_error())
        icon = LoadImage(None, str(Path(__file__).with_name("icon.ico")), 1, GetSystemMetrics(49), GetSystemMetrics(50), 0x10)
        self.data = NOTIFYICONDATA(ctypes.sizeof(NOTIFYICONDATA), self.hwnd, 1, 7, WM_ICON, icon, NAME)
        self._add()

    def _add(self):
        self.shown = bool(NotifyIcon(0, ctypes.byref(self.data)))

    def loop(self, show):
        if show:
            PostMessage(self.hwnd, WM_COMMAND, SHOW, 0)
        m = w.MSG()
        while GetMessage(ctypes.byref(m), None, 0, 0) > 0:
            TranslateMessage(ctypes.byref(m))
            DispatchMessage(ctypes.byref(m))

    def _message(self, hwnd, msg, wp, lp):
        if msg == WM_ICON and lp in (0x202, 0x205):   # left or right button released
            self._run(SHOW) if lp == 0x202 else self._menu()
        elif msg == WM_COMMAND:
            self._run(wp & 0xFFFF)
        elif msg == self.restarted:
            self._add()
        elif msg == WM_DESTROY:
            NotifyIcon(2, ctypes.byref(self.data))
            PostQuitMessage(0)
        else:
            return DefWindowProc(hwnd, msg, wp, lp)
        return 0

    def _menu(self):
        m, at = CreatePopupMenu(), w.POINT()
        AppendMenu(m, 0x3, 0, self.state())   # greyed: only says what is going on
        AppendMenu(m, 0x800, 0, None)
        AppendMenu(m, 0, SHOW, "Show pairing code")
        AppendMenu(m, 0, FIREWALL, "Let phones through the firewall")
        AppendMenu(m, 0x8 if autostart() else 0, AUTOSTART, "Start with Windows")
        AppendMenu(m, 0, LOG, "Open log")
        AppendMenu(m, 0x800, 0, None)
        AppendMenu(m, 0, QUIT, "Quit")
        SetMenuDefaultItem(m, SHOW, 0)
        GetCursorPos(ctypes.byref(at))
        SetForegroundWindow(self.hwnd)   # or the menu stays open when clicking elsewhere
        TrackPopupMenu(m, 0x2, at.x, at.y, 0, self.hwnd, None)
        PostMessage(self.hwnd, 0, 0, 0)
        DestroyMenu(m)

    def _run(self, what):
        try:
            if what == SHOW and not self.open:
                self.open = True
                try:
                    tell(self.summary())
                finally:
                    self.open = False
            elif what == FIREWALL:
                os.startfile(self.folder / "allow-phone.bat")
            elif what == AUTOSTART:
                set_autostart(not autostart())
            elif what == LOG:
                os.startfile(self.log)
            elif what == QUIT:
                DestroyWindow(self.hwnd)
        except OSError as e:
            tell(f"That didn't work: {e}", True)

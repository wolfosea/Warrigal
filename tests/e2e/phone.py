"""Drive the app on an emulator through adb, by the words on screen."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "io.github.wolfosea.columbagroups"
OUT = Path("e2e-out")
OUT.mkdir(exist_ok=True)
shots = 0


def adb(*args, check=False, binary=False):
    result = subprocess.run(["adb", *args], capture_output=True, timeout=120)
    if check and result.returncode:
        raise RuntimeError(result.stderr.decode(errors="replace"))
    return result.stdout if binary else result.stdout.decode(errors="replace")


def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    raw = adb("shell", "cat", "/sdcard/ui.xml")
    try:
        root = ET.fromstring(raw[raw.index("<?xml"):])
    except (ValueError, ET.ParseError):
        return []
    found = []
    for node in root.iter("node"):
        label = node.get("text") or node.get("content-desc") or ""
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        found.append(
            {
                "label": label,
                "class": node.get("class"),
                "x": (x1 + x2) // 2,
                "y": (y1 + y2) // 2,
                "enabled": node.get("enabled") == "true",
            }
        )
    return found


def labels():
    return [n["label"] for n in nodes() if n["label"]]


def shot(name):
    global shots
    shots += 1
    (OUT / f"{shots:02d}-{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))
    print(f"[screen {shots:02d} {name}] {labels()}", flush=True)


def find(pattern):
    for node in nodes():
        if re.fullmatch(pattern, node["label"], re.I | re.S):
            return node
    return None


def wait(pattern, seconds=30):
    end = time.time() + seconds
    while time.time() < end:
        node = find(pattern)
        if node:
            return node
        time.sleep(1)
    return None


def tap(pattern, seconds=30, required=True):
    node = wait(pattern, seconds)
    if node is None:
        if required:
            shot("missing")
            for n in nodes():
                print("  node", n["class"].split(".")[-1], repr(n["label"]), n["x"], n["y"], flush=True)
            raise AssertionError(f"nothing on screen matches {pattern!r}")
        return False
    adb("shell", "input", "tap", str(node["x"]), str(node["y"]))
    time.sleep(1.5)
    return True


def tap_field(index):
    fields = [n for n in nodes() if n["class"] == "android.widget.EditText"]
    node = fields[index]
    adb("shell", "input", "tap", str(node["x"]), str(node["y"]))
    time.sleep(1)


def type_text(text):
    adb("shell", "input", "text", text.replace(" ", "%s"))
    time.sleep(1)


def back():
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(1.5)


def swipe_up():
    adb("shell", "input", "swipe", "500", "1600", "500", "600", "300")
    time.sleep(1)


def crashes():
    log = adb("logcat", "-d", "-b", "crash")
    return log if PACKAGE in log else ""

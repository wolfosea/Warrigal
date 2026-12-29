"""Group chat and team setup between the app on an emulator and a test contact."""
import glob
import secrets
import sys
import time
import traceback

import phone
from peer import GROUP, TEAM, Peer

results = []


def step(name, action):
    print(f"=== {name}", flush=True)
    try:
        action()
        results.append(("PASS", name))
    except Exception:
        results.append(("FAIL", name))
        traceback.print_exc()
        phone.shot("failed")
        raise


def has(pattern, seconds=60):
    if not phone.wait(pattern, seconds):
        raise AssertionError(f"screen never showed {pattern!r}")


def install():
    apk = sorted(glob.glob("apk/**/*x86_64*.apk", recursive=True))[0]
    phone.adb("install", "-g", apk, check=True)
    phone.adb("shell", "monkey", "-p", phone.PACKAGE, "-c", "android.intent.category.LAUNCHER", "1")
    has("Skip", 90)
    # The first tap can land before the slow virtual phone is ready for it.
    for _ in range(6):
        phone.tap("Skip", 5, required=False)
        if phone.wait("Individual", 10):
            break
    phone.tap("Individual", 30)
    has("Chats", 30)


def connect(peer):
    phone.tap("Settings")
    phone.tap("Network")
    phone.tap("Manage Interfaces")
    phone.tap("Add Interface")
    phone.tap("TCP Client")
    phone.tap("Custom")
    phone.tap("Next")
    phone.shot("tcpform")
    fields = [n for n in phone.nodes() if n["class"] == "android.widget.EditText"]
    for index, node in enumerate(fields):
        print(f"field {index}: {node['label']!r}", flush=True)
    # Host then port are the first two boxes after the name, whatever their order on screen.
    for wanted, value in ((".*Host.*|.*Server.*address.*", "10.0.2.2"), (".*Port.*", "4242")):
        phone.tap(wanted)
        phone.adb("shell", "input", "keyevent", "KEYCODE_MOVE_END")
        for _ in range(30):
            phone.adb("shell", "input", "keyevent", "KEYCODE_DEL")
        phone.type_text(value)
    phone.back()
    phone.shot("tcpfilled")
    for label in ["Next", "Save.*", "Add", "Done", "Finish"]:
        phone.tap(label, 3, required=False)
    phone.shot("saved")
    phone.tap("Apply.*", 10, required=False)
    time.sleep(30)
    phone.shot("applied")
    end = time.time() + 120
    while peer.app is None and time.time() < end:
        peer.announce()
        go_to("Contacts")
        phone.tap("Announce now", 10, required=False)
        time.sleep(10)
    assert peer.app, "the app never announced itself to the test contact"
    peer.announce()


def go_to(tab):
    """Back out of whatever is open until the bottom bar is showing, then open a tab."""
    for _ in range(5):
        if phone.find(tab) and phone.find("Settings"):
            break
        phone.back()
    phone.tap(tab)


def add_contact(peer):
    phone.adb(
        "shell", "am", "start", "-a", "android.intent.action.VIEW",
        "-d", f"lxma://{peer.hex}:{peer.public_key}", phone.PACKAGE,
    )
    time.sleep(5)
    phone.shot("contactlink")
    has(r"Add Contact\?")
    # The screen behind the question has the same words, so take the lowest one: the dialog's button.
    button = [n for n in phone.nodes() if n["label"] == "Add Contact"][-1]
    phone.adb("shell", "input", "tap", str(button["x"]), str(button["y"]))
    time.sleep(3)
    assert not phone.find(r"Add Contact\?"), "the contact question never closed"
    phone.shot("contacts")


def create_group(peer):
    go_to("Chats")
    phone.tap("Groups")
    phone.tap("New group")
    phone.tap("Group name")
    phone.type_text("Family")
    phone.tap("Tester.*")
    phone.tap("Create")
    roster = peer.expect("the invitation", lambda e: e["type"] == GROUP and e["data"]["k"] == "roster")
    assert roster["verified"], "invitation signature did not verify"
    assert peer.hex in [m[0] for m in roster["data"]["mem"]]
    peer.group = roster["data"]["g"]
    phone.shot("created")


def exchange(peer):
    group = peer.group
    peer.send("[joined]", GROUP, {"k": "join", "g": group, "r": 1})
    peer.send("hello from tester", GROUP, {"k": "msg", "g": group, "m": secrets.token_hex(16), "r": 1})
    has("hello from tester")
    phone.shot("incoming")
    phone.tap("Message")
    phone.type_text("hello from app")
    phone.tap("Send")
    message = peer.expect("the app's group message", lambda e: e["content"] == "hello from app")
    assert message["type"] == GROUP and message["data"]["k"] == "msg" and message["data"]["g"] == group
    assert message["verified"]
    has(".*1 of 1.*")
    phone.shot("delivered")
    phone.back()


def invited(peer):
    group = secrets.token_hex(16)
    members = [[peer.hex, "Tester", peer.public_key], [peer.app, "App", ""]]
    go_to("Chats")
    peer.send("[invite]", GROUP, {"k": "roster", "g": group, "n": "Campers", "r": 1, "mem": members})
    phone.tap("Campers", 60)
    has("Join group")
    phone.shot("invitation")
    phone.tap("Join group")
    peer.expect("the join", lambda e: e["type"] == GROUP and e["data"]["k"] == "join" and e["data"]["g"] == group)
    peer.send("welcome camper", GROUP, {"k": "msg", "g": group, "m": secrets.token_hex(16), "r": 1})
    has("welcome camper")
    phone.shot("joined")
    phone.back()


def team_member(peer):
    go_to("Chats")
    phone.tap("Team")
    phone.tap("Join a team as a member")
    phone.tap("Admin's address")
    phone.type_text(peer.hex)
    phone.back()
    phone.tap("Join", 10)
    peer.expect("the join request", lambda e: e["type"] == TEAM and e["data"]["k"] == "enrol")
    phone.tap("OK", 10, required=False)
    sequence = int(time.time() * 1000)
    peer.send("[settings]", TEAM, {"k": "config", "seq": sequence, "announceHours": 2, "blockUnknown": False})
    peer.expect(
        "the settings acknowledgement",
        lambda e: e["type"] == TEAM and e["data"]["k"] == "ack" and e["data"]["seq"] == sequence,
    )
    go_to("Settings")
    has("This phone is managed.*")
    has("Colours and theme")
    assert not phone.find("Network"), "a team member can still see network settings"
    phone.shot("member")


def main():
    peer = Peer()
    step("install, start and choose Individual", install)
    step("connect to the test server", lambda: connect(peer))
    step("add the test contact", lambda: add_contact(peer))
    step("create a group and invite", lambda: create_group(peer))
    step("send and receive in the group", lambda: exchange(peer))
    step("accept an invitation", lambda: invited(peer))
    step("become a team member and apply settings", lambda: team_member(peer))


if __name__ == "__main__":
    code = 0
    try:
        main()
    except Exception:
        code = 1
    for outcome, name in results:
        print(f"RESULT {outcome}: {name}", flush=True)
    (phone.OUT / "logcat.txt").write_text(phone.adb("logcat", "-d")[-800_000:])
    if phone.crashes():
        print(phone.crashes(), flush=True)
        code = 1
    sys.exit(code)

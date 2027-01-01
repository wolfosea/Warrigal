"""Group chat and team setup between the app on an emulator and a test contact."""
import glob
import hashlib
import json
import os
import re
import secrets
import struct
import sys
import time
import traceback
import zlib

import phone
from hub import Guest, Hub
from peer import GROUP, TEAM, Peer

results = []


def step(name, action, needed=False):
    # E2E_ONLY runs just the needed steps and those whose name starts with it, for a quick look at one area.
    only = os.environ.get("E2E_ONLY")
    if only and not needed and not name.startswith(only):
        return
    print(f"=== {name}", flush=True)
    try:
        action()
        results.append(("PASS", name))
    except Exception:
        results.append(("FAIL", name))
        traceback.print_exc()
        phone.shot("failed")
        if needed:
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
    has("Individual", 30)
    phone.shot("chooser")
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


def tour():
    """Pictures of the screens, for checking the look."""
    def open_page(name):
        go_to("Settings")
        # A page left open stays open when the tab is tapped again.
        for _ in range(3):
            if phone.find("Identity") and phone.find("Privacy"):
                break
            phone.back()
        for _ in range(6):
            if phone.find(name):
                break
            phone.swipe_up()
        phone.tap(name)

    def chats(suffix):
        go_to("Chats")
        time.sleep(1)
        phone.shot("screen-chats" + suffix)
        phone.tap("Family")
        time.sleep(1)
        phone.shot("screen-talk" + suffix)
        phone.back()

    chats("-spinifex")
    go_to("Map")
    time.sleep(25)
    phone.shot("screen-map")
    go_to("Settings")
    phone.shot("screen-settings")
    open_page("About")
    phone.shot("screen-about")
    phone.back()
    open_page("Theme")
    phone.shot("screen-themepage")
    phone.tap("Theme")
    phone.shot("screen-themechoice")
    phone.back()
    for theme in ("Coastal", "Bush", "Desert", "Black and white", "Meeting Place", "Columba"):
        open_page("Theme")
        phone.tap("Theme")
        phone.tap(theme)
        time.sleep(2)
        phone.back()
        chats("-" + re.sub("[^a-z]", "", theme.lower()))
    open_page("Theme")
    phone.tap("Theme")
    phone.tap("Spinifex.*")
    phone.back()
    # The next step starts in the group's conversation, as create_group leaves it.
    go_to("Chats")
    phone.tap("Family")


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
    peer.announce()  # so the new contact is listed by name rather than by address
    time.sleep(5)
    go_to("Chats")
    phone.tap("New group")
    phone.tap("Group name")
    phone.type_text("Family")
    phone.tap("Alex.*")
    phone.shot("newgroup")
    phone.tap("Next")
    phone.shot("grouprelay")
    phone.tap("Create")
    roster = peer.expect("the invitation", lambda e: e["type"] == GROUP and e["data"]["k"] == "roster")
    assert roster["verified"], "invitation signature did not verify"
    assert peer.hex in [m[0] for m in roster["data"]["mem"]]
    peer.group = roster["data"]["g"]
    phone.shot("created")


def exchange(peer):
    group = peer.group
    peer.send("[joined]", GROUP, {"k": "join", "g": group, "r": 1})
    peer.send("Camping this Saturday", GROUP, {"k": "msg", "g": group, "m": secrets.token_hex(16), "r": 1})
    has("Camping this Saturday")
    phone.shot("incoming")
    phone.tap("Message")
    phone.type_text("Yes, leaving at 8")
    phone.tap("Send")
    message = peer.expect("the app's group message", lambda e: e["content"] == "Yes, leaving at 8")
    peer.app_message = message["data"]["m"]
    assert message["type"] == GROUP and message["data"]["k"] == "msg" and message["data"]["g"] == group
    assert message["verified"]
    has(".*1 of 1.*")
    phone.shot("delivered")
    # The first text may open a link. Once that has worked, one packet is enough.
    peer.mark()
    phone.tap("Message")
    phone.type_text("See you there")
    phone.tap("Send")
    short = peer.expect("a second group message", lambda e: e["content"] == "See you there")
    assert short["single_packet"], "a short group text should arrive as one packet"
    phone.back()


def invited(peer):
    group = secrets.token_hex(16)
    members = [[peer.hex, "Alex", peer.public_key], [peer.app, "App", ""]]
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
    phone.shot("team")
    phone.tap("Join a team as a member")
    phone.tap("Admin's address")
    phone.type_text(peer.hex)
    phone.back()
    phone.shot("jointeam")
    phone.tap("Join", 10)
    peer.expect("the join request", lambda e: e["type"] == TEAM and e["data"]["k"] == "enrol")
    phone.tap("OK", 10, required=False)
    sequence = int(time.time() * 1000)
    peer.send("[settings]", TEAM, {"k": "config", "seq": sequence, "announceHours": 2, "blockUnknown": False, "share": True})
    peer.expect(
        "the settings acknowledgement",
        lambda e: e["type"] == TEAM and e["data"]["k"] == "ack" and e["data"]["seq"] == sequence,
    )
    control_member(peer)
    go_to("Settings")
    has("This phone is managed.*")
    has("Colours and theme")
    assert not phone.find("Network"), "a team member can still see network settings"
    phone.shot("member")


def control_member(peer):
    """The admin's side is played by the test contact: read, change, and be refused."""

    def report(sequence_wanted, what):
        return peer.expect(
            what,
            lambda e: e["type"] == TEAM and e["data"]["k"] == "state" and e["data"]["seq"] == sequence_wanted,
            150,
        )["data"]

    applied = int(time.time() * 1000)
    peer.mark()
    peer.send("[ask]", TEAM, {"k": "config", "seq": applied, "announceHours": 2})
    report(applied, "the report after settings")
    peer.mark()
    peer.send("[ask]", TEAM, {"k": "ask", "seq": applied + 1})
    before = report(applied, "the phone's settings when asked")
    assert before["set"]["announce_hours"] == "2", before["set"]
    assert any(i["type"] == "TCPClient" and i["on"] for i in before["ifs"]), before["ifs"]

    peer.mark()
    add = {"op": "add", "type": "TCPClient", "name": "Backup server", "on": False,
           "v": {"target_host": "10.0.2.2", "target_port": "4999", "passphrase": "not-reported"}}
    peer.send("[change]", TEAM, {"k": "control", "seq": applied + 2, "ifs": [add], "set": {"announce_hours": "4"}})
    after = report(applied + 2, "the report after adding an interface")
    assert "err" not in after, after["err"]
    assert after["set"]["announce_hours"] == "4", after["set"]
    added = [i for i in after["ifs"] if i["name"] == "Backup server"]
    assert added and not added[0]["on"] and added[0]["secrets"] == ["passphrase"], after["ifs"]
    assert "not-reported" not in json.dumps(after), "a passphrase was sent back"

    peer.mark()
    off = [{"op": "edit", "id": i["id"], "on": False, "v": {}} for i in after["ifs"]]
    peer.send("[cut off]", TEAM, {"k": "control", "seq": applied + 3, "ifs": off, "set": {}})
    refused = report(applied + 3, "the refusal to switch everything off")
    assert "switched on" in refused.get("err", ""), refused
    assert any(i["on"] for i in refused["ifs"]), refused["ifs"]

    peer.mark()
    drop = [{"op": "remove", "id": added[0]["id"]}]
    peer.send("[change]", TEAM, {"k": "control", "seq": applied + 4, "ifs": drop, "set": {}})
    gone = report(applied + 4, "the report after removing an interface")
    assert "err" not in gone and not any(i["name"] == "Backup server" for i in gone["ifs"]), gone


def control_admin(peer):
    """The app is the admin: show a member's report and send a change back."""
    phone.tap("Manage")
    has("Get current settings")
    peer.mark()
    peer.send("[Team phone settings]", TEAM, {
        "k": "state", "seq": 0, "at": int(time.time() * 1000),
        "ifs": [
            {"id": 1, "type": "TCPClient", "name": "Home server", "on": True,
             "v": {"target_host": "192.168.1.10", "target_port": "4242"}, "secrets": []},
            {"id": 2, "type": "RNode", "name": "Pocket radio", "on": True,
             "v": {"connection_mode": "ble", "target_device_name": "RNode 1A2B", "frequency": "915000000",
                   "bandwidth": "125000", "spreading_factor": "8"}, "secrets": []},
        ],
        "set": {"delivery": "direct", "announce_hours": "3", "notifications": "true", "battery": "BALANCED"},
    })
    has("Home server")
    has("Pocket radio")
    phone.shot("control")
    phone.tap("Remove")
    has("Will be removed")
    for _ in range(8):
        if phone.find(r"Send 1 change.*"):
            break
        phone.swipe_up()
    phone.shot("controlsettings")
    peer.mark()
    phone.tap(r"Send 1 change.*")
    sent = peer.expect("the admin's change", lambda e: e["type"] == TEAM and e["data"]["k"] == "control")
    assert sent["verified"] and sent["data"]["ifs"] == [{"op": "remove", "id": 1}], sent["data"]
    phone.tap("OK", 10, required=False)
    phone.back()


def row_id(group, sender, message_id):
    return hashlib.sha256(f"{group}|{sender}|{message_id}".encode()).hexdigest()


def is_group(entry, kind, group):
    return entry["type"] == GROUP and entry["data"]["k"] == kind and entry["data"]["g"] == group


def open_group(name):
    go_to("Chats")
    phone.tap(name, 30)
    has("Group members", 30)


def reactions(peer):
    open_group("Family")
    target = row_id(peer.group, peer.app, peer.app_message)
    peer.send("[reaction]", GROUP, {"k": "react", "g": peer.group, "t": target, "e": "\U0001F44D", "on": True, "r": 1})
    has("\U0001F44D 1")
    phone.shot("reaction-in")
    peer.mark()
    phone.tap("Camping this Saturday")
    has("\u2764\ufe0f", 10)
    phone.shot("actions")
    phone.tap("\u2764\ufe0f", 10)
    sent = peer.expect("the app's reaction", lambda e: is_group(e, "react", peer.group))
    assert sent["data"]["e"] == "\u2764\ufe0f" and sent["data"]["on"]
    phone.shot("reaction-out")


def background(peer):
    try:
        notify_in_background(peer)
    finally:
        # Bring the app back whatever happened, so one failure does not fail the next steps too.
        phone.adb("shell", "monkey", "-p", phone.PACKAGE, "-c", "android.intent.category.LAUNCHER", "1")


def notify_in_background(peer):
    open_group("Family")
    go_to("Chats")
    phone.adb("shell", "input", "keyevent", "KEYCODE_HOME")
    time.sleep(5)
    peer.send("Bring the radios", GROUP, {"k": "msg", "g": peer.group, "m": secrets.token_hex(16), "r": 1})
    end = time.time() + 60
    shown = ""
    while time.time() < end and "Bring the radios" not in shown:
        shown = phone.adb("shell", "dumpsys", "notification", "--noredact")
        time.sleep(3)
    assert "Bring the radios" in shown, "no notification for a group message while the app was in the background"
    assert "Alex: Bring the radios" in shown, "the notification does not say who wrote"
    phone.adb("shell", "cmd", "statusbar", "expand-notifications")
    time.sleep(2)
    phone.shot("notification")
    phone.tap(".*Bring the radios.*", 15)
    has("Group members", 30)
    has("Bring the radios")
    phone.shot("opened-from-notification")


def voice(peer):
    open_group("Family")
    peer.mark()
    phone.tap("Record a voice message")
    time.sleep(4)
    phone.tap("Record a voice message")
    message = peer.expect("the voice message", lambda e: 7 in e["fields"])
    assert message["audio"] > 500, f"voice recording is only {message['audio']} bytes"
    assert is_group(message, "msg", peer.group)
    has(".*Voice message")
    phone.shot("voice")


def members(peer):
    open_group("Family")
    peer.mark()
    phone.tap("Group members")
    phone.tap("Remove")
    gone = peer.expect("being removed", lambda e: is_group(e, "roster", peer.group))
    assert peer.hex not in [m[0] for m in gone["data"]["mem"]]
    phone.shot("removed")
    peer.mark()
    phone.tap("Add a person")
    phone.tap("Alex.*")
    back = peer.expect("being added again", lambda e: is_group(e, "roster", peer.group))
    assert peer.hex in [m[0] for m in back["data"]["mem"]]
    assert back["data"]["r"] > gone["data"]["r"]
    peer.send("[joined]", GROUP, {"k": "join", "g": peer.group, "r": back["data"]["r"]})
    phone.shot("added")
    phone.tap("Close")


def restart(peer):
    phone.adb("shell", "am", "force-stop", phone.PACKAGE)
    time.sleep(3)
    phone.adb("shell", "monkey", "-p", phone.PACKAGE, "-c", "android.intent.category.LAUNCHER", "1")
    has("Chats", 90)
    time.sleep(20)
    open_group("Family")
    has("Yes, leaving at 8")
    peer.mark()
    peer.announce()
    phone.tap("Message")
    phone.type_text("Phone is charged")
    phone.tap("Send")
    first = peer.expect("a message sent after restarting the app", lambda e: e["content"] == "Phone is charged", 150)
    assert not first["single_packet"], "the first text after a restart should open a link"
    peer.send("Great", GROUP, {"k": "msg", "g": peer.group, "m": secrets.token_hex(16), "r": 9})
    has("Great")
    phone.shot("restarted")


def scroll_to(pattern):
    for _ in range(5):
        if phone.find(pattern):
            return
        phone.swipe_up()


def team_admin(peer):
    go_to("Settings")
    phone.tap("Leave team")
    phone.tap("Leave")
    go_to("Chats")
    phone.tap("Team")
    phone.tap("Become a team admin")
    has("This phone is a team admin.")
    peer.mark()
    peer.send("[Team request]", TEAM, {"k": "enrol", "name": "Alex's phone"})
    has("Asking to join.*")
    phone.shot("asking")
    phone.tap("Accept")
    # Accepting sends this phone's server by itself, without touching the member's PIN.
    mine = peer.expect("the admin's own settings", lambda e: e["type"] == TEAM and e["data"]["k"] == "config")
    assert mine["verified"] and mine["data"]["keepPin"] and mine["data"]["tcp"]["host"], mine
    peer.mark()
    # The typed settings are tucked away under Advanced.
    scroll_to("Advanced")
    phone.tap("Advanced")
    scroll_to("Announce every.*")
    phone.tap("Announce every.*")
    phone.type_text("3")
    phone.back()
    scroll_to("Allow location sharing")
    label = phone.find("Allow location sharing")
    phone.adb("shell", "input", "tap", "100", str(label["y"]))
    time.sleep(1)
    scroll_to("Send to accepted members")
    phone.shot("adminform")
    phone.tap("Send to accepted members")
    config = peer.expect("the admin's settings", lambda e: e["type"] == TEAM and e["data"]["k"] == "config")
    assert config["verified"] and config["data"]["announceHours"] == 3, config
    assert config["data"].get("share") is True, config
    peer.send("[Team settings applied]", TEAM, {"k": "ack", "seq": config["data"]["seq"]})
    for _ in range(4):
        if phone.wait("Settings applied", 8):
            break
        phone.adb("shell", "input", "swipe", "500", "600", "500", "1600", "300")
    has("Settings applied", 10)
    phone.shot("admin")
    control_admin(peer)


def picture(peer):
    with open("testpic.png", "wb") as handle:
        handle.write(png(640, 480))
    phone.adb("push", "testpic.png", "/sdcard/Download/testpic.png", check=True)
    phone.adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
              "-d", "file:///sdcard/Download/testpic.png")
    time.sleep(3)
    open_group("Family")
    peer.mark()
    phone.tap("Send a picture")
    time.sleep(3)
    phone.shot("picker")
    phone.tap(".*testpic.*|Photo taken.*", 20)
    message = peer.expect("the picture", lambda e: 6 in e["fields"])
    assert is_group(message, "msg", peer.group)
    has("Picture")
    phone.shot("picture")


def png(width, height):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    rows = b"".join(b"\0" + bytes((x * y) % 256 for x in range(width * 3)) for y in range(height))
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")


def three_people(peer):
    second = Peer("Sam", start_network=False)
    second.app = peer.app
    peer.second = second
    for _ in range(3):
        second.announce()
        time.sleep(3)
    go_to("Chats")
    add_contact(second)
    go_to("Contacts")
    # The name comes from an announce, and one can be missed.
    for _ in range(10):
        if phone.wait("Sam", 6):
            break
        second.announce()
    has("Sam", 6)
    open_group("Family")
    peer.mark()
    phone.tap("Group members")
    phone.tap("Add a person")
    phone.tap("Sam.*")
    roster = second.expect("an invitation to the second person", lambda e: is_group(e, "roster", peer.group))
    everyone = {m[0] for m in roster["data"]["mem"]}
    assert everyone == {peer.app, peer.hex, second.hex}, everyone
    second.send("[joined]", GROUP, {"k": "join", "g": peer.group, "r": roster["data"]["r"]})
    phone.tap("Close")
    second.send("I will meet you there", GROUP, {"k": "msg", "g": peer.group, "m": secrets.token_hex(16), "r": 9})
    has("I will meet you there")
    phone.tap("Message")
    phone.type_text("See you both there")
    phone.tap("Send")
    for person in (peer, second):
        person.expect("a message to the whole group", lambda e: e["content"] == "See you both there")
    has(".*2 of 2.*")
    phone.shot("three")


def locations(peer):
    # The test phone and Alex are a few hundred metres apart in central Sydney.
    phone.adb("emu", "geo", "fix", "151.2093", "-33.8688")
    open_group("Family")
    peer.send("", location=(-33.8650, 151.2100))
    has("Group locations")
    phone.tap("Group locations")
    has("Family locations", 30)
    phone.tap("Enable HTTP.*", 8, required=False)
    phone.adb("emu", "geo", "fix", "151.2093", "-33.8688")
    has("Alex \u00b7 (?!not sharing).*")
    has("Sam \u00b7 not sharing")
    peer.mark()
    phone.tap("Share my location")
    phone.shot("shareduration")
    phone.tap("Start Sharing")
    phone.adb("emu", "geo", "fix", "151.2095", "-33.8690")
    update = peer.expect("the phone's location", lambda e: e["position"] and not e["cease"], 180)
    assert abs(update["position"][0] + 33.87) < 0.05 and abs(update["position"][1] - 151.21) < 0.05, update["position"]
    has("Stop sharing")
    time.sleep(15)
    phone.shot("groupmap")
    phone.tap("Stop sharing")
    peer.expect("the stop notice", lambda e: e["cease"], 120)
    has("Share my location")
    phone.back()
    has("Group members")


def leave_and_decline(peer):
    open_group("Campers")
    peer.mark()
    phone.tap("Group members")
    phone.tap("Leave group")
    peer.expect("leaving", lambda e: e["type"] == GROUP and e["data"]["k"] == "leave")
    phone.shot("left")
    group = secrets.token_hex(16)
    members = [[peer.hex, "Alex", peer.public_key], [peer.app, "App", ""]]
    go_to("Chats")
    peer.mark()
    peer.send("[invite]", GROUP, {"k": "roster", "g": group, "n": "Hikers", "r": 1, "mem": members})
    phone.tap("Hikers", 60)
    phone.tap("Decline")
    peer.expect("declining", lambda e: is_group(e, "leave", group))
    phone.shot("declined")
    go_to("Chats")


def phone_relay(peer):
    open_group("Family")
    peer.mark()
    phone.tap("Group members")
    phone.tap("Change offline holder")
    phone.tap("This phone holds messages")
    phone.shot("relay")
    phone.tap("Save")
    roster = peer.expect(
        "the phone's relay address",
        lambda e: is_group(e, "roster", peer.group) and e["data"].get("rl", ["", "", ""])[2] != "",
        150,
    )
    assert roster["data"]["rl"][0] == "phone", roster["data"]["rl"]
    node = roster["data"]["rl"][2]
    phone.tap("Close")
    # One test person leaves a message on the phone for the other, who collects it.
    peer.send_via(node, peer.second, "held on the phone")
    peer.second.mark()
    peer.second.fetch(node)
    peer.second.expect("a message held by the phone", lambda e: e["content"] == "held on the phone")


def rename(peer):
    # Run on its own (only=rename), the contact has not joined yet, and only members hear of changes.
    peer.send("[joined]", GROUP, {"k": "join", "g": peer.group, "r": 1})
    time.sleep(10)
    open_group("Family")
    peer.mark()
    phone.tap("Group members")
    phone.tap("Rename group")
    phone.tap("Family")
    phone.adb("shell", "input", "keyevent", "KEYCODE_MOVE_END")
    phone.adb("shell", "input", "keyevent", *["KEYCODE_DEL"] * 10)
    phone.type_text("Home crew")
    phone.tap("Save")
    renamed = peer.expect("the new name", lambda e: is_group(e, "roster", peer.group))
    assert renamed["data"]["n"] == "Home crew", renamed["data"]["n"]
    peer.mark()
    phone.tap("Change icon")
    phone.tap("Search icons")
    phone.type_text("star")
    time.sleep(2)
    # The grid's glyphs have no readable label, so tap the first cell under the count.
    phone.adb("shell", "input", "keyevent", "KEYCODE_ENTER")
    time.sleep(2)
    # The dialog scrolls; with the keyboard gone the results may sit below its edge.
    if not phone.find(r"\d+ icons"):
        phone.swipe_up()
    assert phone.wait(r"\d+ icons", 15), "no search results"
    # The grid starts below the visible part of the dialog, so scroll until a cell shows, and
    # tap the cell itself: each one is a single icon-font glyph.
    def cells():
        return [n for n in phone.nodes() if len(n["label"]) == 1 and ord(n["label"]) >= 0xF0000]

    for _ in range(3):
        if cells():
            break
        phone.adb("shell", "input", "swipe", "540", "1500", "540", "900", "600")
        time.sleep(1)
    assert cells(), "no icon to pick"
    phone.adb("shell", "input", "tap", str(cells()[0]["x"]), str(cells()[0]["y"]))
    time.sleep(1)
    phone.shot("pickicon")
    phone.tap("Save")
    pictured = peer.expect("the new icon", lambda e: is_group(e, "roster", peer.group))
    assert len(pictured["data"]["ic"]) == 3, pictured["data"]
    phone.tap("Close")
    phone.shot("renamed")
    go_to("Chats")
    has("Home crew")
    phone.shot("chats")


def join_room(name, password=None):
    phone.tap("Join or make a room")
    phone.tap_field(0)
    phone.type_text(name)
    if password:
        phone.tap_field(1)
        phone.type_text(password)
    phone.tap("Join")


def catch_up(peer):
    """A message showing an old revision gets the admin's signed roster back."""
    peer.mark()
    peer.send("still on the old list", GROUP, {"k": "msg", "g": peer.group, "m": secrets.token_hex(16), "r": 0})
    roster = peer.expect("the current roster", lambda e: is_group(e, "roster", peer.group), 120)
    assert roster["verified"] and roster["data"]["r"] > 0, roster["data"]


def say_in_room(text):
    phone.tap_field(0)
    phone.type_text(text)
    phone.tap("Send")


def print_rooms_log(hub):
    """What the phone and the hub say about the connection, for the run log."""
    words = ("hub_link", "RoomsManager", "hubLink", "hub_link_request")
    lines = [line for line in phone.adb("logcat", "-d").splitlines() if any(word in line for word in words)]
    print("\n".join(lines[-60:]), flush=True)
    print((hub.home / "hub.log").read_text()[-4000:], flush=True)


def rooms(peer):
    hub = Hub()
    guest = Guest(peer.identity, hub.address)
    try:
        guest.connect()
        guest.join("family")
        guest.join("private")
        guest.say("private", "/register private")
        guest.say("private", "/mode private +k sesame")
        guest.expect("the password being set", lambda e: e[1] == 21 and "mode for private" in str(e.get(6)))

        go_to("Chats")
        phone.tap("Rooms")
        # Filled in from the app's own name (the default one, as this phone skipped setup).
        has("Anonymous Peer", 20)
        # The test hub announces every few seconds, so it shows up by itself.
        has("Hubs your phone has heard", 20)
        has("Test hub", 90)
        phone.shot("roomsfound")
        phone.tap("Add a hub")
        phone.tap_field(0)
        phone.type_text(hub.address)
        phone.tap("Add")
        phone.shot("roomhubs")
        phone.tap("Connect")
        if not phone.wait("Connected", 120):
            print_rooms_log(hub)
            has("Connected", 1)

        join_room("family")
        phone.tap("#family")
        say_in_room("hello from the phone")
        guest.expect("the phone's room message", lambda e: e[1] == 20 and e.get(6) == "hello from the phone")
        guest.say("family", "hello from the laptop")
        has("hello from the laptop")
        has(".*✓.*")
        phone.shot("roomchat")
        phone.tap("Back")
        if not phone.wait("Join or make a room", 5):
            phone.tap("Back")

        join_room("private")
        has("private: Wrong or missing room password")
        phone.tap("OK")
        join_room("private", "sesame")
        time.sleep(15)
        phone.shot("rooms")
        phone.tap("#private")
        has("You joined")
        phone.tap("Back")

        hub.stop()
        has("Connecting.*", 150)
        hub.start()
        # Seen to take over 200 seconds now and then, so the time is noted.
        started = time.time()
        if not phone.wait("Connected", 200):
            print_rooms_log(hub)
            has("Connected", 400)
        print(f"reconnected to the restarted hub after {int(time.time() - started)}s", flush=True)
        guest.connect()
        guest.join("family")
        guest.say("family", "after the restart")
        phone.tap("#family")
        has("after the restart")
        phone.shot("roomreconnected")
        phone.tap("Back")
        phone.tap("Disconnect")
        has("Add a hub")
        phone.tap("Messages")
    finally:
        guest.close()
        hub.stop()


def network_tools(peer):
    def scroll_to(pattern):
        for _ in range(8):
            if phone.find(pattern):
                return
            phone.swipe_up()

    go_to("Settings")
    scroll_to("Network")
    phone.tap("Network")
    scroll_to("Network tools")
    phone.tap("Network tools")
    peer.announce()
    has("Test a link", 30)
    phone.tap_field(0)
    phone.type_text(peer.hex)
    phone.back()  # closes the keyboard
    scroll_to("Test now")
    phone.tap("Test now")
    time.sleep(20)
    scroll_to("There and back")
    has("There and back", 90)
    scroll_to("Hops")
    has("Hops")
    phone.shot("networktools")


def main():
    peer = Peer()
    step("install, start and choose Individual", install, needed=True)
    step("connect to the test server", lambda: connect(peer), needed=True)
    step("add the test contact", lambda: add_contact(peer), needed=True)
    step("create a group and invite", lambda: create_group(peer), needed=True)
    step("pictures of the screens", tour, needed=True)
    step("send and receive in the group", lambda: exchange(peer))
    step("reactions both ways", lambda: reactions(peer))
    step("notification while in the background", lambda: background(peer))
    step("voice message", lambda: voice(peer))
    step("remove and add a person", lambda: members(peer))
    step("messages survive restarting the app", lambda: restart(peer))
    step("accept an invitation", lambda: invited(peer))
    step("become a team member and apply settings", lambda: team_member(peer))
    step("be a team admin", lambda: team_admin(peer))
    step("send a picture", lambda: picture(peer))
    step("three people in one group", lambda: three_people(peer))
    step("group map, share and stop sharing location", lambda: locations(peer))
    step("the phone as the group relay", lambda: phone_relay(peer))
    step("rename the group and give it an icon", lambda: rename(peer))
    step("someone behind is sent the signed member list", lambda: catch_up(peer))
    step("rooms: join, chat, password and reconnect", lambda: rooms(peer))
    step("leave one group and decline another", lambda: leave_and_decline(peer))
    step("network tools: test a link to the contact", lambda: network_tools(peer))


if __name__ == "__main__":
    code = 0
    try:
        main()
    except Exception:
        code = 1
    for outcome, name in results:
        print(f"RESULT {outcome}: {name}", flush=True)
    (phone.OUT / "logcat.txt").write_text(phone.adb("logcat", "-d")[-800_000:])
    if any(outcome == "FAIL" for outcome, _ in results):
        code = 1
    if phone.crashes():
        print(phone.crashes(), flush=True)
        code = 1
    sys.exit(code)

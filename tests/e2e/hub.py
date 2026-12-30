"""A real RRC hub (rrcd) on the test machine, and a second person who uses it."""
import base64
import json
import os
import signal
import subprocess
import sys
import tempfile
import time
from pathlib import Path

import cbor2
import RNS

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "rns-backend-py" / "src" / "main" / "python"))
import hub_link  # noqa: E402  the app's own link code, played from this side too


class Hub:
    """rrcd, joined to the test server as one of its clients."""

    def __init__(self):
        self.home = Path(tempfile.mkdtemp())
        (self.home / "rns").mkdir()
        (self.home / "rns" / "config").write_text(
            "[reticulum]\n  enable_transport = No\n  share_instance = No\n"
            "[interfaces]\n  [[Test server]]\n    type = TCPClientInterface\n"
            "    interface_enabled = True\n    target_host = 127.0.0.1\n    target_port = 4242\n"
        )
        identity = RNS.Identity()
        identity.to_file(str(self.home / "identity"))
        self.address = RNS.Destination.hash_from_name_and_identity("rrc.hub", identity).hex()
        (self.home / "rrcd.toml").write_text(
            "[hub]\n"
            f'configdir = "{self.home / "rns"}"\n'
            f'identity_path = "{self.home / "identity"}"\n'
            f'room_registry_path = "{self.home / "rooms.toml"}"\n'
            'hub_name = "Test hub"\n'
            'greeting = "Welcome to the test hub"\n'
            "announce_on_start = true\nannounce_period_s = 10.0\n"
            "include_joined_member_list = true\n"
        )
        (self.home / "rooms.toml").write_text("")
        self.process = None
        self.start()

    def start(self):
        self.log = open(self.home / "hub.log", "a")
        self.process = subprocess.Popen(
            ["rrcd", "--config", str(self.home / "rrcd.toml"), "--identity", str(self.home / "identity"),
             "--room-registry", str(self.home / "rooms.toml"), "--configdir", str(self.home / "rns")],
            stdout=self.log, stderr=subprocess.STDOUT,
        )
        time.sleep(5)
        assert self.process.poll() is None, (self.home / "hub.log").read_text()[-3000:]

    def stop(self):
        self.process.send_signal(signal.SIGINT)
        try:
            self.process.wait(20)
        except subprocess.TimeoutExpired:
            self.process.kill()


class Guest:
    """The second person in a room."""

    def __init__(self, identity, address):
        self.identity = identity
        self.address = address
        self.heard = []
        self.link_id = None

    def _call(self, **request):
        return json.loads(hub_link.request(self.identity, json.dumps(request)))

    def _poll(self):
        events = self._call(op="poll", id=self.link_id, wait=1)["events"]
        for event in events:
            if event["e"] == "data":
                envelope = cbor2.loads(base64.b64decode(event["d"]))
                print(f"[guest] heard type {envelope[1]} {envelope.get(5)} {envelope.get(6)!r}", flush=True)
                self.heard.append(envelope)
        return events

    def expect(self, what, match, seconds=90):
        end = time.time() + seconds
        while time.time() < end:
            for envelope in self.heard:
                if match(envelope):
                    return envelope
            self._poll()
        raise AssertionError(f"the second person never got: {what}")

    def _send(self, kind, room=None, body=None):
        envelope = {0: 1, 1: kind, 2: os.urandom(8), 3: int(time.time() * 1000), 4: self.identity.hash, 7: "Alex"}
        if room:
            envelope[5] = room
        if body is not None:
            envelope[6] = body
        data = base64.b64encode(cbor2.dumps(envelope)).decode()
        answer = self._call(op="send", id=self.link_id, d=data)
        assert "error" not in answer, answer

    def connect(self):
        self.heard = []
        self.link_id = self._call(op="open", hub=self.address)["id"]
        end = time.time() + 90
        while not any(e["e"] == "up" for e in self._poll()):
            assert time.time() < end, "the second person could not reach the hub"
        self._send(1, body={0: "test", 1: "1"})
        self.expect("a welcome", lambda e: e[1] == 2)

    def join(self, room, key=None):
        self._send(10, room, key)
        self.expect(f"joining {room}", lambda e: e[1] == 11 and e.get(5) == room)

    def say(self, room, text):
        self._send(20, room, text)

    def close(self):
        self._call(op="close", id=self.link_id)

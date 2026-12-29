"""A second person, played by real RNS and LXMF on the test machine."""
import json
import os
import struct
import tempfile
import time

import LXMF
import RNS
from RNS.vendor import umsgpack

GROUP = "columba.group/1"
TEAM = "columba.team/1"


def position(packed):
    """Latitude and longitude from a Sideband-format location update."""
    where = umsgpack.unpackb(packed)[2]
    return [struct.unpack("!i", where[0])[0] / 1e6, struct.unpack("!i", where[1])[0] / 1e6]


def telemetry(latitude, longitude):
    now = int(time.time())
    number = lambda value: struct.pack("!i", int(value))
    where = [number(latitude * 1e6), number(longitude * 1e6), number(0), struct.pack("!I", 0), number(0),
             struct.pack("!H", 500), now]
    return umsgpack.packb({1: now, 2: where})


class Peer:
    ours = set()

    def __init__(self, name="Alex", start_network=True):
        if start_network:
            self._start_network()
        self.identity = RNS.Identity()
        self.router = LXMF.LXMRouter(storagepath=tempfile.mkdtemp())
        self.destination = self.router.register_delivery_identity(self.identity, display_name=name)
        self.router.register_delivery_callback(self._on_message)
        self.inbox = []
        self.app = None
        self.hex = self.destination.hash.hex()
        self.public_key = self.identity.get_public_key().hex()
        Peer.ours.add(self.hex)
        RNS.Transport.register_announce_handler(self)

    def _start_network(self):
        config = tempfile.mkdtemp()
        with open(os.path.join(config, "config"), "w") as handle:
            handle.write(
                "[reticulum]\n  enable_transport = True\n  share_instance = No\n"
                "[interfaces]\n  [[Test server]]\n    type = TCPServerInterface\n"
                "    interface_enabled = True\n    listen_ip = 0.0.0.0\n    listen_port = 4242\n"
            )
        RNS.Reticulum(config, loglevel=RNS.LOG_WARNING)

    aspect_filter = "lxmf.delivery"

    def received_announce(self, destination_hash, announced_identity, app_data):
        if destination_hash.hex() in Peer.ours:
            return
        name = LXMF.display_name_from_app_data(app_data) or ""
        print(f"[peer] announce from {destination_hash.hex()} {name!r}", flush=True)
        self.app = destination_hash.hex()

    def _on_message(self, message):
        fields = {key: value for key, value in message.fields.items()}
        entry = {
            "content": message.content_as_string(),
            "type": fields.get(0xFB),
            "data": json.loads(fields[0xFC]) if 0xFC in fields else None,
            "verified": message.signature_validated,
            "source": message.source_hash.hex(),
            "fields": sorted(key for key in fields),
            "audio": len(fields[7][1]) if 7 in fields else 0,
            "position": position(fields[2]) if 2 in fields else None,
            "cease": bool(0xFD in fields and umsgpack.unpackb(fields[0xFD]).get("cease")),
        }
        print(f"[peer] received {entry}", flush=True)
        self.inbox.append(entry)

    def announce(self):
        self.router.announce(self.destination.hash)

    def send_via(self, node_hex, to, content):
        """Leave a message for [to] on the relay at [node_hex]."""
        node = bytes.fromhex(node_hex)
        self.router.set_outbound_propagation_node(node)
        # The phone first has to compute a stamp for the new relay's announce, which can take minutes.
        start = time.time()
        end = start + 420
        while RNS.Identity.recall_app_data(node) is None:
            assert time.time() < end, "the phone's relay was never announced"
            RNS.Transport.request_path(node)
            time.sleep(5)
        print(f"the relay was announced after {time.time() - start:.0f}s", flush=True)
        destination = RNS.Destination(to.identity, RNS.Destination.OUT, RNS.Destination.SINGLE, "lxmf", "delivery")
        message = LXMF.LXMessage(destination, self.destination, content, desired_method=LXMF.LXMessage.PROPAGATED)
        self.router.handle_outbound(message)
        end = time.time() + 120
        while message.state != LXMF.LXMessage.SENT:
            assert time.time() < end and message.state != LXMF.LXMessage.FAILED, "the relay did not take the message"
            time.sleep(1)

    def fetch(self, node_hex):
        self.router.set_outbound_propagation_node(bytes.fromhex(node_hex))
        self.router.request_messages_from_propagation_node(self.identity)

    def mark(self):
        """Forget what has arrived, so the next expect only sees newer messages."""
        self.inbox = []

    def expect(self, what, match, seconds=90):
        end = time.time() + seconds
        while time.time() < end:
            for entry in self.inbox:
                if match(entry):
                    return entry
            time.sleep(1)
        raise AssertionError(f"the test contact never received: {what}")

    def send(self, content, kind=None, data=None, location=None):
        target = bytes.fromhex(self.app)
        identity = RNS.Identity.recall(target)
        destination = RNS.Destination(identity, RNS.Destination.OUT, RNS.Destination.SINGLE, "lxmf", "delivery")
        fields = {0xFB: kind, 0xFC: json.dumps(data)} if kind else {}
        if location:
            fields = {2: telemetry(*location)}
        message = LXMF.LXMessage(
            destination, self.destination, content, fields=fields, desired_method=LXMF.LXMessage.DIRECT
        )
        self.router.handle_outbound(message)
        end = time.time() + 60
        while time.time() < end:
            if message.state == LXMF.LXMessage.DELIVERED:
                return
            if message.state == LXMF.LXMessage.FAILED:
                break
            time.sleep(1)
        raise AssertionError(f"could not deliver to the app: {content}")

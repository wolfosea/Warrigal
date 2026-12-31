# SPDX-License-Identifier: MPL-2.0
"""A client link to an RRC (Reticulum Relay Chat) hub, for Columba Teams Rooms.

This only carries bytes. The protocol itself is in Kotlin (the `rooms` package),
which drives this through [request] with JSON in and JSON out, so that one call
is all that has to cross the service boundary.

The hub is not trusted: queued events and incoming transfers are bounded.
"""

import base64
import itertools
import json
import queue
import threading
import time

import RNS

MAX_EVENTS = 500
MAX_RESOURCE_BYTES = 64 * 1024
CONNECT_TIMEOUT = 45.0
PATH_RETRY = 10.0
MAX_WAIT = 10.0
MAX_HEARD = 100
MAX_APP_DATA = 256

_lock = threading.Lock()
_ids = itertools.count(1)
_links = {}


class _HubLink:
    def __init__(self, identity, hub_hash):
        self.identity = identity
        self.hub_hash = hub_hash
        self.events = queue.Queue(maxsize=MAX_EVENTS)
        self.link = None
        self.up = False
        self.closed = False

    def push(self, event):
        while True:
            try:
                self.events.put_nowait(event)
                return
            except queue.Full:
                try:
                    self.events.get_nowait()
                except queue.Empty:
                    pass

    def note(self, what):
        RNS.log(f"hub_link {self.hub_hash.hex()[:8]}: {what}", RNS.LOG_NOTICE)

    def fail(self, reason):
        if not self.closed:
            self.note(reason)
            self.closed = True
            self.push({"e": "down", "reason": reason})
        self.teardown()

    def teardown(self):
        self.closed = True
        if self.link is not None:
            try:
                self.link.teardown()
            except Exception as error:  # noqa: BLE001
                RNS.log(f"hub_link: teardown failed: {error}", RNS.LOG_DEBUG)

    def connect(self):
        try:
            deadline = time.time() + CONNECT_TIMEOUT
            if not RNS.Transport.has_path(self.hub_hash):
                RNS.Transport.request_path(self.hub_hash)
            asked = time.time()
            identity = RNS.Identity.recall(self.hub_hash)
            while identity is None or not RNS.Transport.has_path(self.hub_hash):
                if self.closed:
                    return
                if time.time() > deadline:
                    self.fail("No path to the hub. If it just restarted, this can take a while")
                    return
                if time.time() - asked > PATH_RETRY:
                    RNS.Transport.request_path(self.hub_hash)
                    asked = time.time()
                time.sleep(0.2)
                identity = RNS.Identity.recall(self.hub_hash)
            self.note(f"path found, {RNS.Transport.hops_to(self.hub_hash)} hops")
            destination = RNS.Destination(
                identity, RNS.Destination.OUT, RNS.Destination.SINGLE, "rrc", "hub"
            )
            if destination.hash != self.hub_hash:
                self.fail("That address is not an RRC hub")
                return
            self.link = RNS.Link(destination, self._established, self._closed)
            while not self.up and not self.closed:
                if time.time() > deadline:
                    self.fail("The hub did not answer")
                    return
                time.sleep(0.2)
        except Exception as error:  # noqa: BLE001
            self.fail(str(error))

    def _established(self, link):
        if self.closed:
            link.teardown()
            return
        self.link = link
        link.set_packet_callback(self._packet)
        link.set_resource_strategy(RNS.Link.ACCEPT_APP)
        link.set_resource_callback(self._accept_resource)
        link.set_resource_concluded_callback(self._resource_done)
        link.identify(self.identity)
        self.up = True
        self.note("link up")
        self.push({"e": "up"})

    def _closed(self, link):
        if not self.closed:
            self.closed = True
            self.note(f"link closed, reason {getattr(link, 'teardown_reason', None)}")
            self.push({"e": "down", "reason": "The connection to the hub closed"})

    def _packet(self, message, packet):
        self.push({"e": "data", "d": base64.b64encode(message).decode("ascii")})

    def _accept_resource(self, advertisement):
        return advertisement.get_data_size() <= MAX_RESOURCE_BYTES

    def _resource_done(self, resource):
        if resource.status != RNS.Resource.COMPLETE:
            return
        data = resource.data.read(MAX_RESOURCE_BYTES)
        self.push({"e": "resource", "d": base64.b64encode(data).decode("ascii")})

    def send(self, data):
        if not self.up or self.closed:
            return "Not connected"
        if len(data) > self.link.mdu:
            return "That message is too long to send"
        if RNS.Packet(self.link, data).send() is False:
            return "The message could not be sent"
        return None


def _drop_all():
    with _lock:
        links = list(_links.values())
        _links.clear()
    for link in links:
        link.teardown()


class _Heard:
    """Remembers hubs that have announced, so the app can offer them.

    Anyone can announce one, so what is kept is bounded. The app reads the name.
    """

    aspect_filter = "rrc.hub"
    receive_path_responses = True

    def __init__(self):
        self.hubs = {}
        self.lock = threading.Lock()

    def received_announce(self, destination_hash, announced_identity, app_data):
        data = bytes(app_data or b"")
        if len(data) > MAX_APP_DATA:
            return
        with self.lock:
            self.hubs[destination_hash.hex()] = (data, time.time())
            if len(self.hubs) > MAX_HEARD:
                del self.hubs[min(self.hubs, key=lambda address: self.hubs[address][1])]

    def listed(self):
        now = time.time()
        with self.lock:
            return [
                {"hub": address, "d": base64.b64encode(data).decode(), "ago": int(now - at)}
                for address, (data, at) in self.hubs.items()
            ]


_heard = _Heard()


def listen():
    """Start noting hub announcements. Safe to call again."""
    RNS.Transport.register_announce_handler(_heard)


def request(identity, request_json):
    """Handle one call from the app. Returns a JSON string."""
    body = json.loads(request_json)
    op = body.get("op")
    if op == "hubs":
        listen()
        return json.dumps({"hubs": _heard.listed()})
    if op == "open":
        _drop_all()
        hub = _HubLink(identity, bytes.fromhex(body["hub"]))
        link_id = next(_ids)
        with _lock:
            _links[link_id] = hub
        threading.Thread(target=hub.connect, daemon=True).start()
        return json.dumps({"id": link_id, "self": identity.hash.hex()})

    with _lock:
        hub = _links.get(body.get("id"))
    if op == "poll":
        if hub is None:
            return json.dumps({"events": [{"e": "down", "reason": "Disconnected"}]})
        events = []
        try:
            events.append(hub.events.get(timeout=min(float(body.get("wait", 1)), MAX_WAIT)))
            while len(events) < 50:
                events.append(hub.events.get_nowait())
        except queue.Empty:
            pass
        return json.dumps({"events": events})
    if op == "send":
        problem = "Not connected" if hub is None else hub.send(base64.b64decode(body["d"]))
        return json.dumps({"ok": True} if problem is None else {"error": problem})
    if op == "close":
        with _lock:
            _links.pop(body.get("id"), None)
        if hub is not None:
            hub.teardown()
        return json.dumps({"ok": True})
    return json.dumps({"error": "Unknown request"})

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

_lock = threading.Lock()
_ids = itertools.count(1)
_links = {}


def _tap(hub):  # TEMPORARY: what reaches the phone from the test server
    if getattr(RNS.Transport, "_hub_tap", False):
        return
    RNS.Transport._hub_tap = True
    original = RNS.Transport.preprocess_inbound

    def tapped(*args, **kwargs):
        accepted = original(*args, **kwargs)
        interface = kwargs.get("interface")
        raw = kwargs.get("raw") or b""
        if "10.0.2.2" in str(interface):
            hub.note(f"tap len={len(raw)} flags={raw[0]:02x} hops={raw[1]} next={raw[2:6].hex()}/{raw[18:22].hex()} accepted={accepted}")
        return accepted

    RNS.Transport.preprocess_inbound = staticmethod(tapped)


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
        RNS.log(f"hub_link {self.hub_hash.hex()[:8]}: {what}", RNS.LOG_WARNING)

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
            _tap(self)  # TEMPORARY
            if not RNS.Transport.has_path(self.hub_hash):
                RNS.Transport.request_path(self.hub_hash)
            asked = time.time()
            identity = RNS.Identity.recall(self.hub_hash)
            while identity is None or not RNS.Transport.has_path(self.hub_hash):
                if self.closed:
                    return
                if time.time() > deadline:
                    online = [f"{i} online={i.online} rx={i.rxb}" for i in RNS.Transport.interfaces]
                    self.note(f"identity known={identity is not None} path={RNS.Transport.has_path(self.hub_hash)} {online}")
                    self.fail("No path to the hub")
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


def request(identity, request_json):
    """Handle one call from the app. Returns a JSON string."""
    body = json.loads(request_json)
    op = body.get("op")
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

# SPDX-License-Identifier: MPL-2.0
"""Columba Teams network tools: hops, round-trip time and signal to one address.

Driven from Kotlin through [request] with JSON in and JSON out. A test runs on
its own thread and is polled, so no call blocks for long.

Signal figures are those of the last radio hop into this phone's radio. Other
interfaces do not report any.
"""

import itertools
import json
import threading
import time

import RNS

PATH_TIMEOUT = 30.0
LINK_TIMEOUT = 45.0
EXPIRE_SETTLE = 6.0
MAX_TESTS = 20

_lock = threading.Lock()
_ids = itertools.count(1)
_tests = {}


def _interfaces():
    """Interfaces that can be chosen for a test, by the name shown to the user."""
    found = {}
    for interface in list(RNS.Transport.interfaces):
        if getattr(interface, "online", False) and getattr(interface, "OUT", False):
            found[str(interface)] = interface
    return found


class _Test:
    def __init__(self, dest, wanted):
        self.dest = dest
        self.wanted = wanted
        self.lock = threading.Lock()
        self.result = {"done": False, "stage": "Looking for a path"}

    def note(self, **values):
        with self.lock:
            self.result.update(values)

    def snapshot(self):
        with self.lock:
            return dict(self.result)

    def run(self):
        try:
            self._run()
        except Exception as error:  # noqa: BLE001
            self.note(problem=str(error))
        finally:
            self.note(done=True)

    def _path_via_wanted(self):
        if not RNS.Transport.has_path(self.dest):
            return False
        return self.wanted is None or str(RNS.Transport.next_hop_interface(self.dest)) == self.wanted

    def _find_path(self):
        interface = None
        if self.wanted is not None:
            interface = _interfaces().get(self.wanted)
            if interface is None:
                self.note(problem=f"{self.wanted} is not connected")
                return False
            # Forget the current route, so the answer can come over the chosen one.
            if RNS.Transport.expire_path(self.dest):
                end = time.time() + EXPIRE_SETTLE
                while RNS.Transport.has_path(self.dest) and time.time() < end:
                    time.sleep(0.2)
        if not self._path_via_wanted():
            RNS.Transport.request_path(self.dest, on_interface=interface)
        end = time.time() + PATH_TIMEOUT
        while not self._path_via_wanted():
            if time.time() > end:
                if self.wanted is not None:
                    self.note(problem=f"No route found over {self.wanted}")
                    RNS.Transport.request_path(self.dest)
                else:
                    self.note(problem="No path found")
                return False
            time.sleep(0.2)
        return True

    def _run(self):
        if not self._find_path():
            return
        self.note(
            hops=RNS.Transport.hops_to(self.dest),
            interface=str(RNS.Transport.next_hop_interface(self.dest)),
            stage="Timing the round trip",
        )
        identity = RNS.Identity.recall(self.dest)
        destination = None
        if identity is not None:
            destination = RNS.Destination(
                identity, RNS.Destination.OUT, RNS.Destination.SINGLE, "lxmf", "delivery"
            )
        if destination is None or destination.hash != self.dest:
            self.note(problem="Only the path can be tested: this address does not take messages")
            return
        link = RNS.Link(destination)
        link.track_phy_stats(True)
        try:
            end = time.time() + LINK_TIMEOUT
            while link.status != RNS.Link.ACTIVE:
                if link.status == RNS.Link.CLOSED or time.time() > end:
                    self.note(problem="A path is known, but there was no answer")
                    return
                time.sleep(0.1)
            self.note(
                rtt=link.rtt,
                rssi=link.get_rssi(),
                snr=link.get_snr(),
            )
        finally:
            link.teardown()


def request(request_json):
    """Handle one call from the app. Returns a JSON string."""
    body = json.loads(request_json)
    op = body.get("op")
    if op == "net_interfaces":
        return json.dumps({"interfaces": sorted(_interfaces())})
    if op == "net_test":
        test = _Test(bytes.fromhex(body["dest"]), body.get("interface") or None)
        test_id = next(_ids)
        with _lock:
            _tests[test_id] = test
            while len(_tests) > MAX_TESTS:
                del _tests[next(iter(_tests))]
        threading.Thread(target=test.run, daemon=True).start()
        return json.dumps({"id": test_id})
    if op == "net_result":
        with _lock:
            test = _tests.get(body.get("id"))
        if test is None:
            return json.dumps({"done": True, "problem": "That test is gone"})
        return json.dumps(test.snapshot())
    return json.dumps({"error": "Unknown request"})

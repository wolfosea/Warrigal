# SPDX-License-Identifier: MPL-2.0
"""Columba Teams network tools: hops, round-trip time and signal to one address.

Driven from Kotlin through [request] with JSON in and JSON out. A test runs on
its own thread and is polled, so no call blocks for long.

Signal figures are those of the last radio hop into this phone's radio. Other
interfaces do not report any.
"""

import itertools
import json
import os
import threading
import time

import RNS

PATH_TIMEOUT = 30.0
LINK_TIMEOUT = 45.0
EXPIRE_SETTLE = 6.0
MAX_TESTS = 20
MAX_NODES = 300
PROBE_TIMEOUT = 45.0
PROBE_SIZE = 16

# Destination names this tool can recognise, and what each one is.
KINDS = (
    ("rnstransport.probe", "radio"),
    ("nomadnetwork.node", "page"),
    ("lxmf.delivery", "person"),
    ("lxmf.propagation", "holder"),
)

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


def _identify(dest):
    """What an address is, and its identity: (kind, aspect name, identity)."""
    identity = RNS.Identity.recall(dest)
    if identity is not None:
        for name, kind in KINDS:
            app, *aspects = name.split(".")
            if RNS.Destination.hash(identity, app, *aspects) == dest:
                return kind, name, identity
    return "other", None, identity


def _nodes():
    """Everything Reticulum currently has a route to, closest first."""
    nodes = []
    for dest, entry in list(RNS.Transport.path_table.items()):
        try:
            kind, _, identity = _identify(dest)
            name = None
            app_data = RNS.Identity.recall_app_data(dest)
            if kind == "page" and app_data:
                name = app_data.decode("utf-8", "replace")[:40]
            nodes.append(
                {
                    "dest": dest.hex(),
                    "kind": kind,
                    "name": name,
                    "owner": identity.hash.hex() if identity is not None else None,
                    "hops": RNS.Transport.hops_to(dest),
                    "interface": str(RNS.Transport.next_hop_interface(dest)),
                    "seen": float(entry[0]),
                }
            )
        except Exception:  # noqa: BLE001 - one odd entry must not hide the rest
            continue
    nodes.sort(key=lambda node: (node["hops"], -node["seen"]))
    return nodes[:MAX_NODES]


def _optional(read):
    """A figure that not every interface or Reticulum version reports."""
    try:
        return read()
    except Exception:  # noqa: BLE001
        return None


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
        # Already routed the way asked for: no need to search again and add traffic.
        if self.wanted is not None and not self._path_via_wanted():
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
        started = time.time()
        if not self._find_path():
            return
        self.note(lookup=time.time() - started)
        next_hop = _optional(lambda: RNS.Transport.next_hop(self.dest))
        interface = RNS.Transport.next_hop_interface(self.dest)
        kind, name, identity = _identify(self.dest)
        self.note(
            hops=RNS.Transport.hops_to(self.dest),
            interface=str(interface),
            bitrate=getattr(interface, "bitrate", None),
            relay=next_hop.hex() if next_hop and next_hop != self.dest else None,
            kind=kind,
            stage="Timing the round trip",
        )
        if name is None:
            self.note(problem="A path is known, but this kind of address cannot be timed")
            return
        app, *aspects = name.split(".")
        destination = RNS.Destination(
            identity, RNS.Destination.OUT, RNS.Destination.SINGLE, app, *aspects
        )
        if kind == "radio":
            self._probe(destination)
        else:
            self._link(destination)

    def _probe(self, destination):
        """Send a small packet and time its proof, as rnprobe does."""
        receipt = RNS.Packet(destination, os.urandom(PROBE_SIZE)).send()
        end = time.time() + PROBE_TIMEOUT
        while receipt.status != RNS.PacketReceipt.DELIVERED:
            if receipt.status == RNS.PacketReceipt.FAILED or time.time() > end:
                self.note(problem="A path is known, but there was no answer")
                return
            time.sleep(0.1)
        proof = receipt.proof_packet
        self.note(
            rtt=receipt.get_rtt(),
            rssi=getattr(proof, "rssi", None),
            snr=getattr(proof, "snr", None),
            quality=getattr(proof, "q", None),
        )

    def _link(self, destination):
        """Open a link, which measures the round trip, and close it again."""
        link = RNS.Link(destination)
        link.track_phy_stats(True)
        started = time.time()
        try:
            end = started + LINK_TIMEOUT
            while link.status != RNS.Link.ACTIVE:
                if link.status == RNS.Link.CLOSED or time.time() > end:
                    self.note(problem="A path is known, but there was no answer")
                    return
                time.sleep(0.1)
            self.note(
                connect=time.time() - started,
                rtt=link.rtt,
                rssi=link.get_rssi(),
                snr=link.get_snr(),
                quality=_optional(link.get_q),
                mtu=_optional(link.get_mtu),
                speed=_optional(lambda: link.establishment_rate * 8),
            )
        finally:
            link.teardown()


def request(request_json):
    """Handle one call from the app. Returns a JSON string."""
    body = json.loads(request_json)
    op = body.get("op")
    if op == "net_interfaces":
        return json.dumps({"interfaces": sorted(_interfaces())})
    if op == "net_nodes":
        return json.dumps({"nodes": _nodes()})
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

"""Builds docs/test-vectors/group_v2.json.

Written separately from the app's Kotlin code, using the real Reticulum library for
keys, addresses and signatures, so that the two check each other.
Needs: pip install rns msgpack
Run from the repo root: python3 tests/vectors/make_group_vectors.py
"""
import hashlib
import json

import msgpack
import RNS

PURPOSE = b"columba.group/2 roster\x00"
GROUP = hashlib.sha256(b"vector group").digest()[:16]
MESSAGE_ID = hashlib.sha256(b"vector message").digest()[:16]


def person(seed, name):
    identity = RNS.Identity.from_bytes(
        hashlib.sha256(b"x" + seed.encode()).digest() + hashlib.sha256(b"ed" + seed.encode()).digest()
    )
    address = RNS.Destination.hash_from_name_and_identity("lxmf.delivery", identity)
    return {"identity": identity, "key": identity.get_public_key(), "address": address, "name": name}


ADMIN = person("admin", "Dad")
ME = person("me", "Me")
KID = person("kid", "Kid")
STRANGER = person("stranger", "Nobody")


def pack(value):
    return msgpack.packb(value, use_bin_type=True)


def roster(revision, members, signer=ADMIN, group=GROUP, name="Family", extra=None):
    body = {1: group, 2: revision, 3: name, 4: [[m["key"], m["name"]] for m in members]}
    if extra:
        body.update(extra)
    data = pack(body)
    return data, signer["identity"].sign(PURPOSE + data)


def envelope(data, signature):
    return pack({0: 1, 7: data, 8: signature})


def signed(revision, members, **kwargs):
    return envelope(*roster(revision, members, **kwargs))


FAMILY = [ADMIN, ME, KID]
cases = []


def case(name, state, sender, data, expect):
    """state: "none" (group unknown) or "joined" (holding revision 2, signed by the admin)."""
    cases.append({"name": name, "state": state, "sender": sender["address"].hex(), "data": data.hex(), "expect": expect})


case("first invitation from the admin", "none", ADMIN, signed(1, FAMILY), "invited")
case("newer roster from the admin", "joined", ADMIN, signed(3, FAMILY, name="Camp"), "updated")
case("newer roster passed on by a member", "joined", KID, signed(3, FAMILY, name="Camp"), "updated")
case("removes me, passed on by a member", "joined", KID, signed(3, [ADMIN, KID]), "removed")

case("first invitation passed on by a member", "none", KID, signed(1, FAMILY), "rejected")
case("old revision", "joined", ADMIN, signed(1, FAMILY, name="Camp"), "rejected")
case("same revision", "joined", ADMIN, signed(2, FAMILY, name="Camp"), "rejected")
case("sender not a member", "joined", STRANGER, signed(3, FAMILY, name="Camp"), "rejected")
case("wrong admin", "joined", KID, signed(3, [KID, ME, ADMIN], signer=KID, name="Camp"), "rejected")
case("first member's key did not sign it", "joined", ADMIN, signed(3, FAMILY, signer=KID, name="Camp"), "rejected")

data, signature = roster(3, FAMILY, name="Camp")
case("bad signature", "joined", ADMIN, envelope(data, bytes([signature[0] ^ 1]) + signature[1:]), "rejected")
case("member list changed after signing", "joined", ADMIN,
     envelope(data.replace(KID["key"], STRANGER["key"]), signature), "rejected")
case("name changed after signing", "joined", ADMIN, envelope(data.replace(b"Camp", b"Cramp"[:4]), signature), "rejected")
case("signed without the purpose string", "joined", ADMIN, envelope(data, ADMIN["identity"].sign(data)), "rejected")

both = pack({1: GROUP, 2: 3, 3: "Camp", 4: [[ADMIN["key"], "Dad"], [ME["key"], "Me", KID["address"]]]})
case("member given a key and an address", "joined", ADMIN, envelope(both, ADMIN["identity"].sign(PURPOSE + both)), "rejected")
addressed = pack({1: GROUP, 2: 3, 3: "Camp", 4: [[ADMIN["address"], "Dad"], [ME["key"], "Me"]]})
case("admin listed by address only", "joined", ADMIN,
     envelope(addressed, ADMIN["identity"].sign(PURPOSE + addressed)), "rejected")
case("member listed twice", "joined", ADMIN, signed(3, FAMILY + [KID]), "rejected")
case("51 members", "joined", ADMIN, signed(3, [ADMIN, ME] + [person(f"p{i}", "p") for i in range(49)]), "rejected")
case("unknown roster key", "joined", ADMIN, signed(3, FAMILY, extra={9: 1}), "rejected")
case("oversized", "joined", ADMIN, signed(3, FAMILY, name="x" * 40000), "rejected")
good = signed(3, FAMILY, name="Camp")
case("cut short", "joined", ADMIN, good[:-5], "rejected")
case("data after the end", "joined", ADMIN, good + b"\x00", "rejected")
case("not msgpack", "joined", ADMIN, b"{\"k\":\"roster\"}", "rejected")
case("length far past the end", "joined", ADMIN, bytes.fromhex("8107c6ffffffff00"), "rejected")

case("message from a member", "joined", KID, pack({1: GROUP, 2: 2, 3: MESSAGE_ID}), "message")
case("message from a stranger", "joined", STRANGER, pack({1: GROUP, 2: 2, 3: MESSAGE_ID}), "rejected")
case("message without an id", "joined", KID, pack({1: GROUP, 2: 2}), "rejected")
case("message with a short group id", "joined", KID, pack({1: GROUP[:8], 2: 2, 3: MESSAGE_ID}), "rejected")
case("message with the kind written out", "joined", KID, pack({0: 0, 1: GROUP, 2: 2, 3: MESSAGE_ID}), "rejected")
case("unknown kind", "joined", KID, pack({0: 9, 1: GROUP, 2: 2, 3: MESSAGE_ID}), "rejected")


# Sizes of the custom data field, before (JSON) and after.
def old_json(value):
    return len(json.dumps(value, separators=(",", ":"), ensure_ascii=False).encode())


TEN = [ADMIN] + [person(f"member{i}", f"Member {i}") for i in range(1, 10)]
ten_data = signed(2, TEN)
sizes = {
    "message_before": old_json({"k": "msg", "g": GROUP.hex(), "r": 2, "m": MESSAGE_ID.hex()}),
    "message_after": len(pack({1: GROUP, 2: 2, 3: MESSAGE_ID})),
    "roster10_before": old_json({
        "k": "roster", "g": GROUP.hex(), "r": 2, "n": "Family",
        "mem": [[m["address"].hex(), m["name"], m["key"].hex()] for m in TEN],
    }),
    "roster10_after": len(ten_data),
}

out = {
    "about": "Test vectors for columba.group/2. See docs/GROUP_PROTOCOL.md. All hex.",
    "group_id": GROUP.hex(),
    "message_id": MESSAGE_ID.hex(),
    "people": {
        label: {"address": p["address"].hex(), "public_key": p["key"].hex(), "name": p["name"]}
        for label, p in [("admin", ADMIN), ("me", ME), ("kid", KID), ("stranger", STRANGER)]
    },
    "held": {"revision": 2, "data": signed(2, FAMILY).hex()},
    "cases": cases,
    "ten_person_roster": ten_data.hex(),
    "sizes": sizes,
}
with open("docs/test-vectors/group_v2.json", "w") as handle:
    json.dump(out, handle, indent=1)
    handle.write("\n")
print(len(cases), "cases", sizes)

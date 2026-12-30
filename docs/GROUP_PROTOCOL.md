# Columba Teams group protocol, `columba.group/2`

A group has no server and no shared key. Each group message is an ordinary end to end
encrypted, signed LXMF message sent **separately to every member**. Two LXMF custom fields
mark it:

| Field | Value |
|---|---|
| `0xFB` | the string `columba.group/2` |
| `0xFC` | a msgpack map, as bytes (below) |

The text, attachments and voice notes are the message's normal LXMF content and fields.
Team management uses the same two fields with `columba.team/1` and JSON; it is not part of
this document.

## Envelope

A msgpack map with integer keys. IDs, hashes, keys and signatures are raw bytes.

| Key | Name | Type |
|---|---|---|
| 0 | kind | integer. **Absent for a normal message.** 1 roster, 2 join, 3 leave, 4 reaction |
| 1 | group ID | 16 bytes |
| 2 | revision the sender holds | integer, 0 or more |
| 3 | message ID | 16 bytes |
| 4 | reaction target | 32 bytes |
| 5 | emoji | string, 1 to 16 characters |
| 6 | reaction removed | `true`. Absent when the reaction is added |
| 7 | signed roster | bytes |
| 8 | admin's signature | 64 bytes |

| Kind | Required keys |
|---|---|
| message | 1, 2, 3 |
| roster | exactly 0, 7, 8 |
| join, leave | 0, 1, 2 |
| reaction | 0, 1, 2, 4, 5 |

The message ID is chosen by the sender and is the same in every member's copy and in any
retry. Members file a message under `SHA-256("<group>|<sender address>|<message id>")`
(all lower case hex), which is also the reaction target. So a retry is recognised, and one
member cannot overwrite another's message.

## Roster

Key 7 holds a msgpack map:

| Key | Name | Type |
|---|---|---|
| 1 | group ID | 16 bytes |
| 2 | revision | integer. Goes up with every change |
| 3 | group name | string |
| 4 | members | array of `[key or address, display name]`, 1 to 50 |
| 5 | icon (optional) | `[name, foreground RGB (3 bytes), background RGB (3 bytes)]` |
| 6 | offline message holder (optional) | `[mode, server node, phone node]`: mode 1 server, 2 phone, 3 both; a node is 16 bytes or empty |

- **The first member is the admin**, and is listed by public key. That is the admin's key
  covered by the signature.
- Each other member is a 64 byte public key, or a 16 byte address when the key is not known.
  Never both.
- The address is worked out from the key: the `lxmf.delivery` destination hash, that is
  `SHA-256(SHA-256("lxmf.delivery")[0:10] + SHA-256(key)[0:16])[0:16]`.

### Signature

Ed25519, made with the admin's Reticulum identity, over

```
"columba.group/2 roster" + one zero byte + the roster bytes (key 7)
```

It is separate from the LXMF message signature. The roster bytes and signature are stored
and forwarded **unchanged**; never re-encode them.

## Checks every client must make

Drop the whole message if any check fails.

**Before anything else**
1. The LXMF signature is valid for the sender's address. An unverified message is dropped.
2. The sender is not blocked.
3. The data is at most 32,000 bytes, is one msgpack map with no bytes after it, has only the
   keys above, each once, with the types and lengths above. Unknown kinds are rejected.
   Declared lengths are checked against the input before allocating.
4. Names are at most 200 bytes, then stripped of control and text direction characters and
   cut to 40 characters.

**A roster**

5. It has 1 to 50 members, none twice, and the first is listed by key.
6. The signature verifies with the first member's key.
7. For a group not held yet: the sender **is** that admin, the admin is a contact, and this
   phone is listed. It is only an invitation: the user still has to tap Join. A group ID that
   is already a person's address or chat is refused.
8. For a group already held: the signer is the admin saved for that group (a roster can never
   change the admin), the sender is the admin or a member on the saved list, and the revision
   is **higher** than the saved one.
9. If this phone is not listed, it has been removed.
10. After leaving or being removed, coming back is a new invitation: the sender must be the
    admin themselves.

**Anything else**

11. The group is held, the sender is on its saved list, and this phone has joined it.

## Catching people up

When a current member sends a message, join or reaction showing an **older** revision than
the signed roster this phone holds, this phone sends them that roster.

- The admin's phone sends straight away. Others wait 2 to 10 minutes, and drop it if the
  member is meanwhile seen with the current revision.
- At most once per member per revision every 6 hours.
- A member cannot tell what others are doing, so in the worst case several members each send
  one copy.

## Offline message holder

Key 6 names a Reticulum propagation node that holds messages for people who can't be
reached. It does not reduce the airtime used.

## Versions

`columba.group/1` (before 0.5.0) used JSON and is not accepted. A newer app shows a
"needs updating" notice when it receives it. An older app cannot recognise version 2: it
shows the text as a private message from the sender. **Everyone in a group has to update
together.** Groups and messages survive an update installed over the old app, and each admin's phone sends a
signed roster after updating.

## Sizes

The `0xFC` field only; LXMF's own header, signature and encryption come on top.

| | version 1 | version 2 |
|---|---|---|
| Text message | 95 bytes | 41 bytes |
| Roster, 10 people with keys | 1,865 bytes | 861 bytes |

## Test vectors

[`test-vectors/group_v2.json`](test-vectors/group_v2.json) has cases a client must accept and
must reject, with the keys used. It is built by `tests/vectors/make_group_vectors.py`, which
does not share code with the app.

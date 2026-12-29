# Roadmap

## Next version (0.2.0): Rooms (RRC). Staged, not built.

Public and club chat rooms over Reticulum Relay Chat, next to the private group chats.

**What the user gets**
- A **Rooms** button in the centre of the bottom bar.
- Add a hub by its address, list its rooms, join (with a room key where needed), chat.
- Columba's theme, icons and message bubbles. No command typing for the common actions.

**Starting point**
- [Eridanus](https://github.com/torlando-tech/eridanus) (MPL-2.0, Kotlin, same author as Columba):
  `rrc/RrcClient.kt`, `rrc/RrcEnvelope.kt` and its tests.

**Work, in order**
1. Columba's Python backend: deliver packets and resources received on a link, and
   identify on a link. Today a link can be opened and written to, but nothing comes back.
2. Carry those events across the service boundary to the app.
3. Port the RRC client on top of the Columba backend interface, with unit tests.
4. Screens: hub list, room list, room chat. Reconnect when the connection drops.
5. Team admin can push a hub and room to member phones.
6. Phone test against a local `rrcd` hub.

**Limits to tell users**
- Needs a live path to the hub, so it suits internet and Wi-Fi more than LoRa.
- No delivery ticks or pictures. Missed messages are not replayed unless the hub does it.
- The hub operator can read room messages.

## Ideas, not scheduled
- A send-once group mode to save airtime (shared key). Needs research on relaying.

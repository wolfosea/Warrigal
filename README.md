<p align="center"><img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="128" alt="Columba Teams icon"></p>

# Columba Teams: Reticulum group chat for off-grid, secure messaging

**Reticulum group chat for Android: off-grid messaging over LoRa radio and Bluetooth, or over
4G and internet, with team locations on a map.**

Made for adventures and expeditions, families and camping trips, farms and properties, and
businesses and volunteer crews that need to message each other and see where people are.

- **Group chats** over Reticulum and LXMF: text, pictures, files and voice messages
- **Off grid:** works over LoRa radios (RNode), with no phone coverage needed between radios
- **Secure:** private and group messages are end-to-end encrypted (public Rooms are not)
- **Locate team members:** share your location with a group and see each other on a map
- **Team admin:** set up and manage your team's phones
- **Radio tools:** neighbour search and link tests with signal strength (RSSI and SNR)

An unofficial fork of [Columba](https://github.com/torlando-tech/columba) by torlando-tech, not
endorsed by the original project. It adds group chats, group locations and team setup, and
installs beside official Columba. Everything Columba does still works.

> **Test build.** Checked on a virtual phone only, not yet on real phones or radios.
> Please don't rely on it for safety yet.

## Download

**[Latest release](https://github.com/wolfosea/columba-teams/releases)**: take the newest
`columba-teams-…-arm64.apk`. Android 7 or newer. The x86_64 file is for emulators only.

Builds from 0.7.0 are signed with this project's own key, so updates install over the top, from
inside the app.

## What's added to Columba

- **Group chats** in the normal Chats list: text, pictures, files, voice messages, reactions,
  delivery counts. The creator can add and remove people, rename the group and set its icon.
- **Offline message holder** (holds messages for people who can't be reached; it does not save airtime): none, a server, the leader's phone (for camping), or server with the
  phone as backup.
- **Group locations:** a pin in the group chat opens a map of the group; share yours with the
  whole group for a set time.
- **Three profiles** chosen on first start: Individual, Team admin, Team member.
- **Control centre:** the admin sees and changes each member's interfaces and app settings.
- **Map:** the Wardrive Reticulum map with your team on it, or switch back to Columba's own.
- **Network tools:** test links, see RSSI and SNR history, and set page loading limits.
- **Rooms:** public, club and family chat rooms on an RRC hub, from a button in the middle of
  the bottom bar. Reconnects by itself.
- No group server: each member gets their own end to end encrypted LXMF copy.
- New name and a pastel green icon.

## Guides

- [Install, group chats, locations and team management](docs/COLUMBA_TEAMS.md)
- [Group protocol](docs/GROUP_PROTOCOL.md): format, signing and checks
- [Tester checklist](docs/TESTING.md): copy it, tick it, send it back
- [What's next](docs/ROADMAP.md)

## Quick start

1. Install, make a new identity, set up your radio or server as in Columba.
2. Choose **Individual**, **Team member** or **Team admin**.
3. Add each person to **Contacts**, on both phones.
4. On Chats, tap the **people icon**, name the group, pick people. They tap **Join group**.

## Team admin in short

1. Admin phone: choose **Team admin**.
2. Member phone: add the admin as a contact, choose **Team member**, pick the admin.
3. Admin phone: **Team** button, check the address, **Accept**.
4. Tap **Manage** to see and change that phone's interfaces and settings.

[Full steps and what the admin can and can't change](docs/COLUMBA_TEAMS.md#teams-setting-up-and-managing-other-phones)

## Tests

On 0.9.0 the unit tests pass, and a virtual phone run passed every check. Earlier versions had a
check on a three-person group fail now and then, and the cause is not explained.

A room hub should announce no more than about once an hour
(`announce_period_s = 5400.0` in `rrcd.toml`), or relays can lose track of it after a restart.
See [Rooms](docs/COLUMBA_TEAMS.md).
An ordinary server relay (LXMF 1.3.2) was tested with the app's libraries, outside the app,
with its stamp cost set to 16.

**Not tested:** updating a real phone from an older version, LoRa and Bluetooth radios, the Wardrive map with real people on it, repeat pings with the screen off, your own room hub, two real phones, larger groups, a real out of
range delivery, a server relay from a real phone, battery use.

## Known limits

- Each message is one transmission per member. Fine for a family, slow on LoRa above about 10.
- An out of range member gets messages from a relay, or when the sender hears them again.
- If the group creator leaves, nobody can change its members.
- Groups and team setup are not in Columba's backup. New screens are English only.

## Licence

[MPL-2.0](LICENSE.md), the same as Columba. Source for every release is in this repository.
For Columba itself, see the [original project](https://github.com/torlando-tech/columba).

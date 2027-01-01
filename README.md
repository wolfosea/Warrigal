<p align="center"><img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="128" alt="Warrigal icon"></p>

# Warrigal

**Reticulum Chat. Messages, groups, rooms and calls on internet, 4G and LoRa radio, in one Android app.**

Warrigal is based on [Columba](https://github.com/torlando-tech/columba) by torlando-tech and is
not endorsed by the original project. It adds group chats, group locations, team setup and network
tools, and installs beside official Columba.

> Checked by automated tests and on a virtual phone. LoRa, Bluetooth and real phones have had
> little testing, so please don't rely on it for safety yet.

## Download

**[Latest release](https://github.com/wolfosea/Warrigal/releases/latest)**: take
`warrigal-…-arm64.apk`. Android 7 or newer.

If you have Columba Teams, install Warrigal over the top. Your identity, messages and groups are kept.

## What's added to Columba

- **Group chats** in the normal Chats list: text, pictures, files, voice messages, reactions,
  delivery counts. The creator can add and remove people, rename the group and set its icon.
- **Offline message holder** (holds messages for people who can't be reached; it does not save airtime): none, a server, the leader's phone (for camping), or server with the
  phone as backup.
- **Group locations:** a pin in the group chat opens a map of the group; share yours with the
  whole group for a set time.
- **Three profiles** chosen on first start: Individual, Team admin, Team member.
- **Control centre:** the admin sees and changes each member's interfaces and app settings.
- **Rooms:** public, club and family chat rooms on an RRC hub, under **Chats, Rooms**. Reconnects by itself.
- No group server: each member gets their own end to end encrypted LXMF copy.
- **Network tools**, history graphs and a team map.
- Its own look: Spinifex Gold theme and dingo logo.

## Guides

- [Install, group chats, locations and team management](docs/WARRIGAL.md)
- [Group protocol](docs/GROUP_PROTOCOL.md): format, signing and checks
- [Tester checklist](docs/TESTING.md): copy it, tick it, send it back
- [What's next](docs/ROADMAP.md)

## Quick start

1. Install, make a new identity, set up your radio or server.
2. Choose **Individual**, **Team member** or **Team admin**.
3. Add each person to **Contacts**, on both phones.
4. On Chats, tap the **people icon**, name the group, pick people. They tap **Join group**.

## Team admin in short

1. Admin phone: choose **Team admin**.
2. Member phone: add the admin as a contact, choose **Team member**, pick the admin.
3. Admin phone: **Team** button, check the address, **Accept**.
4. Tap **Manage** to see and change that phone's interfaces and settings.

[Full steps and what the admin can and can't change](docs/WARRIGAL.md#teams-setting-up-and-managing-other-phones)

## Tests

On 0.6.0 the unit tests pass and 20 of the 21 checks of the virtual phone run passed: group
messages, teams (including an admin's settings being sent on accepting a member), this phone as
the offline message holder, and Rooms against a real RRC hub. The Rooms check fails at its last
part: **the app does not always reconnect to a hub that has restarted**, and in one run had not
after 10 minutes.
An ordinary server relay (LXMF 1.3.2) was tested with the app's libraries, outside the app,
with its stamp cost set to 16.

**Not tested:** updating a real phone from an older version, LoRa and Bluetooth radios, your own room hub, two real phones, larger groups, a real out of
range delivery, a server relay from a real phone, battery use.

## Known limits

- Each message is one transmission per member. Fine for a family, slow on LoRa above about 10.
- An out of range member gets messages from a relay, or when the sender hears them again.
- If the group creator leaves, nobody can change its members.
- Groups and team setup are not in Columba's backup. New screens are English only.

## Licence

[MPL-2.0](LICENSE.md), the same as Columba. Source for every release is in this repository.
For Columba itself, see the [original project](https://github.com/torlando-tech/columba).

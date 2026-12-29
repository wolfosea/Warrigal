# Columba Groups

A fork of Columba with group chat and three ways to set up a phone. It installs
beside official Columba under its own app ID.

## Install

1. GitHub, **Actions**, **Columba Groups APK**, newest green run, download `columba-groups-apk`.
2. Unzip and install the `arm64` APK (the x86_64 one is for emulators).
3. Force stop official Columba while you test, so they don't both use the radio.
4. Make a **new identity** in Columba Groups. Do not import your Columba one.
5. Set up your radio and server as you did in Columba.
6. Choose **Individual**, **Team member** or **Team admin**.

Everyone in a group needs Columba Groups.

## Signing key (once, so updates install over the top)

On your laptop:

```
sudo apt install -y default-jdk-headless
keytool -genkeypair -v -keystore ~/columba-groups.jks -alias columbagroups \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Columba Groups"
base64 -w0 ~/columba-groups.jks > ~/columba-groups.b64
```

In your fork: **Settings, Secrets and variables, Actions, New repository secret**, four times:

| Name | Value |
|---|---|
| `KEYSTORE_FILE` | contents of `columba-groups.b64` |
| `KEYSTORE_PASSWORD` | the password you typed |
| `KEY_ALIAS` | `columbagroups` |
| `KEY_PASSWORD` | the same password |

Keep the `.jks` file and password safe and private. Then run the workflow again
(**Run workflow**). Until you do this, each build has a different throwaway key and
you must uninstall before updating, which erases the app's identity and messages.

## Using groups

- Add each person to **Contacts** first, on both phones.
- Chats screen, **Groups**, **New group**.
- They get an invitation in their chat list and tap **Join group**.
- Long press a message to react, see who has it, or send it again.
- The info button lists members. The admin (creator) adds and removes people.

## Teams

1. Admin phone: choose **Team admin**.
2. Member phone: add the admin as a contact, choose **Team member**, pick the admin.
3. Admin phone: **Team** button, check the address matches, **Accept**, fill in settings, send.

The member sees only theme settings. An optional PIN stops them leaving the team
by accident. It is a child lock, not security: someone can still uninstall the app.

The admin can set: relay address, one TCP
server (without IFAC passphrase), radio frequency, bandwidth, SF, CR and TX power,
announce interval, and blocking strangers. Nothing else can be changed remotely.

## How it works and what protects it

- Every member gets their own end to end encrypted LXMF copy. No group server.
- Group and team messages are ignored unless the sender's signature verifies.
- Invitations are only accepted from your contacts, and only after you tap Join.
- Only members can post. Only the creator can change the member list.
- Team settings are only taken from the admin you chose, newest first, within fixed ranges.

## Limits

- Someone out of range only gets a message from a relay they can reach, or when
  the sender's app is running and hears them again (up to 5 tries over 7 days).
- Each message costs one transmission per member. Fine for a family, slow on LoRa
  above about 10 people. The limit is 50. For public community rooms use RRC.
- Pictures are shrunk to 128 KB and files limited to 1 MB.
- If the admin leaves a group nobody else can change its members.
- Groups and team setup are not included in Columba's backup/export.
- New screens are English only.

## What has been tested

On a virtual Android phone, talking to a scripted second person over a local
network (workflow **Columba Groups phone test**):

- Create a group, invitation sent and signed, text both ways, delivery tick.
- Accept an invitation from someone else.
- Reactions both ways, voice message sent, remove and add a person.
- Notification while the app is in the background, and opening it from there.
- Messages and sending still work after the app is closed and reopened.
- Team member: join request, receiving settings, settings screen hidden.
- Team admin: accept a member and send settings.
- Send a picture.
- Three people in one group, delivery count "2 of 2".
- Leave a group, and decline an invitation.

## Not tested: check on real phones before relying on it

- Anything over LoRa or Bluetooth to a radio.
- Two real phones together, including a new identity on each.
- Larger groups, and someone being out of range.
- Sending a file, and receiving a picture or file.
- Playing a voice message, and how it sounds.
- Sending through a relay.
- Changing the radio or server settings from the admin phone.
- Battery use.

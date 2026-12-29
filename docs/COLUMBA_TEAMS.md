# Columba Teams

A fork of Columba with group chat and three ways to set up a phone. It installs
beside official Columba under its own app ID.

## Install

1. Open [Releases](https://github.com/wolfosea/columba-teams/releases) and take the newest one.
2. Install the `arm64` APK (the x86_64 one is for emulators).
3. Force stop official Columba while you test, so they don't both use the radio.
4. Make a **new identity** in Columba Teams. Do not import your Columba one.
5. Set up your radio and server as you did in Columba.
6. Choose **Individual**, **Team member** or **Team admin**.

Everyone in a group needs Columba Teams.

![Choosing a profile](screenshots/groups/chooser.png)

## Signing key (once, so updates install over the top)

On your laptop:

```
sudo apt install -y default-jdk-headless
keytool -genkeypair -v -keystore ~/columba-groups.jks -alias columbagroups \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Columba Teams"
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

## Group chats

Group chats sit in your normal **Chats** list with your other conversations.

1. Add each person to **Contacts** first, on both phones.
2. On Chats, tap the **people icon** at the top, name the group and tick who is in it.
3. Tap **Next** and choose the group relay (below), then **Create**.
4. They get an invitation in their Chats list and tap **Join group**.

In a group:
- Long press a message to react, see who has it, or send it again.
- The **(i)** button lists members. The admin (the creator) can add and remove people,
  **rename** the group and **change its icon**. Everyone sees the change.

| New group | Messages | Renamed, with an icon |
|---|---|---|
| ![](screenshots/groups/newgroup.png) | ![](screenshots/groups/added.png) | ![](screenshots/groups/renamed.png) |

## Group relay: messages for people out of reach

**A group does not need a relay.** A relay (propagation node) only holds messages for
someone who can't be reached right now.

| Choice | Good for | What you lose |
|---|---|---|
| **No group relay** | Off grid, everyone in range | Someone out of reach gets it only when your phone hears them again (up to 5 tries over 7 days, app running) |
| **Server relay** | Phones switched off or away, with internet | No use once you can't reach the server |
| **This phone is the relay** | Camping, no internet | Others must reach your phone at some point. More battery, app must stay running |
| **Server, then this phone** | Both | Can take a minute or two to switch |

- The creator chooses when making the group, and can change it later with **(i)**, **Change relay**.
- Members: joining a group with a relay makes your phone use it for **all** your messages,
  including one to one chats. The button says **Join and use its relay**. If the creator adds a
  relay later, a **Use it** button appears in the group.
- A phone has one relay at a time, so only one group can choose it. It also switches off
  Columba's automatic relay choice. You can change it back in **Settings**.
- Choosing **No group relay** later leaves members' relay setting as it is.
- The relay phone keeps up to 50 MB and can't read the messages in it.

![Choosing the group relay](screenshots/groups/grouprelay.png)

### Setting up a server relay: lower its stamp cost

A relay asks each sender to do a little computing per message (the "stamp"). Columba still
uses the older, slower stamp method, and current relay software asks for 22.5 by default.
That is many minutes per message on a phone. Set it to 16 on your relay, in `~/.lxmd/config`:

```
[propagation]
enable_node = yes
propagation_stamp_cost_target = 16
```

Restart `lxmd` afterwards. Tested with LXMF 1.3.2: at 16 the message was sent in seconds
and collected by the recipient. The same applies to any public relay that uses the default.

The phone relay works between Columba Teams phones. Apps on newer LXMF (some desktop and
other apps) may have their messages rejected by it.

## Group locations

A **pin icon** appears at the top of a group chat when location sharing is on in your
settings (**Settings, Location Sharing**) or someone in the group is sharing. The number
on it is how many people are sharing.

- Tap it for a map of the group. Tap a name to jump to that person.
- **Share my location** shares with everyone in the group for the time you pick.
- **Stop sharing** ends it.

Nothing is shared until a person taps Share on their own phone.

| Group map | How long to share |
|---|---|
| ![](screenshots/groups/groupmap.png) | ![](screenshots/groups/shareduration.png) |

## Teams: setting up and managing other phones

**Set up**

1. Admin phone: choose **Team admin**.
2. Member phone: add the admin as a contact, choose **Team member**, pick the admin.
3. Admin phone: tap **Team** on the Chats screen, check the address matches the member's
   phone, and tap **Accept**.

**Manage**

4. On the same screen, fill in only the settings you want to change and tap
   **Send to accepted members**. A member shows **Settings applied** once they have them.
5. To stop managing a phone, tap **Remove** next to it.

| Member joins | Admin accepts | Admin sends settings | Member's phone |
|---|---|---|---|
| ![](screenshots/groups/jointeam.png) | ![](screenshots/groups/asking.png) | ![](screenshots/groups/adminform.png) | ![](screenshots/groups/member.png) |

The admin can set: relay address, one TCP server (without IFAC passphrase), radio
frequency, bandwidth, SF, CR and TX power, announce interval, blocking strangers, and
whether location sharing is switched on. Nothing else can be changed remotely, and an
admin can never start sharing someone's location.

The member sees only theme settings. An optional PIN stops them leaving the team
by accident. It is a child lock, not security: someone can still uninstall the app.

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
network (workflow **Columba Teams phone test**):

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
- Group locations on the map: share and stop sharing.
- This phone as the group relay: a message left on it was collected by a second person.
- Rename a group and change its icon.

## Not tested: check on real phones before relying on it

- Anything over LoRa or Bluetooth to a radio.
- Two real phones together, including a new identity on each.
- Larger groups, and someone being out of range.
- Sending a file, and receiving a picture or file.
- Playing a voice message, and how it sounds.
- Sending through a server relay from a phone.
- Changing the radio or server settings from the admin phone.
- Battery use.

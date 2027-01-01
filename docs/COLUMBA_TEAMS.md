# Warrigal guide

## Install

1. Open [Releases](https://github.com/wolfosea/columba-teams/releases/latest) and install the newest `arm64` APK.
2. Create your identity, then set up your radio or server.
3. Choose **Individual**, **Team member** or **Team admin**.

## Group chats

Group chats sit in your normal **Chats** list with your other conversations.

1. Add each person to **Contacts** first, on both phones.
2. On Chats, tap the **people icon** at the top, name the group and tick who is in it.
3. Tap **Next** and choose the offline message holder (below), then **Create**.
4. They get an invitation in their Chats list and tap **Join group**.

In a group:
- Long press a message to react, see who has it, or send it again.
- The **(i)** button lists members. The admin (the creator) can add and remove people,
  **rename** the group and **change its icon**. Everyone sees the change.

**Updating to 0.5.0:** everyone in a group must update together. An older version can't read
the new format and shows group messages as private messages. Groups and messages are kept when the
new version installs over the old one, which needs the signing key below. If you have to uninstall,
they are lost.

The member list is signed by the admin, so any member can pass the latest one to someone who
missed a change, without the admin being in reach. Details: [GROUP_PROTOCOL.md](GROUP_PROTOCOL.md).

### Airtime, delivery and pictures

- A text of up to about 190 letters goes to each member as a single packet, without setting up a link
  first. Longer texts and anything attached use a link, as before. Delivery reports, retries and the
  offline message holder work the same way. The first text to each member after the app starts or
  changes network still uses a link, so they can reply to you. (The Kotlin network stack, not used in the released
  APK, always uses a link because it sends a single packet only once.)
- **(i)** shows, for each member, when their phone last confirmed receiving something from yours, and how
  many hops away they are. It says **hops unknown** when there is no route. Messages only left at an
  offline message holder don't count. The record starts when you install this version.
- A picture is made smaller (about 32 KB) when anyone might get it over LoRa.
- A file, voice message or picture over 32 KB asks first if it might go over LoRa. Your phone can only
  see the first hop, so on a longer or unknown route with a radio switched on it says it **may**. A
  phone with no radio of its own can't tell that a message crosses LoRa further along.

## Offline message holder: messages for people out of reach

**A group does not need one.** An offline message holder (a propagation node) only holds messages for
someone who can't be reached right now, until they collect them. It doesn't save airtime.

| Choice | Good for | What you lose |
|---|---|---|
| **No offline message holder** | Off grid, everyone in range | Someone out of reach gets it only when your phone hears them again (up to 5 tries over 7 days, app running) |
| **Server holds messages** | Phones switched off or away, with internet | No use once you can't reach the server |
| **This phone holds messages** | Camping, no internet | Others must reach your phone at some point. More battery, app must stay running |
| **Server, then this phone** | Both | Can take a minute or two to switch |

- The creator chooses when making the group, and can change it later with **(i)**, **Change offline holder**.
- Members: joining a group with a message holder makes your phone use it for **all** your messages,
  including one to one chats. The button says **Join and use its message holder**. If the creator adds a
  holder later, a **Use it** button appears in the group.
- A phone has one message holder (Settings calls it the relay) at a time, so only one group can choose it. It also switches off
  the automatic relay choice. You can change it back in **Settings**.
- Choosing **No offline message holder** later leaves members' setting as it is.
- The holding phone keeps up to 50 MB and can't read the messages in it.

### Setting up a server to hold messages: lower its stamp cost

A propagation node asks each sender to do a little computing per message (the "stamp"). Warrigal
uses the older, slower stamp method, and current relay software asks for 22.5 by default.
That is many minutes per message on a phone. Set it to 16 on your relay, in `~/.lxmd/config`:

```
[propagation]
enable_node = yes
propagation_stamp_cost_target = 16
```

Restart `lxmd` afterwards. With LXMF 1.3.2, at 16 the message was sent in seconds
and collected by the recipient. The same applies to any public relay that uses the default.

A phone holding messages works between Warrigal phones. Apps on newer LXMF (some desktop and
other apps) may have their messages rejected by it.

## Map

The Map tab shows the [Wardrive Reticulum](https://github.com/wolfosea/Wardrive-Reticulum) map.
Wardrive squares and the heat map start switched off; tick them to see them. People sharing their
location show as small figures, each in their own shirt colour. Tap one for their details.

Their locations are drawn on your phone and are not sent to the map server. The map is a web page,
so it needs internet, and the map server and tile servers see which area you look at. For the built-in
map, including offline maps, turn on **Standard Columba map** in **Settings → Map**.

## Network tools

**Settings → Network → Network tools**, or **Test link** on a person on the map.

- **On your network** lists radios that answer probes, page servers, people and message holders.
  Filter by type or connection, or search.
- **Test now** shows hops, round-trip time and, when the answer arrived by radio, RSSI and SNR for
  the last hop into your phone's radio. One-way times can't be measured.
- A radio can be tested only if it runs Reticulum with probe replies on
  (`respond_to_probes = Yes`), uses matching radio settings and has announced itself.
- **History** keeps every test on the phone for up to 30 days, with graphs for 6 hours, 24 hours,
  a week or a month. You can clear one node or everything.
- **Keep pinging** tests every 1, 5 or 15 minutes. Every minute stops after an hour. Closing the
  app stops it, and timing may drift while the phone sleeps. Pings use shared airtime.

**Settings → Network → Page loading** sets how long to wait for a page (normally 60 seconds) and
an optional size limit.

## Rooms

Public, club or family chat rooms on a hub, using RRC (Reticulum Relay Chat). Open
**Chats**, then **Rooms**.

1. **Rooms** lists hubs your phone has heard announce themselves. Tap **Connect** on one, or
   **Add a hub** and paste its address (32 letters and numbers).
2. **Connect.** The first time can take a minute.
3. **Join or make a room.** Enter the name, and the password if it has one.
4. Tap the room to chat. **✓** means the hub passed your message on.

Search finds hubs by name or address, and rooms on a hub by name or topic. Rooms are only
listed if the hub lists them.

A hub only shows by itself if it announces while your phone is connected. rrcd announces when
it starts; to announce regularly, set `announce_period_s = 5400.0` (90 minutes) in its
`rrcd.toml`. Anyone can run a hub and call it anything.

**Don't announce more than once an hour.** By default a Reticulum relay (transport node) stops
taking announcements from anything that announces more often than that. If such a hub then
drops and comes back, the relay may not find it again for hours, and phones show "No path to
the hub". Restarting the relay clears it.

Your name in rooms is the name you gave the app, unless you change it on the Rooms screen.

The app rejoins your rooms and reconnects by itself if the connection drops.
**Disconnect** stops it.

Rooms are different from groups:

| | Groups | Rooms |
|---|---|---|
| Who can read | Only the members | The hub's owner and everyone in the room |
| Needs | A path to each member, or a relay | A live path to the hub |
| Missed messages | Delivered later (with a relay) | Not replayed |
| Pictures, voice, files | Yes | No |
| Works well over LoRa only | Text does | Usually not |

Use groups for the family when camping; use rooms to meet other people.

A team admin can add a hub and room to a member's phone under **Manage**. The
member types the room password.

The chat protocol code is ported from
[Eridanus](https://github.com/torlando-tech/eridanus) (MPL-2.0).

## Group locations

A **pin icon** appears at the top of a group chat when location sharing is on in your
settings (**Settings, Location Sharing**) or someone in the group is sharing. The number
on it is how many people are sharing.

- Tap it for a map of the group. Tap a name to jump to that person.
- **Share my location** shares with everyone in the group for the time you pick.
- **Stop sharing** ends it.

Nothing is shared until a person taps Share on their own phone.

## Teams: setting up and managing other phones

**Set up**

1. Admin phone: choose **Team admin**.
2. Member phone: add the admin as a contact, choose **Team member**, pick the admin.
3. Admin phone: tap **Team** on the Chats screen, check the address matches the member's
   phone, and tap **Accept**.

**Radio and server settings**

Accepting a member sends them your radio and server settings, including any private network
name and passphrase, so both phones work together straight away. **Send my settings to
everyone** does it again after you change yours. A member connects their own radio under
**Settings → Connect my radio**, and it takes the team's settings. Typing settings in by hand is
under **Advanced**.

The first time, their phone has to be reachable, so join over internet or Wi-Fi: a radio on
different settings can't hear yours.

An RNode radio does not keep settings of its own. The app sends them each time it connects,
which is why they are copied between phones.

**Manage one member (control centre)**

4. On the Team screen tap **Manage** next to the member, then **Get current settings**.
   Their phone answers when it can be reached.
5. Change what you need: switch an interface on or off, **Edit** or **Remove** it,
   **Add interface**, or change an app setting.
6. Tap **Send**. The page updates when their phone has made the changes and answered.

**Send the same to everyone**

Further down the Team screen, fill in only the settings you want and tap
**Send to accepted members**. To stop managing a phone, tap **Remove** next to it.

**What an admin can change**

- Interfaces: server connection, radio (RNode), local Wi-Fi discovery, Bluetooth, TCP
  server and UDP, including private network name and passphrase.
- App settings: relay, delivery method, checking for messages, announcing, blocking
  strangers, largest message, location sharing switch and blur, notifications, battery
  use, passing on traffic, and public interface discovery.

**What an admin can't do:** read messages, see identity keys or passphrases, start sharing
a location, grant Android permissions or pair Bluetooth. A new radio must still be paired
on the member's phone, with **Connect my radio**.

**Safety nets:** the member's phone refuses any change that would leave no interface switched
on, makes all of a change or none of it, and puts the old interfaces back if the new ones
won't start. It can't tell that a server address is simply wrong, so take care when you
change the only connection you reach them by.

The member sees only theme settings. An optional PIN stops them leaving the team
by accident. It is a child lock, not security: someone can still uninstall the app.

## How it works and what protects it

- Every member gets their own end to end encrypted LXMF copy. No group server.
- Group and team messages are ignored unless the sender's signature verifies.
- Invitations are only accepted from your contacts, and only after you tap Join.
- Only members can post. Only the creator can change the member list: it carries their
  signature, and a member can pass it on but not alter it.
- Team settings are only taken from the admin you chose, newest first, within fixed ranges.

## Limits

- Someone out of range only gets a message from a relay they can reach, or when
  the sender's app is running and hears them again (up to 5 tries over 7 days).
- Each message costs one transmission per member. Fine for a family, slow on LoRa
  above about 10 people. The limit is 50. For public community rooms use RRC.
- Pictures are shrunk to 128 KB and files limited to 1 MB.
- If the admin leaves a group nobody else can change its members.
- Groups and team setup are not included in backup and export.
- New screens are English only.

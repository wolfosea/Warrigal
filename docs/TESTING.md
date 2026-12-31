# Columba Teams: tester checklist

Copy this, tick what worked, note what didn't, and send it back.
**Do not include passphrases, identity keys, room passwords or your location.**

Version: ______  Phone and Android version: ______  Radio: ______  Date: ______

## Setup
- [ ] Installed beside official Columba
- [ ] New identity made and name set
- [ ] Radio connects (Bluetooth)
- [ ] Profile chosen: Individual / Team member / Team admin
- [ ] The other person shows up in Contacts

## Groups over internet
- [ ] Create a group, the other phone gets the invitation
- [ ] Join, then text both ways
- [ ] Delivery count shows (for example 2 of 2)
- [ ] Reaction both ways
- [ ] Picture: send and receive
- [ ] File: send and receive
- [ ] Voice message: send, receive and play
- [ ] Notification arrives with the screen off
- [ ] Add a person, remove a person, leave, decline

## Groups over radio only (mobile data and Wi-Fi off)
- [ ] Text both ways, two phones
- [ ] Text with three or more people
- [ ] Delivery count is correct
- [ ] Voice or picture arrives. How long did it take? ______
- [ ] Longest distance that worked: ______

## Offline message holder
- [ ] No holder: group works over radio with internet off
- [ ] Server holds messages: turn a phone off, send, turn it on: the message arrives
- [ ] This phone holds messages: member A out of reach, B sends, A later reaches the leader's phone and gets it
- [ ] Server then phone: turn internet off, members switch to the leader's phone within two minutes
- [ ] Member added later sees the **Use it** button

## Rename and icon
- [ ] Admin renames the group, everyone sees the new name in Chats
- [ ] Admin changes the group icon, everyone sees it

## Rooms
- [ ] Rooms button is in the middle of the bottom bar
- [ ] Add a hub by its address and Connect
- [ ] Join a room, send and receive (a tick shows the hub passed it on)
- [ ] Password room: wrong password is refused, right one works
- [ ] Turn internet off and on: it reconnects and rejoins by itself
- [ ] Leave a room, then Disconnect
- [ ] Over LoRa only, if the hub is reachable: does it connect? ______

## Updating to 0.5.0 (do all phones in a group together)
- [ ] Old groups and messages are still there after updating
- [ ] Admin opens the app first: members keep working without a new invitation
- [ ] Text and reactions both ways after updating
- [ ] A phone left on the old version: what does it show? ______
- [ ] Rename the group while one member is off, then that member sends: they catch up

## Rooms: name and finding hubs (0.6.0)
- [ ] Your app name is already filled in on the Rooms screen
- [ ] Restart your hub with the phone connected: does it show under heard hubs? ______
- [ ] Search finds a hub by name and by address

## Team radios (0.6.0)
- [ ] Accept a member over internet: their server connection appears by itself
- [ ] Member taps **Settings → Connect my radio**: does it end up on the admin's settings? ______
- [ ] With internet off, do the two radios hear each other? ______
- [ ] A team PIN set earlier is still asked for after **Send my settings to everyone**

## Single packets, delivery details and large files
- [ ] Over radio only: a short text arrives and shows delivered
- [ ] Over radio only: a short text to someone switched off reaches them later through the message holder
- [ ] Both ways with a phone still on 0.6.0
- [ ] (i) shows a last delivery time and a sensible hop count for each member
- [ ] A photo sent over radio arrives, and is small
- [ ] A large file over radio asks first; "Don't send" sends nothing

## Group locations
- [ ] Pin icon appears in the group chat
- [ ] Share my location, others see you on the group map
- [ ] Tapping a name jumps to that person
- [ ] Stop sharing, you disappear from their map
- [ ] Works over radio only

## Out of range and recovery
- [ ] One phone off, message sent, phone on again: did it arrive? After how long? ______
- [ ] Through a relay
- [ ] Messages still there and sending works after restarting the phone

## Teams
- [ ] Member asks to join, admin sees it and the address matches
- [ ] Admin accepts and sends settings, shows "Settings applied"
- [ ] Manage: member's interfaces and settings appear after "Get current settings"
- [ ] Manage: add a server connection, then switch the radio off and on again
- [ ] Manage: switching every interface off is refused
- [ ] Member only sees theme settings
- [ ] Relay, server and radio settings really changed on the member's phone
- [ ] Exit PIN is asked for when leaving

## Battery
Start ____ % at ______, end ____ % at ______

## Problems
What you did, what you expected, what happened:

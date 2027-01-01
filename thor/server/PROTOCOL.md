# The server for ICO Dual Screen

One Python program without dependencies (`hub.py`, 3.11+) behind a web server that adds TLS. It does two things:

- **`/rooms`**: others in the same room, as figures of light. Live players in groups of up to 8 (6 players, the rest walks of earlier).
- **`/coop`**: carries the two-player game between two players who share a code.

`/status` answers how many are online. All messages are binary WebSocket messages, little-endian; the first byte is the kind. The app
sends the first message; version is 1 on both paths.

## The rooms

| From the app | | |
|---|---|---|
| 1 | hello | u8 version |
| 2 | move | MOVE, at most 15 a second |
| 3 | my walks | u32 each: numbers of kept walks that are the player's own, so that they are not shown to them |
| 4 | away | in a scene, a menu or a game together: others no longer see the player, and nothing is sent to them |
| 5 | wish | u8 1 no spoilers, 2 others at once, 3 no spoilers but players who are there at once. Only to a server that said it takes this; at any time, the last one holds |

| To the app | | |
|---|---|---|
| 1 | welcome | 2 bytes name, u16 online, u32 the number this walk would be kept under, u8 1: takes a wish (missing from older servers) |
| 2 | join | u16 id, 2 bytes name, u8 0 a player, 1 a walk of earlier |
| 3 | leave | u16 id |
| 4 | state | u8 count, then id and MOVE of each; five times a second |
| 5 | refused | u8 1 version, 2 full |

**MOVE** (24 bytes): three f32 for Ico's place, u8 turn (256 a full one), u8 how (1: Yorda is there, 2: hand in hand), u8 room, u8 speed,
three i16 from him to Yorda, u16 the sender's clock (50 a second). Nothing of the game travels.

There is no text: a name is two numbers which the app turns into words. The server drops a connection whose message has the wrong size,
a number out of range, or that sends too much.

**Kept walks** (`walks.py`): one room each, at least 8 seconds and about 15 metres, at most 3 minutes, the newest 24 of a room. They hold
places, not whose they were.

**Which, and from where:** only a walk that comes within about 15 metres of the player, on their level, and it begins about 8 seconds before it is
closest, not at the door. One room number can have parts that don't see each other (the warehouse's two floors are some 50 metres apart). When no kept
walk passes by, it looks again every 3 seconds.

**When they come:** each player has the room to themselves first; then walks come one by one, with the same wait before each. The wait is half the
room's usual stay, 5 seconds at least. The usual stay is the average of the longer half of the last 30, counted until the player goes on to another room,
without scenes and pauses, 10 minutes at most (`stays.json`: rooms and seconds only). Without any yet: the longest kept walk. Never more than 45 seconds. Nobody meets their own walks.

**What a player wishes** changes this for what they see, not for how others see them:

| | No wish | No spoilers | At once |
|---|---|---|---|
| First walk | half the usual stay, 5 to 45 seconds | the whole usual stay, 5 seconds to 5 minutes; time in a room adds up over visits | 1 second |
| The next | the same again | half the usual stay, 5 to 45 seconds | 5 seconds |
| Which | any | the slowest first | any |
| How much of it | all | not the last 15 metres before the place it ends at, as that is mostly the way out | all |
| Players who are there | at once | after the same wait as the first walk; with wish 3 at once | at once |

## The game together

| From the app, first | | To the app | |
|---|---|---|---|
| 1 | host: u8 version | 1 | code: 6 letters |
| 2 | join: u8 version, 6 letters | 2 | together: both are there |
| | | 5 | refused: u8 1 version, 2 full, 3 no such code |

After "together" the server passes each side's messages (64 KB at most, 2.5 MB a second) to the other, unread and unstored, until one leaves.
Ten wrong codes a minute from one address, then no more for that minute. A code ends with its game.

What the two apps say to each other (`ThorTogether.java`): 0 a message of the game's (`thor/native/thor_lock.c`), 1 and 2 a ping and its
answer, 3 begin, u8 how many ticks ahead the pads go. At the start the host's save state goes over (about 12 MB), then some 20 bytes a
tick each way.

## Settings (environment)

| | |
|---|---|
| `HUB_HOST`, `HUB_PORT` | 127.0.0.1, 18091 |
| `HUB_TRUST_PROXY=1` | take the player's address from `X-Forwarded-For`: only behind a web server of our own |
| `HUB_MAX_PLAYERS`, `HUB_MAX_COOP`, `HUB_PER_ADDRESS` | most players, games together, and connections from one address |
| `HUB_WALKS`, `HUB_KEEP_WALKS` | folder for kept walks (none: only in memory), and how many of each room |
| `HUB_OWN_GHOSTS=1` | tests: a player also meets their own walks |

`install.sh` sets it up as a systemd service. Tests: `python3 -B -m unittest` in this folder.

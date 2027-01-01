# ICO Dual Screen

**ICO, running natively on the AYN Thor:** the game on the top screen, and more of the castle on the
bottom one. A touch brings up save states, two-player and settings. It never pauses play.

This is an Android build of [ico-pc](https://github.com/nathanialf/ico-pc) by **nathanialf** and the **ico decompilation contributors**, which
made the PlayStation 2 game run as a normal program. It is not an emulator. The dual-screen work is by **SirTobyGirl**, made with the help of AI
(Claude Code).

[![Watch the ICO Dual Screen video on YouTube](https://img.youtube.com/vi/bBO2z_EC8c0/maxresdefault.jpg)](https://www.youtube.com/watch?v=bBO2z_EC8c0)

**Video:** [watch it on YouTube](https://www.youtube.com/watch?v=bBO2z_EC8c0). The end shows what is next: *Shadow of the Colossus*.

> Unofficial fan project, not connected to Sony Interactive Entertainment or Team Ico. No game data is included: you need your own disc.

## What it adds

- **The castle goes on below:** the picture carries on across the hinge while you play. Rather have the panel up? Switch off **Hide panel in play** in Settings.
- **Others in the castle:** people in the same room pass by as figures of light. Walks of earlier players come later, one by one, so that they
  don't give the way away.
- **Play it together:** ICO's own two-player mode over the internet. One leads Ico, the other Yorda.
- **Save states** with pictures, from the bottom screen.
- **Made for the Thor:** button prompts in your handheld's colours, stick lights, a steadier graphics driver, and a save folder you can sync with a PC.
- **A small game to play** while yours is prepared, the first time.

## What you need

- An **AYN Thor**. The app is made for it and has only been tried there.
- **Your own ICO disc** as an `.iso`, `.chd` or `.bin`/`.cue` file. The European disc (SCES-50760) is the one tested here;
  [six others](#the-seven-discs) should work too.
- About 1 GB of free space.

## Installing

1. Copy your disc image onto the Thor, for example into `Download`.
2. Download the APK from the [Releases page](https://github.com/SirTobyGirl/ICO-Dual-Screen/releases/latest) and open it.
3. Start **ICO Dual Screen** and choose your disc image. It is read once, on the device.

At each start the app asks GitHub whether there is a newer version. It says what is new, and installs it only if you say so. Your saves are
kept. You can switch this off in **Settings**.

## Why only from this page?

Launchers and app catalogues can list a port without asking the person who made it. You then don't see who made it, which device it is for or
where to get help, and donations there can go to the launcher, not to the people who made the port.

So the game does not start if a launcher or store installed or updated it. It shows a notice that leads here instead. **To put it right,**
download the APK from the [Releases page](https://github.com/SirTobyGirl/ICO-Dual-Screen/releases/latest) and install it over the top. **Do not
uninstall first: that deletes your saves.** After that, update from inside the game.

Sites that link to this page are welcome, and so is Obtainium.

## The seven discs

| Disc | Number | Tried on the Thor |
|---|---|---|
| Europe | SCES-50760 | Yes |
| Japan | SCPS-11003 | Not yet |
| Korea | SCPS-56001 | Not yet |
| North America | SCUS-97113 | Not yet |
| Asia | SCPS-55001 | Not yet |
| Preview, August 2001 | none printed | Not yet |
| Magazine demo, June 2001 | SCUS-97158 | Not yet |

## What is sent, and when

- **Online play** is off until you choose **PLAY ONLINE**, and can be switched off in **Settings**. While you walk about, it sends where Ico and Yorda are, which
  way you face and the room. You get a made-up name. Some walks are kept to be shown later as ghosts, without anything that says whose they were,
  and how long it took to go on to the next room, so that ghosts don't show you the way too soon.
  **Spoiler-free ghosts** in **Settings** makes them wait longer, sends the slowest first and leaves out the end of their walk. You are asked once which you like better.
  Players who are there at the same time still appear at once, unless you set **Live players** to wait too.
- **A game together** sends what you both press, and at the start the host's current game. Our server passes it on and keeps nothing.
- **A crash report** goes only if you press **Send** after a crash, or have chosen to always send them. **See what's sent** shows all of it: the game's log, your device's model and Android version. No saves.
- As with any online service, the server sees your internet address while you are connected. It is not kept with the walks.

## Help and thanks

- Something wrong, or an idea? [Open the form](https://github.com/SirTobyGirl/ICO-Dual-Screen/issues/new/choose). Please don't report problems with this
  version to ico-pc.
- Like it? [ko-fi.com/sirtobycreations](https://ko-fi.com/sirtobycreations)
- The game's own controls and options: [Controls](docs/CONTROLS.md) and [Options](docs/OPTIONS.md), written by ico-pc.
- Playing on a PC, Mac or phone? This version is only for the Thor. Get [ico-pc](https://github.com/nathanialf/ico-pc) itself.
- For developers: [docs/THOR_PORT.md](docs/THOR_PORT.md) and `thor/build.sh`.

## Built on

- [ico-pc](https://github.com/nathanialf/ico-pc) by **nathanialf**, which this is a fork of. Its own page thanks
  [everybody who worked on it](https://github.com/nathanialf/ico-pc#special-thanks), translators included.
- The [ICO decompilation](https://github.com/nathanialf/ico) and its contributors.
- Mesa's Turnip graphics driver.

## Licence

MIT, as ico-pc ([LICENSE](LICENSE)). The graphics driver in the app is Mesa's Turnip, also MIT. *ICO* belongs to Sony Interactive Entertainment.

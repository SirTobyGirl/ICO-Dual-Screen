# ICO Dual Screen: the AYN Thor port

Fork of [ico-pc](https://github.com/nathanialf/ico-pc) at `9eb6a3864`. Our code is in `thor/`; the hooks in upstream's files are
marked `THOR:`. App id `io.github.sirtobygirl.ico`, so it installs beside upstream's app.

## What is there

| Part | Where | State |
| --- | --- | --- |
| Panel on the lower screen: save states, co-op, settings | `thor/java/.../ThorPanelView`, `Thor` | Runs on the Thor |
| Reading the game | `thor/native/thor_live.c`, `thor_android.c` | Runs on the Thor |
| Saving a state from the panel | `thor_android.c` | Not seen to work yet |
| Stick lights, save folder, updater | `ThorLights`, `ThorSaveSync`, `ThorUpdater` | Compiled, not tried on the Thor |
| Turnip, the open graphics driver, in the app | `thor/turnip`, `thor_driver.c`, `thor_driver_rule.h`, `ThorDriver`, `ThorMemory` | Compiled, not tried on the Thor |
| The picture carried on to the lower screen | `thor/render/thor_view.c` (drawing), `thor_lower.c` (showing) | Drawing proven on the PC; showing not tried |
| Lining the screens up | `AlignActivity`, `ThorFit` | Compiled |
| Button prompts as caps in the handheld's colours | `thor/native/thor_buttons.c`, `ThorButtons` | Drawn on the PC, not seen in the game |
| Own icon, name, manifest entries | `thor/res`, `thor/AndroidManifest.xml` | Compiled |
| Mode: Performance alone, so no choice about the picture | `thor_android.c` `use_mode`; fog hook in `ZFog.c` | Measured on the Thor, see Modes |
| Upstream's technical options hidden | `thor/native/thor_menu.h`, hooks in `port/ui/settings.c` | Seen in the PC game; upstream's menu tests pass |
| Two players over the internet | `thor/native/thor_lock*.c`, `ThorTogether`, `ThorLink` | Proven between two PC games; not on the Thor |
| Others as ghosts | `thor/render/thor_ghosts.c`, `ThorGhosts` | Figures seen on the PC, client tried against a local server |
| Server for both | `thor/server` (`PROTOCOL.md`) | Tests pass; set up nowhere |
| Start check: last crash, who installed the app, then the game | `ThorGate` | Emulator, release build |
| Crash report, sent with one tap after a yes, or shared by hand | `ThorCrash` | Emulator, against a local collector |
| Only from our GitHub page: a launcher's or store's install does not start | `ThorOrigin` | Emulator, release build |
| A small game while the disc is read in | `DemoWorld`, `DemoView` | Played by a test on the PC, seen there |

## The family standard

Follows `~/DEV/Thor-Template` (PRINCIPLES.md, FAMILY.md) since 2026-12-27. `ThorSaveSync`, `ThorLights`, `ThorCrash`, `ThorSecondScreen`, `ThorLowerView`,
`AlignActivity`, `ThorLink`, `ThorDriver`, `ThorUpdater`, `ThorFamily`, `ThorButtons` and `ThorFit` are the template's, copied with only the package name
changed: change them there first. This game's own names are in `ThorConfig`, its look in `ThorTheme` (the game's menus: white, slate, slim letters, hardly a box).

- **Tabs:** MAP, SAVE STATES, CO-OP (only with a server), SETTINGS. The open one reads HIDE and puts the panel away at once.
- **Settings:** the family's rows, order and help lines. Auto updates and Feedback ask our GitHub repository (`ThorConfig.RELEASED`).
- **Asked once, never during play:** which buttons, and, with a server, being online.
- **Only the game:** upstream's Display, Effects, Graphics, Graphics driver, Touch screen and Developer pages, its version number and the rows for
  packs, dumps and reports are hidden, not removed. Picture keeps the PS2's own Brightness. `ICO_THOR_MENU=1` shows it so on the PC.
- **Still upstream's:** the disc question at the first start, its start-up screen (the title's letters and a thin bar), the achievement pop-ups.

## Modes

| | Quality | Performance (a new player's) |
|---|---|---|
| Picture | 1920 x 1080 at 16:9, 60 a second, anisotropic textures, all the game's effects | The same |
| Anti-aliasing | MSAA 4x | Off |
| Fog | 1.5 times as far | The game's own |

Measured on the Thor on 2026-12-27 (Turnip, fan and performance mode as the user has them), windmill, 10 seconds each. No other room was measured:

| | Panel up, still / walking | Picture on both screens, still / walking |
|---|---|---|
| Performance | 60 / 58 (once down to 40) | 60 / 60, the GPU at 81 / 92 % of what it can do |
| Quality | 57 (once down to 39) / 60 | **43 / 42**, the GPU full |

So nothing more fits into Performance with both screens drawn. **Only Performance is offered** (the user's choice, 2026-12-27), so the Mode row does not show.
Quality stays in the code: `ThorConfig.MODES` brings it back. Battery saver is not offered until measured.

**No lock to the display (`vsync` off, mailbox: it does not tear).** With the lock the game stayed at 30 in most runs: upstream leaves out the pictures between
the steps after a present that waited, the GPU's clock then stays at 401 MHz, and each probe comes late again. A cap of 120 reaches 64.

Graphics memory with Turnip: 550 to 710 MB, steady; about 6 GB stays free. The freeze of 2026-12-25 was Qualcomm's own driver.
"Analogue stick fix" and "East Reflector door fix" are always on: Ico runs wherever the stick points, and no door sends the two straight back.

## The picture on the lower screen

The game's frame is recorded once and drawn from a list. For the lower screen a copy of that list is made whose projections look
further down (`moveMatrix`: the window's y less `rows * w`), and it is drawn into textures of its own just before the top picture.
Nothing of the game runs twice, and the top picture is the same byte for byte with the lower one on or off
(`rd_replay_tool` with and without `ICO_THOR_LOWER=1`, four frames).

- **Checked by overlap:** moved down 100 rows, the picture must equal rows 100 and on of the normal one. Real frames: 0.0 to 1.9 %
  of the pixels differ, at most 0.7 % by more than 8 of 255 (the glow, which reads the whole picture). Test switch
  `ICO_THOR_VIEW_Y=<rows>` of upstream's replay tool.
- **What the game leaves out:** it does not draw boxes outside the picture. `thor_view_reach` (`GsBase.c`) moves the lower edge of
  that test and of the shadows' clip box down while the lower picture is on; at 1 both are upstream's. Upstream's `gsb_cull`,
  `rd_gsbase` and `shadow_clip` tests pass.
- **Left out below:** menus, text, film bars (the film bars go from the top picture too while the lower one is on).
- **Not looked at yet:** reflections (pool, puddle) keep their own camera; cost on the Thor.
- **Showing it:** a second Vulkan swapchain, shown right after the top one by the same thread. It never waits: a picture that finds
  no free image is dropped.

## Speed

Windmill, standing, Qualcomm's own driver, 1920x1080, no anti-aliasing: 59.8 to 59.9 pictures a second, 11 to 12.5 ms each, GPU at
246 to 288 of 680 MHz. Not measured: walking, other rooms, Turnip, the lower picture.

**Memory on Qualcomm's own driver:** every graphics pipeline keeps about 24 MB there (135 of them: 3.3 to 5 GB), until Android ends
apps or the device hangs. That is upstream's issue 215. Turnip has no such cost by the pipeline count alone, so it is our default;
this is still to be shown on the Thor. **Do not run long tests on the built-in driver:** one hung the Thor on 2026-12-25.

Upstream gives a driver up after one start that ended before 300 pictures, also when the player only closed the game early; a player
was left on the built-in driver that way, or so it looks (report DSWHR, build 13166: 5 GB, ended by Android). Ours gets three such starts
in a row, comes back with every update, and when the settings are lost (`thor_driver_rule.h`, test `thor/tools/driver_rule_test.c`).
The log's line "thor: graphics driver" says why a start has the driver it has. `ThorMemory` warns at 2 GB of graphics memory and
closes the game at 45 % of the handheld's memory. Neither has been seen on a Thor yet.

## Playing together

ICO has a two-player mode of its own: the second pad leads Yorda. Both devices run the whole game and send each other only what is
pressed (`thor_lock.c`), so both must do exactly the same from the same moment on.

1. The host's game goes to the pause menu by itself and saves into the spare state slot. That file and the host's memory card files
   go over; both load the state. While the guest's game cannot load, as between two rooms, it goes on and tries again for a minute.
2. From then on each tick waits for the other's pad. Pads are sent some ticks ahead, as many as the way takes (measured with eight
   pings). Without the other's pad the game stands still, after half a minute it gives up.
3. Every 32 ticks both compare a sum of the random numbers, the room and where everything is. Three differences running, and the host
   sends its state again.
4. The guest plays with a card folder of its own (`thor-together`); theirs is never touched. After the end they are back at the title.

- **Why it holds:** two runs with the same presses leave the game's own data identical; only addresses and handle numbers differ.
- **Seen on the PC:** pairs in rooms 9, 14, 18 (through the door to 10), 20, 22, 25, 27 and 28, with 0 to 70 ms on the way, another
  language, another picture reach and fog on one side: no difference. The longest four ran 6800 ticks (nearly four minutes, 213 checks)
  on random presses; two of them went through a game over, the host's save from the card, and back to the title. Four more had Shadows
  about them all along. A press spoiled on purpose is noticed within 32 ticks and put right by one new state.
- **Joining** was tried from play, from the title, from the opening and in a doorway.
- **Limits:** a state fits only the same build on the same kind of device, so a PC and a Thor cannot play together. Save states and
  settings are locked meanwhile.
- **Not seen yet:** two Android devices, Yorda carried off by a Shadow, an hour of play.

The page CO-OP is only there in a build with a server: `-PthorServer=wss://...`; a debug build also reads `files/thor-server`.

## Ghosts

Off until the player answers PLAY ONLINE, or turns "Online" on. Sends where Ico and Yorda are five times a second, to a server that passes it on to
those in the same room; walks of earlier come one by one, after half the time a room usually
takes (`thor/server/PROTOCOL.md`). Who is online is asked once whether ghosts should come spoiler-free or right away (setting `spoiler-free`, the row under Online; `live-late`, "Live players", makes players who are there wait too);
until then they come as before. `ThorFamily.java` has that row here only, not yet in Thor-Template. The figures are dots of light added into the game's own list
of effects (`dl_Swap`), hidden behind walls by the depth test. They are blended, not added up: added
light made a white blob of them in bright rooms (seen on the Thor, 2026-12-30). Outside the figures the picture is the same to the byte.
Nobody is shown in scenes, menus or a game together.

## No map

There was one, with where Yorda and the Shadows are. It took the game's mystery away and was taken out before the first release. In play the lower screen shows the
castle; the panel comes with a touch.

## Pictures that are owed

The renderer may leave the last picture's copy (DISPLAY) undrawn and draw it when the next frame's motion blur reads it (`rd_present_scene.c`). The lower
picture is drawn in between, with textures of its own: it must leave that debt alone (`thor_view_inside()` there), or the blur mixes in an old picture for good (seen on
the Thor, 2026-12-30). `ico-build/tools/debtgame.sh` counts the copies on the PC, with the lower picture and without: the same number is right. Test with the motion
blur **on**, as on the Thor. Open: water below the hinge can show upright stripes, as it mirrors a part of the top picture that is not there.

## Before the game, and releases

- **Android's bars** are hidden by `ThorBars`, again at every return to the front; SDL's own way can't hide them twice. Seen without it: the swipe line and a shrunken picture, started from Cocoon.
- The icon opens `ThorGate`, before the game's libraries load. Upstream's `IcoActivity` has no icon of its own and can't be started from outside: tests start
  `io.github.sirtobygirl.ico/.ThorGate`.
- A crash is asked about once. The report is the reason Android gives and the start and end of `logs/ico-pc.log`, with the device's folders taken out; never a
  save. It goes to the crash collector (`-PthorReports=https://...`; its `PORTS` has to know `ico-thor`). An error the game ended itself for is not asked about.
- Held up: installs and updates through a catalogue. Not held up: Android's own installer (browser, file manager), adb, Obtainium, the app's own update.
  Test: `adb install -i <any installed app> x.apk`. Never tell players to uninstall: it deletes their saves.
- `thor/build.sh` makes the APK for players, `thor/release-apk.sh` publishes it (only with the user's yes). The key is the one of every build so far.

## Trying it on the PC

`thor/tools/panel/look.sh OUTFOLDER` draws the lower screen's pages through stand-ins for Android's drawing.
`ICO_THOR_GHOST=1` puts a test figure beside Ico, `=stand` one that stands still. `ICO_THOR_LOCK=host:PORT` and `join:PORT` make two PC games play together;
`thor/tools/lockstep.py` sits between them with a delay or a spoiled press, `together_peer.py` stands in for one of them.


`rd_replay_tool` draws a frame dump; the game writes them unseen with `SDL_VIDEODRIVER=offscreen` and, in `ico-pc.ini`,
`use_iso=1`, `ticks`, `dump_every`, `dump_from`, `dump_dir`, `start_stage`. `ICO_THOR_REACH=3.4` lets the PC game draw as far down
as the Thor's.

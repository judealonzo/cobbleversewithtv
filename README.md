# JudeTV — a synced smart TV for Minecraft 1.21.1 (Fabric)

Current version: **JudeTV OS 1.10** (mod `1.10.0`). From 1.8 on, JudeTV **updates itself from
GitHub releases** (see [Updates](#updates-publishing-a-new-version)). The mod id is still `pixeltv` so TVs placed
with earlier builds keep working (`/give @s pixeltv:tv`, `/give @s pixeltv:remote`).

A placeable **3×2 TV** with its own TV operating system and a **YouTube app** you drive with a
remote (or a game controller, or your keyboard). Everything on the screen is **owned by the
server**: every player near the TV sees the same menu, the same highlighted tile, the same video
at the same second.

---

## What's in it

| Feature | How |
|---|---|
| 3×2 TV block, tilts forward/back (−15° to +35°) | **Settings → Screen tilt** on the TV |
| Mining | Fastest with a pickaxe; anything else (or your hand) mines it at normal speed, and it always drops |
| Hangs on a wall automatically, stands on a foot otherwise | Looks at the block behind the TV |
| TV OS with a side rail (Home, Settings) | Home: big preview of the picked app + app dock along the bottom. Settings: theme, tilt, remote lock, about (+ all the controls). Volume is on the remote |
| Settings need OK to edit | Up/Down picks a row, **OK** starts editing, ◀ ▶ change it, OK or Back finishes. Left (not editing) goes back to the side menu |
| Home screen | Big preview + name/description on top, dock at the bottom (the selected app pops out and pushes the others aside) |
| Continue watching (YouTube) | With **YouTube** picked in the dock, a small row of your YouTube history (with how far you got) takes the place of its description. **Up** goes into it, ◀ ▶ pick, **OK** resumes, **Down** goes back to the apps |
| Themes (launcher only) | **Interface (Default)** slate black & white, **Trainer** (flat blue/yellow/red), **Midnight**. Apps keep their own look |
| App launch animation | Selected tile zooms, screen dips to black, app fades in |
| CRT switch-off | Power off collapses the picture to a bright line, then a dot |
| YouTube app | YouTube's own dark TV look. Home rows, Search (on-screen keyboard + real keyboard), History, Settings (Autoplay, Captions), player with seek / up next / **CC** |
| Hide the player bar | **HIDE** on the remote (X on the keyboard, Select on a controller) hides/shows the YouTube progress bar and buttons |
| Notifications | Small cards in the TV's top-right corner ("Steve turned the TV on", "Alex is playing …"). They slide in from the right, stack up to three (newest at the bottom, the oldest leaves), and slide back out after a few seconds. **HIDE** closes them straight away, for everyone watching |
| Captions | **CC** on the remote (C on the keyboard), the CC button in the player, or YouTube → Settings |
| Volume bar | Slides down from the top while the volume changes, then slides back up |
| Weather app | The real weather of your world at the TV: condition, temperature for the biome, in-game time and day, moon phase, the Cobblemon **Moon Ball** catch bonus for tonight's moon, and an exact 6-hour forecast from Minecraft's own weather timers |
| AniHost app | Opens <https://anihosts.xyz> (anime, no ads) on the TV, browsed with your mouse and keyboard in fullscreen (opening it, or opening the remote while it's on, goes straight to fullscreen); everyone near the TV sees the same page and the same moment of the episode (see "Website apps" below) |
| Placeholder apps | Arcade and Web open a "coming soon" screen |
| Right-click menu | Open remote · Zoom to TV · Fullscreen · **TV Settings** · **Reload picture** · Done |
| TV Settings (just for you) | In the right-click menu: **My own volume: on/off** (+ **My volume** slider while it's on) · **Zoom dimming** · **Picture: 1080p / 720p** · **Shader picture fix: on/off**. Saved in `config/pixeltv-client.json`, used on every TV |
| My own volume | In TV Settings: turn **My own volume** on and pick a level that only you hear (on every TV, saved in `config/pixeltv-client.json`). Others still hear the TV's volume. Turn it off to go back to the TV's volume. The TV's mute still mutes it |
| Zoom to TV | Turns your camera to the screen and narrows the view so the TV fills ~70% of it, and dims the room around it (right-click → TV Settings → **Zoom dimming**, your view only) |
| No block outline | The black selection box isn't drawn over the TV (the crack animation still shows while you mine it) |
| Fullscreen | The TV picture fills your game window |
| TV Remote item | Right-click a TV to watch; sneak + right-click to pair; right-click the air to use the paired TV |
| Crafting | **TV:** stone across the top and both sides, a glass pane in the middle, iron–redstone–iron along the bottom. **Remote:** 1 redstone + 1 button (any kind) + 1 iron ingot, in any arrangement |
| Owner lock | **Settings → Who can use the remote**: Everyone / Owner only (owner + server ops can change it) |

---

## Requirements

* Minecraft **1.21.1**, Fabric Loader **0.16+**, **Fabric API**
* **MCEF 2.1.6** (Minecraft Chromium Embedded Framework, by CinemaMod, LGPL-2.1) — <https://modrinth.com/mod/mcef>
  * **Bundled inside the JudeTV jar** (Fabric jar-in-jar, unmodified), so players only install JudeTV
    and Fabric API. Having MCEF installed separately as well is fine: Fabric loads the newer one.
  * Needed **on every player's client** to see the picture (it's the in-game web browser that plays YouTube).
  * **Not** needed on a dedicated server. Without MCEF the TV still works; it just shows an "Install MCEF" picture.
  * On first launch MCEF downloads Chromium (~100 MB) and shows a progress screen.
* The **server** needs internet access (it runs the YouTube searches so everyone gets identical results).

## Updates (publishing a new version)

JudeTV 1.8 and later keep themselves up to date from this GitHub repository's **releases**.
Nobody has to swap jars by hand any more.

**To publish an update** (from the GitHub website, no PC needed):

1. Edit the files on GitHub (or push from your PC). Every push to `main` is built by GitHub
   Actions as a check; a red ✗ on the commit means it doesn't compile.
2. Publish it, either way:
   * **Releases → Draft a new release** → *Choose a tag* → type a new version like `v1.9.0`
     (higher than the last one) → **Publish release**. The *Build & release JudeTV* action
     builds `judetv-1.9.0.jar` and attaches it to the release a few minutes later.
   * or **Actions → Build & release JudeTV → Run workflow**, type `1.9.0`, and it builds and
     publishes the release in one go.
3. That's it. The version number comes from the tag; you don't need to edit `gradle.properties`.

A **pre-release** (tick "Set as a pre-release") is ignored by the updater, so you can test a
build yourself first (download its jar from the release page) and then untick it.

**What players see:**

* Games look for a new release when they start and every 30 minutes, and download it in the
  background.
* The **TV screens switch to the new version at once**: the TV OS look, the apps, the website
  fixes (ad removal, captcha handling, …) are web files, so those changes need no restart. (If
  a release changes what the TV page needs from the mod, bump `assets/pixeltv/web/api.txt`;
  then the new screens wait for the restart instead.)
* On the **main menu** a popup says *"JudeTV 1.9.0 is out"* with **Install / Later**. In a world
  a toast plus a chat line with an **[Install]** link appear instead (or type `/judetv update`).
  Install puts the new jar next to the old one; when Minecraft closes, the old jar is deleted
  and the new one takes its place. The next start runs the new version and says "JudeTV updated".
* Java changes (blocks, networking, rendering) can't be swapped into a running game, so those
  take effect on the next start. That's a Minecraft/Java limit.
* `/judetv check` looks for an update now, `/judetv version` shows what's running.

**Out-of-date players can't join.** While someone connects, the server asks which JudeTV their
game has; if it's older than `minClientVersion` in `config/pixeltv-server.json` (default
`1.10.0`) they're turned away with a message saying how to update (restart and click Install if
they have 1.8+, otherwise the download link). JudeTV before 1.10 can't answer, so it counts as
too old. Raise `minClientVersion` whenever a release must be had by everyone; `""` turns the
check off.

**Dedicated servers** update the same way by themselves: the new jar is downloaded and swapped
in when the server stops, so a normal restart loads it, and operators get a chat note. Turn it
off with `"autoUpdate": false` in `config/pixeltv-server.json` (players: `config/pixeltv-client.json`).

**How it stays safe:** downloads come only over HTTPS from
`github.com/<updateRepo>/releases/download/…` (default `judealonzo/cobbleversewithtv`), must match
GitHub's SHA-256 checksum, and must be a JudeTV jar (`fabric.mod.json` id `pixeltv`) whose version
matches the release tag, or they're thrown away. Anyone who can publish releases on that
repository can ship code to every player, so keep write access to people you trust.

Players need JudeTV **1.8 or newer** installed once by hand to get this; after that it's automatic.

## Building

```bash
./gradlew build          # Windows: gradlew.bat build
```

The mod jar ends up in `build/libs/judetv-<version>.jar` (with MCEF inside). Put it in `mods/` together with Fabric API.

To test in a dev client: `./gradlew runClient` (MCEF is pulled in automatically for dev runs).

> If Gradle can't download MCEF from `mcef-download.cinemamod.com`, download the MCEF Fabric jar
> from Modrinth, drop it in a `libs/` folder, and change the two MCEF lines in `build.gradle` to
> `modCompileOnly files("libs/<that jar>")` and `modRuntimeOnly files("libs/<that jar>")`.

## Controls

**On the TV** (while "watching": right-click the TV → *Open remote*, or press **U** near a TV):

| Remote | Keyboard | Controller |
|---|---|---|
| D-pad | Arrow keys (or WASD outside the search box) | D-pad / left stick |
| OK | Enter (Space outside the player) | A |
| Back | Backspace | B |
| Home | Home / H | Start |
| Play/Pause | Space (in the player), P, K | X |
| −10s / +10s | J / L, comma / period | LB / RB |
| Volume | + / −, PageUp / PageDown, mouse wheel | LT / RT |
| Type | Just type in the search box; `/` or T jumps to search | Y |
| Captions | C | Right stick click |
| Hide player bar | X | Select / Back |
| — | **Z** zoom to TV · **F** fullscreen · **Tab** show/hide remote · **Esc** close | Left stick click = show/hide remote |

The same list is on the TV under **Settings → About**.

You can also click the buttons on the on-screen remote.

## How the multiplayer sync works

1. **One source of truth.** The TV's whole state (power, screen, cursor position, search text,
   lists, current video, play/pause, volume, tilt, theme) lives in the TV block entity
   **on the server** (`TvState`). Clients never change it.
2. **Every press goes to the server.** A remote/keyboard/controller press sends a packet; the
   server runs the TV OS logic (`TvOs`) and the result is broadcast with the vanilla block-entity
   update packet to everyone who can see that chunk. Late arrivals get the full state with the
   chunk. Big lists are only re-sent when they change, and a client that ever misses one asks for
   a full resync.
3. **The page only draws.** The TV OS is an HTML page rendered by MCEF (`assets/pixeltv/web/`).
   Every animation is computed from the state alone, so all players see the same frame.
4. **Video time is a shared clock, not a stream.** The server stores *"at server time T the video
   was at position P, playing/paused"*. Each client estimates the server clock (NTP-style pings,
   keeping the most precise sample) and every 250 ms nudges its YouTube player onto that line:
   big gaps get a seek, small ones a gentle 0.9×–1.1× speed change so nothing visibly jumps.
   Typically players end up within ~0.1 s of each other.
5. **Synchronised starts.** New videos, resumes and seeks are scheduled ~0.3–1.2 s in the future,
   so everyone's player has loaded before the shared start moment.
6. **Searches run on the server**, so all players see identical results in identical order.
7. Ads (if YouTube shows one) play independently per player; that player catches up automatically when it ends.

## Configuration

* `config/pixeltv-server.json` — home-screen YouTube rows (`homeShelves`), region/language, max
  remote distance, cache time, optional `youtubeApiKey` (YouTube Data API v3) if you'd rather use
  the official API than YouTube's public web search endpoint, `autoUpdate` / `updateRepo`.
* `config/pixeltv-client.json` — how many TVs may show a live picture at once, ranges for full
  volume / silence, personal volume multiplier, how much "Zoom to TV" zooms, gamepad on/off,
  the TV's browser resolution (`screenWidth` / `screenHeight`, default 1920×1080) and
  `smoothFiltering` (mipmaps + anisotropic filtering so the screen doesn't shimmer at a distance),
  `autoUpdate` / `updateRepo` (where updates come from).

## Slower PCs, crashes and Linux

* **The TV restarts its own picture** when Chromium's tab crashes (out of memory, or a graphics
  hiccup when alt-tabbing on some systems), stops answering for 5 seconds, or its picture stops
  updating (black or frozen) for 5 seconds. It comes back on its own and catches up with everyone
  else (log line: `JudeTV: restarting the picture of the TV ...`). The website app (AniHost) is
  checked the same way.
* When the game renders slowly (minimized, alt-tabbed or lagging), JudeTV gives Chromium extra
  turns from the game tick so the TVs don't stall.
* A TV isn't restarted any more when a lagging player's game reloads the chunk it's in.
* **Less lag:** a TV you can't see (behind you, out of view) keeps playing, but its pictures
  aren't copied into the game until you look at it again. The screen's mipmaps are only rebuilt
  when the picture actually changed (a still menu costs nothing). The website clean-up does
  less work per page change.
* **Picture: 1080p / 720p** in the right-click menu → TV Settings (just for you): 720p is much lighter if the TV
  makes your game lag. The TV's picture restarts at the new size.
* If TV pictures still crash, go black or freeze (seen on some Linux setups and older GPUs), set
  `"browserGpu": false` in `config/pixeltv-client.json` and restart Minecraft: the TV browsers
  then draw on the CPU. On a slow PC also try `"screenWidth": 1280, "screenHeight": 720` and
  `"maxActiveTvs": 1`.
* Volume: the YouTube player starts muted and is set through YouTube's own volume control, and
  any player that puts its volume back up (YouTube or a website's) is turned straight back down,
  so there are no more split-second bursts of full volume.

## Picture quality

* The TV's browser renders at **1920×1080** by default (was 1280×720), and YouTube picks its
  quality from that. Lower it in the client config if a PC struggles; raise it to 2560×1440 if you like.
* The screen texture gets mipmaps and anisotropic filtering, so it stays sharp and doesn't sparkle
  from across the room or at an angle.
* **Frame rate:** MCEF's Chromium draws off-screen pages at a fixed **30 frames per second**, and
  the MCEF build for 1.21.1 has no setting to raise it. Videos are smooth at 30 fps; 60 fps
  YouTube videos play at 30 on the TV.

## Website apps (AniHost)

AniHost (<https://anihosts.xyz>) is a real website in its own in-game browser tab, browsed with
your own **mouse and keyboard**:

* Opening it puts everyone holding the remote into **fullscreen**, and opening the remote while
  it's on goes straight to fullscreen too. There the site works like in a normal browser: move,
  click, scroll, type. **Esc** leaves fullscreen (to use the remote's Home / volume, or just
  watch); **F** goes back in.
* The remote's arrows / OK / play buttons do nothing on the site. **Home**, **power**, **volume**
  and **mute** still work, and the volume bar shows over the site.
* **Back and forward** work like a browser's: the mouse's side buttons, **Alt + ←/→**, or the
  remote's **Back** button. Everyone watching goes back with you.
* **Sync:** your mouse and keyboard go to your own TV straight away and are relayed through the
  server to everyone else's TV, whose copy of the site does exactly the same (every copy is laid out 1280 × 720, so a click lands on the
  same thing). The person browsing is the *leader*: their TV also reports the page it's on, how
  far it's scrolled and the episode's time, and the other TVs line up with that (load the same
  page, seek if more than a second off, gentle speed nudges otherwise, pause while the leader
  buffers). If the leader walks away or leaves, the next player's TV takes over automatically.
* **Passwords stay private:** keys typed into a password box (or into an embedded sign-in frame)
  only go to your own TV, never to the server or other players. Signing in is per player anyway,
  since every player's browser has its own cookies.
* **Captchas:** the browser tells sites it's Chrome (MCEF normally calls itself "MCEF/2", which
  captchas treat as a bot) and keeps Chromium's normal web security on (MCEF turns it off), so
  Cloudflare / hCaptcha / reCAPTCHA checks work. Captchas are personal: clicks and keys on your
  captcha aren't sent to anyone else, and nobody else's clicks land on yours. JudeTV's scripts never
  run inside a captcha.
* **"Verify you are human" pages:** every player's TV is its own browser, so Cloudflare may ask
  some players (not others) to prove they're human. That page is mostly white, and nobody else
  can pass it for them. While it's showing (or a "verify" box on the page has been waiting for
  them for a few seconds), that player's TV says on screen: *Right-click the TV → Fullscreen, then
  tick the box.* (Log lines: `JudeTV web: the site is showing its "verify you are human" page` /
  `a captcha box on the page is waiting to be ticked`.)
* If the site doesn't load at all on someone's TV (their internet or DNS blocks it, for example),
  their TV says so on screen with the error, instead of staying white. Every page load also writes
  a short `JudeTV web: page ...` line to the log (title and the start of its text).
* Popups and new windows are blocked (a same-site "open in new tab" link opens in place).
* AniHost has no ads. JudeTV still removes fake "Please install Ad Blocker Pro" style dialogs and
  empty boxes / blank frames pinned over a page with a huge z-index, on any site, should one ever
  show up (`web/kit/pre.js` + `web/kit/clean.js`). Never the player.
  Lines starting with `JudeTV web:` in the Minecraft log say what was removed and what clicks
  landed on, to track down any that still get through.
* What can't work: DRM-protected video (MCEF's Chromium has no Widevine) and sites that block
  embedded browsers.

To add another site, add an `App` with a URL in `TvApps.APPS` (`mouse` = can use mouse and
keyboard in fullscreen, `remote` = the arrows move a highlight between links,
`web/kit/remote.js`), plus an icon in `web/icons/` and `APP_STYLE` in `web/os.js`.

## Shader packs

With a shader pack on (Iris), everything in the world goes through the pack's lighting, colour
grading and motion smoothing, including the TV. That tints the picture and makes video look
choppy. So while you're **watching with the remote open or in Zoom to TV**, JudeTV draws the
picture a second time on top of the finished frame, exactly over the TV, with its real colours
and frame rate (fullscreen was never affected). Nothing in the shader pack needs changing.
It isn't drawn if a block is between you and the screen, and each player can turn it off for
themselves under right-click → **TV Settings → Shader picture fix**. The TV also skips its picture work during Iris's shadow pass.

## Moon Ball bonus (Weather app)

The Weather app's Moon Ball card shows Cobblemon's Moon Ball catch-rate multiplier for tonight's moon: ×4 on a full moon,
×2.5 on the gibbous moons, ×1.5 on the quarter moons and ×1 on the crescents and new moon. It only
counts at night (from 6 PM, time 12000, until 6 AM); in the daytime the app shows tonight's value.
Minecraft's moon phase changes at 6 AM, so tonight uses today's phase.

## Replacing the art

Everything visual is a normal resource, so a resource pack (or editing the jar) can swap it:

* `assets/pixeltv/textures/gui/remote.png` — the on-screen remote (256×704). Its buttons are defined in
  `assets/pixeltv/textures/gui/remote_layout.json` (picture size + one box per button, in pixels
  of the picture). Redraw the remote at any size, then move the boxes to match.
* `assets/pixeltv/textures/item/remote.png`, `item/tv.png` — inventory icons (16×16).
* `assets/pixeltv/textures/block/tv_body.png` — the TV's frame, stand and bracket (64×64 atlas).
* `assets/pixeltv/textures/block/screen_loading.png`, `screen_nomcef.png`, `screen_off.png` — screen pictures.
* `assets/pixeltv/web/icons/*.png` — app icons on the home screen.

## Theming and resource packs

The TV page is served from `assets/pixeltv/web/` through Minecraft's resource system, so a resource
pack can override any of it — for example `assets/pixeltv/web/themes/trainer.css`. Themes are just
CSS variables; copy `themes/midnight.css` as a starting point and add the theme id to
`TvState.THEMES` and `TvSetting.themeName`. Themes only change the JudeTV OS screens (Home,
Settings); apps like YouTube and Weather keep their own look (`web/apps.css`).

## Adding a real app later

1. Add it to `TvApps.APPS` (set `placeholder` to `false`).
2. Give it state + button handling in `TvOs.app(...)` (the YouTube app is the example). Keep all
   logic on the server; put anything the page needs into `TvState.toJson`.
3. Add its screen to `web/index.html` and draw it in `web/os.js` (see `renderWeather`), plus an
   icon `web/icons/<id>.png` and a tile colour in `APP_STYLE`. Bump `TvSetting.OS_VERSION`.

## Project layout

```
src/main/java/com/pixeltv/       server + shared
  block/TvBlock, TvBlockEntity     3x2 multiblock, sync, YouTube requests
  tv/TvState, TvOs                 the TV's state and its OS logic (server only)
  youtube/                         search + video details (no API key needed)
  net/                             packets
src/client/java/com/pixeltv/client/
  TvClientManager                  browsers per TV, pushes state, video + volume sync
  mcef/                            MCEF (Chromium) integration, local https page server
  render/TvRenderer                draws the tilted TV and its screen
  screen/                          right-click menu, remote / zoom / fullscreen screen
  camera/TvZoom, input/Gamepad
src/main/resources/assets/pixeltv/web/   the TV OS (HTML/CSS/JS), themes, app icons
```

## Notes and known limits

* Built against Yarn `1.21.1+build.3`, Fabric API `0.116.19+1.21.1`, MCEF `2.1.6-1.21.1`.
* A few videos block playback outside youtube.com ("embedding disabled"); the TV shows a short
  message and skips to the next video for everyone.
* Age-restricted videos need a YouTube sign-in and won't play.
* YouTube changes its web endpoint from time to time. The parser is written to survive layout
  changes, but if searches break, setting a `youtubeApiKey` in the server config is the fallback.
* Each TV with a live picture is one Chromium tab; `maxActiveTvs` (default 3) limits that.
* The "Trainer" theme is an original design *inspired by* handheld monster-RPG menus; it uses no
  game artwork, logos or characters. The bundled Nunito font is under the SIL Open Font License
  (`web/fonts/nunito-ofl.txt`). The YouTube logo on the YouTube tile is YouTube's trademark.

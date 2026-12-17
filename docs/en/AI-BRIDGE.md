# `z2-ui`: letting an AI operate Android apps

Status: **stage 1 implemented in 1.0.30, stage 2 in 1.0.31, stage 3 in 1.0.32** (§10). Only the virtual display (§8) remains to be investigated.

## 1. Purpose

Make z2term an API that sits between an AI and Android apps. Using only terminal commands, an AI can read the screens of apps that offer no API of their own, tap, enter text and check the result.

- The AI repeats "look → decide → make one move → look at the result". Each call is therefore short, and output is machine-readable JSON.
- The apps do not need to cooperate. Only the screen information Android exposes through accessibility (AccessibilityService) is used.
- Any AI works: one running inside z2term, one on a PC over SSH, and later AIs that speak MCP (a common protocol for connecting AIs and tools) all use the same commands.

## 2. What was missing

The existing `z2-action` is built for "a person writes steps, saves them and replays them many times". For an AI it lacked the following (checked in the code).

| Item | `z2-action` | What an AI needs |
|---|---|---|
| Reading the screen | `inspect PACKAGE` returns only `id` / `text` / `desc`; no position, kind, tappability or hierarchy | Position, kind, whether it can be tapped or scrolled, checked state |
| Foreground app | You must already know the foreground package to read it | A way to ask what is in front now |
| Input fields | Input and password fields are excluded together with their content | Where input fields are, and their content except passwords |
| Operation | Only replaying a saved definition; no way to make a single move right away | Immediate, one move at a time |
| Text entry | No instruction | Entering text into a field |
| Images | `z2-shot` expects you to draw around an area | Save one image without interaction |
| Safety | Steps are written by a person, so the accessibility permission is enough | Permission, approval, stopping and a log for the AI |

## 3. Overview

```
AI (inside z2term / over SSH / MCP)
   │  z2-ui look / tap / type … (JSON on stdout)
   ▼
z2api bridge (the existing file hand-off)
   ▼
AI operation desk (new) ── permission, approval, stop and log decided here, in one place
   ▼
Accessibility service "z2term Android actions" (existing)
   ▼
Foreground Android app
```

- No new permission is needed; the existing accessibility service is used.
- `AndroidUiLook` reads and operates the screen. Like `AndroidUiElements` (z2-action) it checks the foreground window and package and does not enter content embedded from other apps. The differences: it reads input fields (except passwords) and returns position, kind and available operations. Capturing uses the same `takeScreenshot` as `RegionShot` and respects Android's capture interval by sharing its timestamp with the edge bar's automatic colouring.
- `z2-action` is unchanged. Saved, replayable steps stay with `z2-action`; the AI's one-move-at-a-time work goes through `z2-ui`. The two never run at the same time (while one is busy, the other answers `busy`).

## 4. Commands

Every output is one line of JSON. Success exits with 0, failure with non-zero. Failures still print `{"ok":false,"error":"<code>","message":"…"}`, so the AI can choose its next move by reason.

### 4.1 Looking

| Command | Returns | Stage |
|---|---|---|
| `z2-ui front` | Foreground package, app name, that app's level, screen size, rotation, whether locked | |
| `z2-ui look` | Elements on the foreground screen (example below). `--all` includes meaningless containers too | |
| `z2-ui look --tree` | The same with parent/child structure (`children` inside `tree`). Numbers match the flat list, so `#N` still works. Omitted containers are skipped and elements hang on the nearest listed ancestor | |
| `z2-ui look --in N` | Read only inside element N of the last `look`, so a busy screen can be read part by part within the 512-element limit | |
| `z2-ui shot [--scale 0.1..1] [--jpeg] [--stable [MS]]` | `--stable` waits until the screen stops moving (two consecutive frames nearly identical, at most MS, default 3000) before capturing (1.0.36). Save only the foreground app window to `/root/.z2term/ui/shot.png` (or `shot.jpg` with `--jpeg`, faster to write and smaller) and return `path`, image `size`, on-screen `box` and `scale`. Image (x, y) is screen (box.x + x / scale, box.y + y / scale). Everything outside the window is cut off so the notification shade and other apps are not captured. Each capture overwrites the same file; files are deleted after two minutes without calls and on stop (MCP deletes them as soon as the image is in the reply, 1.0.37) | |
| `z2-ui status` | Permission state (on/off, stopped, paused, default level, per-app levels, seconds left on approve-for, apps that are always refused) | |

Use `z2-app list` for launchable apps (there is no `z2-ui apps`). `--all`, `--tree` and `--in N` can be combined.

Example `look` output:

```json
{"ok":true,"screen":"s41","package":"org.example.app","app":"Example","size":[1080,2400],"rotation":0,
 "elements":[
  {"n":1,"role":"button","text":"Next","id":"org.example.app:id/next","box":[820,2210,220,120],"can":["tap"]},
  {"n":2,"role":"input","hint":"Search","value":"","box":[60,180,960,110],"can":["tap","type","enter"]},
  {"n":3,"role":"list","box":[0,320,1080,1800],"can":["scroll"]},
  {"n":4,"role":"check","text":"Receive notifications","checked":true,"box":[60,520,960,100],"can":["tap"]}
 ]}
```

- `screen` identifies the screen; every `look` gets a new one.
- `n` is an element number that is valid only within that `look`.
- `role` is one of `button` / `text` / `input` / `password` / `check` / `switch` / `list` / `image` / `other`, derived from the Android class name and the available operations.
- `box` is `[x, y, width, height]` in screen pixels.
- `can` lists the operations Android allows on the element. If the element itself is not tappable but a parent within eight levels is, `tap` is listed (the tap goes to that parent). Fields without a value (such as `desc`) are omitted. Disabled elements carry `"enabled":false`.
- Meaningless containers (no text, description or operation) are omitted to keep the output small; `--all` includes everything.
- Input fields report position, hint and content. **Password fields report only their kind and position, never their content.**
- Limits are 512 elements, 3000 nodes and 1.5 seconds per screen; beyond that `error:"too_many"` / `"too_large"` is returned; narrow the read with `look --in <n>` (the node and time limits stay the same).

### 4.2 Operating

Elements are addressed in one of these ways.

| Form | Meaning |
|---|---|
| `#2` | Element number from the last `look` |
| `text=Next` / `desc=Back` / `id=…` | Exact match, the same as `z2-action` |
| `text~=left` / `desc~=More` | Partial match (1.0.188): matches when it contains the part |
| `@540,1200` | Coordinates in pixels; a last resort for screens without elements |

| Command | Action | Stage |
|---|---|---|
| `z2-ui tap <element>` | Tap | |
| `z2-ui long <element> [--hold MS]` | Long-press. With coordinates (`@X,Y`), `--hold` sets how long the finger stays down (100–10000 ms, default 600, 1.0.37) | |
| `z2-ui type <element> "text" [--append]` | Replace the field's content (`--append` adds to the end); up to 4096 characters | |
| `z2-ui enter <element>` | Press the field's Enter action (search, send…); focuses the field first. Android 11 and later (`unsupported` on 10) | |
| `z2-ui key back\|home\|recents` | Android global action. `back` acts inside the foreground app, so it counts as an operation (subject to levels and approval) | |
| `z2-ui open <package\|URI>` | Open an app or a specific screen. A package can be opened at `look` or above; a URI can make the target app do something, so it counts as an operation. Returning to z2term itself is always allowed | |
| `z2-ui wait <text=\|desc=\|id=> [MS]` | Wait until the element appears (default 5000, max 30000). `#N` and coordinates are not accepted | |
| `z2-ui wait-change [MS]` | Wait until the screen changes from the last `look` | |
| `z2-ui scroll <element> up\|down\|left\|right` | Scroll by one screen, using the directional scroll of the element or an ancestor within eight levels (falling back to backward/forward). Coordinates are not accepted (use `swipe`) | |
| `z2-ui swipe X1 Y1 X2 Y2 [MS]` | Swipe by coordinates (default 300, 50–3000 ms); both points must be inside the foreground app window | |
| `z2-ui drag X1,Y1 X2,Y2 … [--step MS]` | One gesture that moves through every point without lifting (1.0.34). 2–256 points, 20–1000 ms per segment (default 100), 30 s at most; constant speed along the path. For screens where lifting the finger ends the move (puzzles, drawing) | |

**Screen after the operation (1.0.36)**: add `--shot` to an operation (`tap` / `long` / `type` / `enter` / `key` / `open` / `scroll` / `swipe` / `drag` / `noti press`) and z2-ui waits until the screen stops moving (up to 3 s, or `--settle MS` up to 10 s), captures the foreground app window and returns it under `shot` (JPEG at scale 0.5). Over MCP use `"shot": true`; the image comes with the result. The AI no longer needs a separate capture after every tap, so it thinks once per step instead of twice.

**Capture while the finger is down (1.0.37)**: add `--peek MS` to `long @X,Y` / `swipe` / `drag` and z2-ui captures the foreground app window MS after the finger touches, **before it lifts**, and returns it under `peek` (JPEG at scale 0.5; over MCP `peek_ms`). Things shown only during a touch (such as the remaining move time) are gone once the finger lifts. `held` true means the finger was still down when the capture finished. Keep MS shorter than the gesture and leave about 300 ms after it, because a capture can wait up to a third of a second for Android's interval limit. It can be combined with `--shot`.

Coordinate operations (`tap @X,Y` / `long @X,Y` / `swipe` / `drag`) return as soon as the gesture ends and carry no `changed` (1.0.34): screens operated by coordinates (games and so on) are a single drawn surface where changes cannot be detected, so watching would cost a full second every time. Check the result with `shot`.

`scroll` and `swipe` count as operations too (subject to levels and approval): some apps mark items as read just by scrolling, which would break the promise that Read only changes nothing.

There is no `key shade`: the notification shade (system UI) is never available to the AI, so opening it would let the AI do nothing.

**Rules that prevent acting on the wrong element:**

- Before an operation on `#n`, the element from the last `look` is compared with what is on screen now. If the kind, text, ID or position differs, nothing is sent and `error:"stale"` is returned. The AI can continue after another `look`.
- If the element changes right before the tap, nothing is tapped. Operations are never resent or silently turned into coordinate taps, the same as `z2-action`.
- **Always asking before irreversible buttons (1.2.67)**: tapping, long-pressing or pressing Enter on a button whose name looks irreversible (send, post, buy, pay, order, delete, transfer and so on, judged from its text, description, hint and id in 14 languages), and pressing a notification button with reply text, always asks you through a notification, even for apps set to No approval and while "Allow for N min" is active (that notification has no "Allow for N min"). Turn it off with "Always ask before buttons that cannot be undone" on the AI operation screen (on by default). From 1.2.68, a bare confirmation button such as OK, Yes or Confirm is asked the same way when the screen (or its dialog window) mentions send, buy, delete and the like ("Delete this message?" then OK). Taps by coordinates are judged by the element at that point (web links included). ⚠ On screens without elements (games, drawn surfaces) coordinate taps cannot be checked; the AI guide tells the AI to leave irreversible buttons there to you.
- A successful operation returns `{"ok":true}` as soon as it was sent (1.2.65). From 1.2.66 it also returns the element actually operated as `target` (role, text, description, hint, id; `at` for coordinates), so an AI that mixed up numbers and pressed the wrong element notices before its next step. The guide tells the AI to address anything that cannot be undone (send, post, buy, delete, close) by name (`text=` and so on), not by number. Only with `--watch` (MCP: `"watch": true`) does it also return `changed`: whether the screen changed within one second. Up to 1.2.64 element operations always watched and waited a full second when nothing changed. Check the result with `--shot`, `wait` or `look`.

### 4.2.1 Going faster: colours as text and several steps per call (1.0.38)

Most of the time goes into the AI reading an image and thinking between calls (5–10 s per step in the device log; z2-ui itself takes about 0.2 s per call). Two commands reduce how often it thinks and how much it reads. They work in any app.

| command | what it does |
|---|---|
| `z2-ui colors X,Y [X,Y ...] [--radius R] [--stable [MS]] [--hex]` | Return the colours at screen points as **names in text** (no image is saved): black, gray, white, red, orange, brown, yellow, green, cyan, blue, purple, pink. Each point is the median over a square of radius R (default 4, 0–20) px, so a highlight or an edge does not decide it. `colors` holds `{x, y, name, hex}` per point |
| `z2-ui colors --grid X0,Y0 DX,DY COLSxROWS ...` | Read points laid out in a grid. X0,Y0 is the centre of the top-left cell, DX,DY the distance between cells (may be negative). `grid` has one string per row (e.g. `["red blue green blue pink yellow", ...]`). `--hex` adds `#rrggbb`. At most 400 points |
| `z2-ui seq STEP -- STEP -- ...` | Send known steps **together in one call**. A step is a normal command without `z2-ui` (e.g. `z2-ui seq tap '#3' -- wait 'text=Done' -- tap 'text=OK' --shot`). `sleep MS` (1–10000) waits. At most 32 steps |

- `colors` needs the same level as `shot` (look). `--stable` waits until the screen stops moving first. Use it for states shown by the colour at a known place: board cells, a status lamp, a toggle without an element. Capture once to learn the layout, write the positions in the notes, and read colours from then on instead of images.
- Steps allowed in `seq`: front, look, shot, colors, tap, long, type, enter, key, open, scroll, swipe, drag, wait, wait-change, noti, sleep, if, unless, and done as the last step. It stops at the first failing step and returns `failed_step` (1-based) and each step's result so far (`steps`).
- Each step goes through the same checks and logging as a single call (approvals with `ask`, pause, instructions and stop apply per step, and `mark` → `save` records them). No new step starts after 60 s (`timeout`).
- **`seq` that decides on the phone (1.2.65)**: each AI step takes seconds of thinking. When the next step depends only on what appears, let the phone decide.
  - `if ELEMENT` runs the next step only when that element is on screen now; `unless ELEMENT` only when it is not. A skipped step is returned with `"skipped":true` (for dialogs that may or may not appear).
  - `seq --repeat N` (1–100) runs all steps N rounds. `seq --until ELEMENT` checks before each round and stops as soon as the element is on screen (`until_met`). Without `--repeat` it tries up to 100 rounds and returns `not_met` if the element never appears. The whole seq is still limited to 60 s.
  - Example: `z2-ui seq --until "text=Done" if "text=Next" -- tap "text=Next" -- wait-change 3000` keeps pressing "Next" and stops when "Done" appears, reacting far faster than an AI thinking between steps (the screen is checked every 0.1 s; `wait` and `wait-change` also check every 0.1 s instead of 0.25 s from 1.2.65).
  - Conditions and rounds cannot be written as a `z2-action` definition, so `save` refuses a `mark` range that contains them (`unsupported_step`).
- Steps that produce an image (`shot`, `--shot`, `--peek`) only as the last step: each image overwrites the same file, so earlier ones would be gone before the reply.
- **Narrower and only when changed (1.0.39)**: add `--box X,Y,W,H` (screen pixels) to `shot` or an operation's `--shot` to capture only that area (it also applies to `--peek`); smaller images are faster for the AI to read. With `--if-changed`, if the screen is the same as the last saved image (same file name, area and scale), nothing is written and only `{"ok":true,"unchanged":true}` is returned (no image over MCP). The comparison is strict: a single changed digit counts as a change, so `unchanged` means nothing visible changed. Over MCP: `box`, `if_changed`.
- **Hand repeated loops to a local script (1.0.45, AI guide)**: when "read the state, compute the next action, act, wait for the result" repeats, the AI guide tells the AI to write a small script in the terminal that calls z2-ui and runs the cycle, instead of thinking about every step. This removes the AI's round trip (5–10 s). The script stops and hands back to the AI on anything unknown (`ok` false, unexpected colours, a limit on rounds or time); pause, instruction and stop apply to every call as for the AI (it stops at once). The AI writes it only when the user asked for the repetition, says what it does before running it, and keeps it where the user can read it. It also tells the user when the app's or service's terms may forbid automated actions. There is no dedicated resident pipe (it would save only about 0.2 s per call and not the capture interval).
- **Choosing the stop check (1.0.44)**: "Catch small moving parts" in the AI operation settings (on by default) selects the stricter 1.0.42 check (small blocks too). Off means the check up to 1.0.41, the whole-screen average only, for screens with a part that never stops (such as an idle animation) that otherwise wait up to the limit every time. The AI can choose per call with `--settle-check strict|loose` (`shot`, an operation's `--shot`, `colors`; MCP `settle_check`), which overrides the setting.
- **Showing the finger trail (1.0.46)**: with "Show the finger trail" in the AI operation settings (off by default), the screen shows where the AI touches: a circle for a tap or long press, and for `swipe` / `drag` a line that follows the finger with numbered points (a point passed several times keeps only its first number). It fades about a second after the finger lifts. It is drawn in an overlay of z2term's accessibility service, so no extra permission is needed, and the overlay ignores touches, so it does not get in the way of the gestures. It is removed before every capture (`shot`, `--shot`, `--peek`, `colors`), so the images, colours and stop check the AI gets never include it (capturing waits about 0.06 s after removing it).
- **Pointing at cells (1.0.47)**: with `--cells X0,Y0 DX,DY COLSxROWS` (the same form as `colors --grid`), `tap` / `long` / `drag` / `colors` take `cCrR` (column, row, 1-based; top-left is `c1r1`) in place of points. Word n of row m of the `grid` that `colors --grid` returns is `c(n)r(m)`. A cell outside the grid is `bad_args`. Over MCP, add `cells` (`{origin, step, cols, rows}`) and put `"c3r2"` in `target` or `points`. Checks, the log and `save` use the pixels after replacement.
- **Waiting until the colours meet a condition (1.0.43)**: `colors ... --until COND [--within MS]`. z2term captures again and again without making images (about every third of a second, Android's limit) and returns the colours the moment COND holds. COND is `brighter N` / `darker N` (mean brightness of the points, 0–255), `changed` (any point's colour name differs from the first reading) or a colour name (every point has it). `--within` is the limit (1–30000 ms, default 10000). With `--stable` it also waits for the area to stop moving afterwards. On timeout the error is `not_met`, with the last colours. It replaces the AI's loop of capturing, reading the image and deciding to wait again (5–10 s per round) with a check about every third of a second. Thresholds depend on the app: the AI measures each state once with `--hex` and writes it in its notes. Example: `z2-ui seq drag ... -- colors --grid ... --until brighter 120 --within 20000 --stable`. Over MCP: `until` (one string such as `"brighter 120"`) and `within_ms`.
- **Less waiting (1.0.42)**:
  - The "has it stopped" check is stricter: besides the mean difference over the whole screen it looks at small blocks, so movement over less than a tenth of the screen (a few pieces disappearing, a small dialog, a number) still counts as moving. With `--box`, only movement inside the box counts; `colors --stable` looks only around its points.
  - `--expect-change` (`shot` and an operation's `--shot`; MCP `expect_change`): before waiting for the screen to stop, wait up to 1.5 s until it differs from the last returned image, so that a late-reacting screen does not return the old, still picture as stable. `changed` in the result tells whether it did.
  - `--grid X0,Y0 DX,DY COLSxROWS` (`shot` and an operation's `--shot`; MCP `grid`): also reads colours from the same capture and returns `grid` with the image, so no separate `colors` call is needed.
  - In `seq`, `--peek` may appear in any one step (its image is a separate file). `shot` and `--shot` remain last-step only.
  - `drag --hold MS` (0–2000, default 0; MCP `hold_ms`): keeps the finger still on the first point before moving. On screens that do not pick up a touch that moves at once, this allows a shorter `--step`. Saved macros repeat the first point to hold the same time.
- Over MCP: `colors` (`points` or `grid`: `{origin, step, cols, rows}`) and `seq` (`steps`: `[["tap", "@540,700"], ["sleep", "500"]]`).

### 4.3 Passwords and protected screens

- `type` never targets password fields (`error:"password"`). A person enters credentials.
- On screens that forbid capture (banking apps and so on, Android `FLAG_SECURE`), Android returns the image blacked out. `shot` needs Android 11 or later (`error:"unsupported"` before that).

### 4.4 Serial tabs (1.0.208)

An AI connected over MCP can use the **serial tabs** the user opened (a microcontroller or a router console at the end of a USB cable or a network relay; the network relay since 1.0.209). The AI never opens a port itself; it borrows an open tab. What it sends and what comes back both appear in that tab, so the user sees exactly what the AI does.

| MCP tool | What it does |
|---|---|
| `serial_list` | Serial tabs: number, name, whether the cable is connected, the device. `access` is `read` (read only) or `send` (may also send) |
| `serial_read` | What the tab received recently, as text (colour and cursor codes removed, line ends made `\n`). `bytes` is how many of the last bytes (1..65536, default 4000) |
| `serial_send` | Sends text and returns **only what arrived after it**. Adds Enter (CR) at the end by default (`enter: false` to leave it out). With `until` (a regular expression) it waits until that appears; without, until something arrived and nothing more came for `quiet_ms` (default 500). At most `wait_ms` (1..30000, default 3000). `raw: true` sends `\xHH` `\e` `\r` `\n` `\t` `\0` `\\` as bytes (Ctrl+C is `\x03`). `timed_out` tells whether it ran out, `matched` whether `until` was found |

- `tab` is the number from `serial_list` (= `z2-session list`) or the tab name. It may be left out when only one serial tab is open. Leaving it out with two or more gives `ambiguous_tab`, so nothing goes to the wrong device.
- The reply is cut from the tab's record of received bytes (the last 64 KiB), not from the screen: the screen changes shape with wrapping and overwriting, so the current reply cannot be taken from it. A reply too long for the record is `truncated: true`. At most 16000 characters are returned; beyond that the newest part is kept.
- **The permission is separate from app control.** Under "AI and serial" in 📜 › Automation › AI, choose Off (default), Read only, or Read and send. While Off the tools are not listed; while Read only, `serial_send` is not listed. Each call checks again and refuses with `serial_off` / `read_only`. Choose Read only when you do not want an AI to change a router's configuration. After changing it, reconnect the AI to refresh the list.
- Sending to a tab that is not connected (cable unplugged, relay unreachable) gives `not_connected`.
- Log: one line per `serial_send` in `~/.z2term/ui/log.jsonl` (tab name, bytes sent, result, time taken). The text itself is not kept (it may be a login password).
- `status` reports the current permission in `serial` (`off` / `read` / `send`).

## 5. Safety

Because the AI can tap any app, every `z2-ui` decision is made at the desk (§3), in one place. No form of `z2-ui` skips it.

⚠ **This keeps an AI from widening its reach or tapping the wrong thing by mistake; it cannot stop an AI that deliberately takes another route.** The AI has a shell, so it can also reach `z2-action` (coordinate macros), `cmd` and other tools besides `z2-ui`. If your AI has a setting for which commands it may run, allowing only `z2-ui` there makes this reliable. On the z2term side, only the following is guaranteed:

- While a `z2-ui` operation is being sent (including while waiting for approval), `z2-action` cannot start, so the approval banner cannot be tapped by coordinates.
- Notification buttons ("Allow", "Resume" and so on) are accepted only from notifications carrying an in-process token. A broadcast the AI sends under the same uid does not count as a press.

### 5.1 Off by default

Until **Allow AI to control apps** is turned on in commands › automation › **AI**, every `z2-ui` command except `status` returns `error:"disabled"`. This switch is separate from the `z2-action` permission.

### 5.2 Per-app levels

Set them under **Per-app permission** in commands › automation › AI. Apps added with "+ Add app" start at `ask`. As commands:

```
z2-ui allow org.example.notes auto
z2-ui allow org.example.shop ask
z2-ui allow '*' look              # apps not in the list
z2-ui allow org.example.notes default   # remove from the list
```

`z2-ui allow` without arguments returns the same JSON as `z2-ui status`.

| Level | Read | Operate |
|---|---|---|
| `off` | ✕ | ✕ |
| `look` | ○ | ✕ (`error:"read_only"`) |
| `ask` | ○ | Each move approved from a notification ("Allow" / "Deny") |
| `auto` | ○ | Runs as is |

- Apps not in the list follow the `*` row, which defaults to `look`.
- **z2term itself, Android settings, installers and the notification shade / quick settings (system UI) are always `off`**, so the AI cannot change these permissions or the accessibility settings, or open the shade and press an approval button itself.
- **Permissions are stored inside the app, out of the terminal's reach.** The AI runs as root in the terminal, so a file under `~/.z2term/` could be rewritten by the AI itself. This is an exception to the "text files are the source of truth" policy ([AUTOMATION-ROADMAP](AUTOMATION-ROADMAP.md)).
- `z2-ui allow <package> <level>` can change permissions too, but **widening** changes (such as `look` → `ask`) take effect only after a person approves them from a notification. Narrowing changes apply immediately.

**Approve for a while:** the `ask` notification has **"Allow for N min"** in addition to "Allow" and "Deny". Pressing it lets operations on that app continue without asking for N minutes.

- N is set under commands › automation › AI › **Approve-for duration**: 1–60 minutes, default 5. The button shows the configured duration (e.g. "Allow for 10 min").
- The grant is per app; another app asks again.
- While a grant is active, the running notification shows the time left (e.g. "No approval needed · 4 min left"). Pause and Stop cancel it.
- Lengthening the duration, like `z2-ui allow`, needs approval from a notification.
- Buttons such as "Send" or "Buy" are not detected by their words: a word list cannot be complete. Put risky apps at `ask` instead.

The `ask` notification says what will happen (e.g. "Tap 'Place order' in org.example.shop", "Enter '…' into the search field"). It waits at most 60 seconds and then returns `error:"denied"`.

### 5.3 Interrupting and instructing the AI

While the AI works, the target app is in front and z2term is behind it (§8), so a person cannot type into the AI's tab. **The running notification is the channel to the AI.**

While operations continue, the notification "AI is controlling an app (org.example.app)" is shown with three actions.

| Notification action | Effect | What the AI receives |
|---|---|---|
| **Pause** | Stops the current move and holds further operations | The next `z2-ui` call returns `{"ok":false,"error":"paused"}`; operations keep returning it until "Resume" is pressed. `look` still works |
| **Send instruction** (reply field) | Stops the current move and hands the text to the AI | The next call returns `{"ok":false,"error":"interrupted","message":"<text>"}` once; later calls are normal again |
| **Stop** | Stops the current move and turns "AI app control" off | `{"ok":false,"error":"stopped"}` until a person turns it on again in settings |

- The AI calls `z2-ui` every few seconds, so the interruption arrives as the reply to one of those calls; the AI needs no special mechanism. `z2-ui --help` tells it: "on `interrupted`, read `message` as a new instruction from the user; on `stopped`, end the task".
- The reply arrives on the next call, so a few seconds may pass while the AI is thinking. A move in progress still stops as soon as the button is pressed.
- Instructions are also written to `~/.z2term/events.jsonl` as `ui_interrupt`, so macros and `z2-when` can react.
- Pause, instruct and stop are also available as `z2-ui pause` / `z2-ui say "text"` / `z2-ui stop`; put them on an edge panel or a tile to use them without opening the notification.
- **Bar over the app (1.0.102)**: while the AI keeps operating, its next move can come before you pull down the shade and press Stop. So while the ongoing notification is shown, a small bar with ‖ (pause; ▶ resumes while paused) and ■ (end) stays on top of the operated app. ‖ acts like the notification's Pause. ■ ends the current task but, unlike the notification's Stop, keeps AI operation on (1.0.110): it stops the current move, answers the AI's next call once with `{"ok":false,"error":"ended"}` so it finishes, and removes the bar and the ongoing notification. To turn AI operation off as well, use the notification's Stop or the setting. Drag it anywhere; it shares its position with the action-macro stop bar. When an AI finger (coordinate tap, swipe or drag) passes under it, it turns faint and untouchable for a moment (the finger goes through to the app; before 1.0.113 it disappeared), and the move is sent 100 ms later. It can appear in shots, so the AI guide tells the AI not to press it. The bar ignores synthetic input (the AI's fingers). Turn it off with "Show a stop button over the app" in Command list → Automation → AI (on by default).
- **End of a task (`z2-ui done`, 1.2.61)**: when the AI has finished working in other apps it calls `z2-ui done`. The bar and the ongoing notification go away at once, a short "The AI's work in other apps is done" appears, and z2term comes back to the front (`--stay` keeps the current app, for when you want to see the result there). Up to 1.2.60 there was no end marker: the bar and the notification stayed until 2 minutes after the last call, so you could not tell whether the AI was done. `done` touches no other app, so it works after ■, pause or stop too. The ■ mark only applies to the current task: it is dropped 2 minutes after the last call or on `done`, so ■ pressed after a task has finished no longer stops the first move of the next task.
- **Telling and asking on the bar (1.2.70, requested by the user)**: while the AI works, the user is watching the phone, not the AI's chat. The bar gained two things.
  - **A scrolling line**: the bar's second line shows the operation the AI is doing (for example "Tap 'Next' in Vivaldi"), automatically. With `z2-ui tell "text"` (up to 200 characters) the AI puts its own words in front of it (for example "Opening the 3 search results in new tabs"). It stays until the next `tell` or `done`. Text that does not fit scrolls.
  - **Answering on the bar**: `z2-ui ask "question" choice1 choice2 ...` (1 to 6 choices of up to 40 characters, a question of up to 300) shows the question and the choices under the bar and waits until the user picks one. There is no time limit. The reply is `{"ok":true,"answer":"<choice>","index":N}`. An answer that is not among the choices can be written with the notification's "Send instruction" and comes back as `{"ok":true,"said":"<text>"}`. ■ gives `ended`, Stop gives `stopped`. It keeps waiting while paused. With the bar turned off it is refused with `no_bar`, and the AI asks in its own chat. The choices respond only to a real finger (the AI's finger cannot pick them).
  - **Confirmations on the bar too**: the confirmation before send, delete and the like, and the approval for apps set to Ask each time, now show Allow / Deny (and "Allow for N min") under the bar as well as in the notification. Either can be used.
  - **After allowing from the notification shade (fixed in 1.2.70)**: notification buttons do not close the shade, so the operation went ahead with the shade still open, found no foreground window and stopped with `no_window` (allowed, but nothing was pressed). After Allow, the shade is now closed and the operation waits up to 3 seconds for the app's window to come back.
  - **Folding the bar (1.2.71)**: when the bar is in the way, tap its text to fold it (tap again to open it). A folded bar is the size it was up to 1.2.69: AI operation, the app name, ‖ and ■. It stays folded for the next task. What happens when a question or confirmation arrives while folded is set in "When the bar is folded" on the AI screen: Open it for that moment (default; it folds again after the answer) / Stay folded, show a mark ("?" before the name) / Stay folded, show nothing (confirm in the notification).
  - **Fixed in 1.2.73**: dismissing the confirmation notification no longer denies while the bar shows the same question; the bar waits for your answer (up to 1.2.72 dismissing meant deny, so pulling down the shade could deny). A bar opened by a question can also be folded by tapping its text, for that question ("?" before the name).
  - **Quiet confirmation notification (1.2.74)**: when the bar opens to show the confirmation choices (not folded, or "Open it for that moment"), the notification is silent, with no sound or banner (it stays in the shade, so you can still answer there). With the bar off or staying folded (mark only / nothing), it appears as a banner as before.
- **Pulling down the shade pauses (1.0.102)**: while the ongoing notification is shown, opening the notification shade (a system window taking input) pauses. Only the moment it opens counts, so pressing Resume in the shade does not pause again. It does not pause while an approval or an `ask` answer is pending (you may pull the shade to answer). A screen the AI opened with `key recents` is ignored for 2 seconds, since on some devices it is a system window too.
- ⚠ **There is no resume command.** Only the notification's "Resume", the settings tab's "Resume" and the bar's ▶ resume, so the AI cannot lift a pause by itself. The detour of an AI with a shell making an action macro press Resume in the settings tab is closed by not letting macros operate z2term's own screen while AI operation is paused or stopped (1.0.103; after Stop, until AI operation is turned on again).
- Turning the screen off or locking it stops the current move (same as `z2-action`).

### 5.4 Log

`~/.z2term/ui/log.jsonl` gets one line per call (time, app, operation, target, result, and the time taken as `ms`). The time stamp is when the call ended, so the gap to the previous line minus `ms` is the time spent outside the call, such as the AI thinking (1.0.46). Text entered with `type` is not recorded, only its length; `look` contents are not recorded either.

## 6. Connecting an AI

| Connection | Usage |
|---|---|
| AI inside z2term | Run `z2-ui …` as shell commands |
| AI on a PC | `ssh <phone> z2-ui …` |
| MCP-capable AI | `z2-ui mcp` speaks MCP over stdin/stdout and exposes §4 as tools. On a PC, register `ssh <phone> /usr/local/bin/z2-ui mcp` as a (stdio) MCP server |

- MCP only exchanges JSON line by line, so it is written without external libraries; no license was added.
- Tools: `front` / `look` / `shot` / `tap` / `long` / `type` / `enter` / `key` / `open` / `wait` / `wait_change` / `scroll` / `swipe` / `notes` / `write_notes` / `mark` / `save` / `notifications` / `press_notification` / `status` / `guide`. They do the same as the CLI and go through the same checks, approvals and log. Pause, instruct, stop and permission changes are not tools, because they are for people.
- `shot` also returns the image, so AIs that read images can look at it directly. It defaults to scale 0.5 to keep the conversation small.
- **The guide for AIs is `z2-ui --help` (also with no arguments; 1.0.33).** z2-ui is a command for AIs, so its help is not a short note for people but a detailed guide for the AI to read (in English): every command's arguments and limits, the JSON fields, what to do for each error code, and rules of conduct (put `interrupted` first, never repeat a refused operation, never work around permissions, irreversible actions only on the user's explicit request). AIs try `--help` on unknown commands first, so they find it even when their instruction file says nothing.
- People get the same text, so you can always check what the AI is told; to read it in Japanese, ask the AI to summarise `z2-ui --help`. This document stays the source of truth; the guide is written from it for AIs. Adding a command without updating the guide fails a test (`UiBridgeGuideTest`).
- Over MCP the same guide is sent through the `guide` tool. **The connection `instructions` are now a short note only (1.0.176).** They sit in the AI's context for the whole conversation, so sending the full guide (about 33 KB) as before 1.0.176 cost that much every time, even in conversations that never operate an app.
- **The `docs` tool (1.0.176)**: given English words, it returns only the sections of the user docs (the English handbook and feature guides) that contain them. Long sections are cut down to the matching lines; `section` reads one in full. Each reply is at most about 8,000 characters. The docs are copied from `docs/en/` into the APK at build time (the internal design spec, changelog and plans are left out).
- **While AI app control is off, only `docs` and `status` are listed (1.0.176)**, because tool descriptions also stay in the context. After turning it on, reconnect from the AI to get the operation tools.
- Registration help is in 📜 › Automation › AI under "Teach z2term to your AI" (a command for an AI on this phone and one over SSH for an AI on a PC; tap to copy). There are commands for Claude Code, Codex and agy, and for other AIs a JSON snippet for the `mcpServers` of their settings file (`{"mcpServers":{"z2term":{"command":"z2-ui","args":["mcp"]}}}`; the PC one runs `ssh` with its arguments) (agy and the JSON since 1.1.63). It also shows when an AI last connected, so you can tell the registration worked.

## 7. How the AI learns an app

The AI can start without a manual, just as a person using an app for the first time reads button labels, descriptions and kinds. Feeling the way every time is slow and error-prone, though, so **what was learned is kept for next time**.

| Stage | Mechanism |
|---|---|
| First time | The AI repeats `look` → operate → `look`, exploring as it goes |
| Notes | The AI writes what it learned with `z2-ui note <package> text` (`-` reads stdin) to `~/.z2term/ui/notes/<package>.md` (e.g. "search is the magnifier at top right, `id=…/search`", "settings: ⋮ → Settings"). The first line records the app version at that time. Read them with `z2-ui notes <package>`. `look` reports in `notes` whether notes exist (`exists`) and match the current version (`current`) |
| Saved steps | Run `z2-ui mark`, operate, then `z2-ui save NAME` to save the operations that succeeded in between as a `z2-action` definition, replayed from tiles, panels or `z2-when` without the AI |
| Running macros (1.2.69) | `z2-ui run NAME [VALUE...]` lets the AI run a saved screen-action macro at phone speed, without thinking between steps. `z2-ui run` alone lists them. Before starting, the whole macro is checked: every app it touches must be set to No approval (`not_auto` otherwise); steps that press irreversible buttons ask once; for steps that cannot be checked by name (presses by coordinates, Enter in the focused field, steps generated by `run-output`), "Macros with steps that cannot be checked" on the AI screen chooses Ask every time (default) / Run without asking / Do not run. It waits up to 80 s for the result (`--no-wait` and `--status ID` exist too). Stop, ■ and turning AI off also stop the macro. The guide forbids the AI from starting `z2-action` directly, which bypasses these checks |

- Notes and saved steps are plain text that people can read and fix.
- When the app is updated (its version changes), `look` says the notes are for an older version; the AI uses them while double-checking.
- Resource IDs (`id=`) survive app updates better than labels; the guide asks the AI to prefer IDs in notes.

**Rules for saving steps (`save`):**

- Element numbers mean nothing at replay time, so an element pressed by `#N` is replaced by its resource ID, then its label, then its description, then its coordinates. Truncated labels (ending in "…") do not match the real label and are not used. A press on an input field becomes a finger tap found by ID, `tap ui id=…` (coordinates for a field without an ID, a long press or a password field), because z2-action's `click` does not look at input fields (1.0.194). A press addressed directly by `id=…` or `text=…` (the hint, for an input) is handled the same way when the last `look` showed an input there (1.0.195).
- Between operations, `wait` waits the interval that actually passed (up to 2 seconds).
- `drag` is saved as the screen-action step Drag through points (`drag px`) and replays at the same speed (1.0.35).
- Typing (`type`) and Enter (`enter`) become two lines: a finger tap on the field (`tap ui SELECTOR`, or a coordinate `tap` for a `#N` without an ID) and `type TEXT` / `enter` (1.0.193), because z2-action types into the focused field. When the field was just tapped, or is typed into again, it is not tapped again. Appending (`--append`) and text with line breaks, leading or trailing spaces or `$1` and the like are refused. On replay, `tap ui` fails when the field is not unique.
- **A range that includes an operation z2-action cannot do (appending text, scrolling, waiting for a change, opening a URI, notification buttons) is refused** (`unsupported_step`). Dropping it silently would save a different sequence with a step missing. Run `mark` again and record without it.
- An existing macro with the same name is never overwritten (`exists`), so the AI cannot replace macros you wrote.
- The record lives in memory only; it is cleared when z2term stops or by the notification's Stop. Read-only calls (`look` and so on) are not recorded.

## 8. Operating in the background

**The basic shape: z2term behind, the target app in front.**

```
Screen (front): target app ← you can watch the AI tapping
Behind        : z2term (the AI's tab, the z2-ui desk, accessibility) keeps running
Notification  : "AI is controlling an app" + Pause / Send instruction / Stop (§5.3)
```

- z2term and the AI inside it keep running in the background. `z2-ui open` brings the target app to the front, and the AI operates it from there. Split screen is not used.
- You can watch the AI's taps on the target app. Step in through the notification (§5.3).
- When the work ends, z2term does not come back to the front by itself, so the screen you were looking at is not switched without asking. To return, the AI opens z2term with `z2-ui open`.

**An app cannot be operated while it stays in the background.** Accessibility can read and tap only windows currently shown on screen; Android does not draw apps in the background, so their buttons do not exist. This is a limit of Android itself. For operations that need no screen, use:

| Means | Scope |
|---|---|
| Intents, sharing, URIs (part of `z2-ui open`) | Only what the app accepts |
| Notification buttons ("Reply", "Mark as read"…) | Only what the notification offers. `z2-ui noti list` lists notifications from apps at `look` or above; `z2-ui noti press <key> <label> [reply]` presses a button. Pressing counts as an operation (subject to levels and approval). z2term's own notifications (approvals and so on) are never listed |
| Media control (`z2-media`) | Playback only |
| Virtual display (rooted devices only) | Launch the target app on an invisible virtual display and operate it there. Launching apps on another display needs root; to be investigated |

The virtual display is left for investigation in stage 3 or later.

## 9. Limits

- On screens that expose no elements (games, apps that draw everything themselves), the AI can only read an image from `shot` and operate by coordinates with `tap @X,Y` and `swipe`; accuracy depends on the AI's image reading.
- WebView (browser screens embedded in apps) exposes elements differently depending on the app and the OS version.
- On Google Play, using accessibility for automation requires a declaration and review. F-Droid builds are not affected.
- One `look` stays within the existing 1.5-second search budget. Narrow busy screens with `--in`.
- The `z2-ui` safety measures apply as long as the AI goes through `z2-ui` (start of §5).

## 10. Stages

| Stage | Contents |
|---|---|
| Stage 1 (implemented in 1.0.30) | `front` / `look` / `status` / `tap` / `long` / `type` / `enter` / `key` / `open` / `wait` / `wait-change` / `allow`, all safety measures in §5, the log |
| Stage 2 (implemented in 1.0.31) | `shot` / `scroll` / `swipe` / `look --tree` / `look --in` |
| Stage 3 (implemented in 1.0.32) | `z2-ui mcp`, notes (§7), `mark` / `save`, pressing notification buttons (§8) |

## 11. Decisions (2026-10-18)

- The default for apps not in the list (`*`) is `look` (read only).
- `look` returns the content of input fields (except password fields).
- The command is named `z2-ui`.
- During operation z2term is behind and the target app in front; split screen is not used.
- The `ask` notification has "Allow for N min"; N is set to 1–60 minutes (default 5).

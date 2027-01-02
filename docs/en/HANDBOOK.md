# Z2Term — Getting Started Handbook

This is a friendly guide for **first-time** Z2Term users.
The deeper technical details live separately in `docs/en/DESIGN-SPEC.md`.
(日本語版: `docs/ja/HANDBOOK.md`)

---

## How to read this — let an AI read it and ask

This handbook and the design spec are long. Rather than reading from the top, **we recommend loading them into an AI and asking questions.**
Ask for what you want to do, and it will find the relevant parts and turn them into steps.

**For an AI that runs commands (Claude Code, Codex and the like), connecting it to z2term is the easiest (1.0.176).** In 📜 › Automation › AI, tap a command under "Teach z2term to your AI" to copy it, then paste and run it in the AI's terminal (once; from a PC, use the command that goes over SSH). The connected AI looks up only the sections it needs in the user docs (English), which uses less of the conversation than having it read whole documents. z2term never edits the AI's own settings files.

To hand the docs to an AI instead, there are three ways, in order of preference:

1. **For the most detail — give it the whole repository**
   Clone it and let an AI that can read files and code load the whole folder.
   It can answer from the source code as well as the docs, including fine behaviour and why something works the way it does.

   ```sh
   git clone https://github.com/orgsonai/z2term.git
   ```

2. **When the docs are enough — give it the design spec and the handbook**
   Hand these two to the AI (attach them or paste their contents). This is enough for how-to questions.
   - `docs/en/HANDBOOK.md` (this handbook: how to use it)
   - `docs/en/DESIGN-SPEC.md` (the design spec: how it works and the detailed behaviour)

3. **For a quick question — give it the GitHub URL**
   An AI that can read URLs can answer from `https://github.com/orgsonai/z2term` alone.

Example questions:

- "I want a notification when the battery goes above 80%. How do I write that with `z2-when`?"
- "What is the shortest way to SSH in from my PC?"
- "I want to add a button to an edge panel that runs my own script."

> Tips: mention the version you are using and the answers fit better (run `z2version` in the terminal).
> An AI can be wrong, so read a command once before you run it.
> To look things up inside the terminal there is `z2help`; when something does not work, try `z2doctor`.

---

## 1. What is Z2Term?

**A terminal app that runs real Linux inside your Android phone.**

- Think of the "black screen (terminal)" from a PC, now living on your phone.
- Inside, a Linux distro such as **Alpine / Ubuntu / Arch / Kali** is running.
- **No rooting (no modifying your device) required.** Just install it like any normal app.
- You can install software with `apt` or `pacman`, and use `git`, `vim`, `python`, and more.

> What it can't do: because of how phones work, `ping` and some low-level network features are unavailable
> (you can work around them with alternatives like `nmap -sT`).
>
> A file made with `ln` is a **copy** (when the execution engine is z2k / z2root). Android does not let apps create hard links
> (two names for the same content), so `ln` reports success, but later changes to one file do not reach the other.
> To share the content, use `ln -s original new-name`
> (the new name stops working if the original is deleted or renamed).

---

## 2. Installing

1. Put the APK file (`z2term-1.0.53.apk`) on your phone.
2. Allow "Install from unknown sources" and install it.
3. Open the app.

**Linux is optional (0.8.594).** The first launch opens the Android system shell. Run `z2help` to see available commands. Notifications, torch, automation and edge panels work without installing Linux. When you need Linux tools, use the notice to open Settings › Linux environment and choose an OS to download. Tapping the pinned Settings notice scrolls to that section. The notice above the terminal can be closed with ✕ and stays closed (1.0.124); the one at the top of Settings stays until an OS is installed.

> ⭐ **Alpine opening neither a terminal nor a screen is fixed in 0.8.508** (it had been there since 0.8.425). The piece that bridges USB devices called into something Alpine's foundation (musl) does not provide, so **everything you ran inside Alpine stopped before it started**. Ubuntu / Arch / Kali were never affected.
**Once one Linux OS is installed**, **three small cards** appear above the terminal (post a notification / turn on the flashlight / open the reminder guide) — the first time only. (Before 0.8.339 they also appeared before an OS was installed, where tapping them did nothing, so they now wait until the install is done.) **Tapping one runs that line as it stands** — anything half-typed is thrown away with `Ctrl-C` first, so nothing mixes in. The ✕ on the right drops a card you do not want. Once all three are gone they never come back. To see them again: Settings > Maintenance > "Show the intro again".
That's all the setup you need.

> ℹ️ **See the release page for the APK size.** The Linux OS is not bundled into the APK or downloaded again during app updates. **Installing Linux requires a network connection** to download and verify the OS from its official site. Android integration commands need no OS download. ⚠ Up to 0.8.358 there was also a ~190MB build with the OS bundled (`full`); **0.8.359 dropped it and ships one build only** (it made you choose without offering anything beyond skipping that first download).

### Checking whether a newer version is out

Settings > App info > **"Check for updates"** compares your version with the latest on GitHub. It talks to the network **only when you tap it** (there is no automatic check). If a newer version exists it shows the number.

**You can update right there (0.8.371).** The **"Download and install"** button that follows fetches the APK and takes you to the install screen. ⚠ **The final "install?" tap is always yours** — Android does not let an app replace itself silently. ⚠ **The first time**, z2term needs "Install unknown apps" (a button appears if it is missing).

The terminal has the same thing: **`z2-update`** (`--check` to only look, `--keep` to leave the APK behind, `--dir <folder>` to change where it lands, `--apk <file>` to install a z2term APK you already have). `z2-when time:daily=03:00 run 'z2-update'` looks every night (it still asks you).

The downloaded APK is **deleted once the update goes through** (and on the next start, if the app was killed mid-install). Keep it with "Keep the .apk after updating" in Settings, or `--keep`; the download folder is next to it.

⚠ **Installed from F-Droid or another store? Then it refuses** — that copy is theirs to replace, so update it there. **The F-Droid build, however it was installed** (the F-Droid app, a browser, another F-Droid-compatible store), only shows that note in the update section and is never compared with the GitHub release (1.0.124).

---

## 3. Reading the screen

```
┌───────────────────────────────────────────────┐
│ hostname [mode]   📋 📜 🔅 🔒 🔍 ⌨ 🔴 ⚙     │ ← top bar (toolbar)
├───────────────────────────────────────────────┤
│ [ archlinux ] [ + ] [ 🖥 ]                      │ ← tabs (switch between terminals / GUIs)
├───────────────────────────────────────────────┤
│                                                │
│        the terminal itself (where text shows)  │
│                                                │
├───────────────────────────────────────────────┤
│ ▾  (tap to open/close; drags over 24dp do nothing) │
├───────────────────────────────────────────────┤
│            keyboard                            │
└───────────────────────────────────────────────┘
```

**Toolbar buttons (left to right)**

| Button | What it does |
|---|---|
| 📋 | Paste text from the clipboard (**double-tap to open the clipboard history** and pick from it) |
| 📜 | Command list (tap a frequently used command to type it) + **History** (filter past commands and insert one) + **SSH connect / SFTP** + **Servers** (manage resident servers) + **Automation** (list `z2-when` rules, **add / edit** them, toggle them, read run logs, pause) (switch with tabs) |
| 🔅 | Screen-on lock (when ON, the screen won't auto-dim; the icon changes to 💡 while ON). **Double-tap for a slider that dims this app only** (for dark rooms; going home restores it, and Reset clears it any time). **The level you pick is remembered, so the app opens at that brightness next time** (press Reset to go back to normal) |
| 🔒 | Background keep-alive (while ON, the terminal keeps running even if you close the screen; 🔒 = ON, 🔓 = OFF). **While resident servers are running, 🔒 is dimmed and can't be toggled** (the servers already keep the app alive, so turning it OFF here would do nothing). Tapping 🔒 in that state opens a screen to choose **"End session only" / "Stop everything and quit"** (see below). Note: **keeping the device reachable from outside (ssh, etc.) is the job of "resident servers"**, not 🔒 (0.8.268 — 🔒 used to keep Wi-Fi at full power too, which cost a lot of battery, so it no longer does). ⚠ Even with resident servers running, **the device can be unreachable from outside right after rejoining Wi-Fi** (power save stops it answering "where I am"). This is Android's behaviour and the app cannot prevent it. **Any single outbound packet from the device fixes it**, so run `ping -c 1 <router IP>`, or put the same thing on a `z2-when wifi:connect` rule to have it recover automatically |
| 🔍 | Search the on-screen text (jump back/forward with ↑↓; **while searching, the scrollbar shows a tick for every hit** so you can see where they cluster — tap a tick to jump there; **tap in the input field to move the caret** and fix a typo in the middle). **You can search in Japanese without leaving the built-in keyboard** — text being converted appears underlined in the field and lands in the search term once you commit it (0.8.275; before that nothing changed on screen until you committed, so it looked as if typing did not work). With the OS keyboard selected the field behaves as an ordinary OS text field, as before) |
| ⌨ | Switch between the phone's standard keyboard ⇄ the in-app keyboard. **Double-tap to show/hide it; triple-tap for the size slider** (0.8.428; **two sliders — height and width** since 0.8.431). Even with the phone's keyboard, **the text being composed (before you confirm) shows inline at the terminal cursor** |
| 🔴 / ⚪ | Record a terminal log (tap to start, tap again to stop; **🔴 while recording, ⚪ when idle**; **double-tap for the details**) |
| ⚙ | Settings (**always the rightmost**; it never moves when you reorder, and cannot be removed) |

> **Reorder the buttons**: **long-press** a toolbar button to **drag it left/right and reorder**. A short description pops up above the button while held. The order is remembered. ⭐ **⚙ Settings › Display › Toolbar reorders them the same way** (0.8.509): long-press a chip there and drag it left/right. **Hold it against either edge and the row scrolls by itself**, so you can carry a button past what fits on screen in one go. That list holds **the buttons of both terminal and GUI tabs**, so you can set the GUI side without opening a GUI tab. The order is shared by both kinds of tab.

> **You can remove buttons you don't use**: ⚙ Settings → "Display" → **Toolbar** lets you tap to choose which buttons appear. The lit ones are shown. The order of a removed button is remembered, so bringing it back puts it where it was.
> ⚙ Settings is **always at the far right** — it never moves and cannot be removed.
> 🔅 screen-on lock and 🔒 background keep-alive can still be switched in **⚙ Settings › Battery and network** after you remove their buttons (from 1.2.64; before that a switch appeared in the "Toolbar" section only when the button was removed).

---

## 4. Using the keyboard

Z2Term comes with its **own in-app keyboard**.

Show or hide the keyboard by **double-tapping ⌨ in the toolbar**. The keyboard toggle strip has been removed.

### Latin (ASCII) keyboard
- Tap letter keys normally.
- **⇧ (shift)**: tap once = Shift for the next key (uppercase for letters) / tap again = keep Shift held / tap again = release.
- **Flick down (swipe a key downward) = uppercase.** e.g. flick `q` down to get `Q`.
- **Flick up / left / right = symbols** (the small green characters are the hints).
- **Long-press to repeat**: letters, numbers, arrows, space, and `⏎` (return) repeat while held. `⌫` (delete) also repeats on long-press. Version 0.8.618 restores repeat flags for preset letters, uppercase letters and symbols. Saved custom layouts are retained.
- Press `CTRL`, `ALT` or ⇧ before the target key to send a modified key. Letter shortcuts such as `Alt+b` and `Alt+f` keep their existing encoding. Arrows, Home/End, Insert/Delete, PageUp/PageDown and F1–F12 carry combinations of Ctrl, Alt and Shift; Shift+Tab sends backtab. The built-in keyboard, physical keyboard, custom layouts and special-key bar share the terminal key table. Ctrl, Alt and one-shot Shift clear after the key is sent. The receiving application determines the action.
- **Paste and emoji (English display, 0.8.281)**: the key drawn with ↕ **pastes on tap** and **opens emoji when flicked down** (the small 📋 above it and 😀 below it are the cues; flicking up also pastes, so drifting upwards does not change where you land). ⚠ **Up and down match the ESC flicks** (aligned in 0.8.397 — before that, flicking up opened emoji, so the directions were reversed from one face to the next). It sits left of `a` on the 4-direction flick style, and at **the right end of the top row (right of ESC / TAB / ⇧)** on the simple style (0.8.397 — it used to be at the bottom left, but CTRL appeared both above and below, so the two swapped places). While open, the keys are replaced by the pad and **only the bottom row (× ⌫ space ⏎ ← →) stays**, so you can delete or start a new line right after pasting. Close it with × or by pressing the same key again. The 😀 / 📋 tabs at the top of the pad switch between emoji and paste.
- **The key background turns bright green when pressed** (so you can see what you touched).
- **While you flick, the character you would get by letting go now appears in a large green square just above the key** (0.8.405). It swaps as you move, so you can check before lifting your finger. ⚠ This is now **exactly what the Japanese keyboard does** — before, only the alphabet face enlarged its own small hint, so the two faces behaved differently. The small hints printed on the key (green here, faint white on the Japanese face) are unchanged.

### Landscape keyboard
- In settings, **"Keyboard position (landscape)"** lets you choose **left / bottom / right** (in portrait it's always at the bottom).
- The **"Side keyboard width (landscape)"** slider adjusts the width when docked to a side, and the **"Keyboard height (landscape)"** slider adjusts the overall height. Bigger keys are easier to press; smaller keys give you more screen — your trade-off.
- **A bottom-docked keyboard can be narrowed too**, with "Keyboard width (bottom)" (0.8.431; 100% fills the screen, less centres it. Portrait and landscape remember their own value).

### Landscape stands the toolbar and tabs on their side (0.8.431; two columns since 0.8.433)

In landscape, **the toolbar moves into a vertical column on the left or right edge**. A landscape
screen has height to spare nowhere and width to spare everywhere, so the space is taken from the side
that has it — **the toolbar row's roughly 48dp of height goes straight back to the terminal / GUI**.

- **The tab bar stays horizontal as in portrait, along the top of the terminal / GUI beside the toolbar column** (1.0.81; before that the tabs stood
  in a vertical column too, and names stacked one character per line were hard to read). Reordering is
  the same as in portrait: long-press and drag sideways.
- **Pick the toolbar's edge under ⚙ Settings › Display › Toolbar ("Left / Right")** (0.8.433; left by default).

> To adjust it without opening Settings, **triple-tap ⌨ in the toolbar**. **Two sliders — height and width** — let you resize while watching the keyboard (0.8.431; before that only one of them was offered, and a side-docked landscape keyboard could only change its width). It is also listed under ⚙ Settings → **Tips** (0.8.430). The sliders overlay the terminal, so opening them does not resize it (0.9.1). They always appear at the top of the screen (1.2.51; before, they sat at the bottom and jumped to the top the moment a narrowed keyboard started floating). In landscape it goes down to 140dp (1.0.81; 200dp before). **The height only goes up to what fits on screen** (1.0.81): even at the top end in landscape the keyboard does not fill the screen, so there is always room left to reach the sliders.
>
> **Floating keyboard (0.9.1)**: make the bottom in-app keyboard **narrower than 100%** and it floats over the terminal. **Drag the grip on its top edge** to move it anywhere (portrait and landscape positions are remembered separately). The terminal extends to the bottom of the screen and the part under the keyboard is hidden. Back at 100% it is docked at the bottom again. GUI tabs keep it docked.

### Switching keyboard "faces" (0.8.305)

Pressing the **bottom-left key** swaps the whole set of keys. We call each set a **face**.

| Face | What is on it |
|---|---|
| **あ** | Japanese flick (kana) — only when the app language is Japanese |
| **A** | Latin (qwerty) |
| **12** | Numbers only (a keypad) |

⚠ **The key shows where it takes you, not where you are.** If it reads `12`, pressing it gives you the number face.

The **number face (0.8.305)** is for typing **runs of digits** — port numbers, IP addresses, `chmod 755`. The Latin face has a row of digits along the top, but ten keys side by side is fiddly; on the number face they are as big as kana keys. `.` `:` `-` `/` sit there too, so something like `192.168.0.20:2222` can be typed without leaving the face.

Use **Settings › Key layout (your own)** to enable faces and change their order. The accessory bar toggle and editor are in the same section.

**Flick ⏎ left to type by voice (1.0.62)**: on the built-in keyboard's default faces (Latin, romaji, kana and number), **flicking ⏎ left** does the same as the 🎤 key below. ⏎ looks the same as before; tapping and holding to repeat still send Enter. Where 🎤 cannot work (as the system input method in other apps, or in GUI tabs), a left flick also sends Enter. ⏎ on the accessory bar does not start voice input when flicked left (1.0.83; before that, the accessory bar's default keys did too).
Latin words that come out **all in capitals are typed in lower case** (1.0.63): spelled letters are recognised as `LS` but typed as `ls`. Mixed-case words such as `Git` stay as they are. Words you want in capitals, such as `README`, also become lower case, so fix them after they are typed.

**Voice command (1.0.64)**: add the **"Voice command" tile** from the quick settings Edit screen, or choose "z2term voice command" under the device's Settings › Apps › Default apps › **Digital assistant app** (then it opens with a long press of the power button and the like), and "Speak now…" appears at the bottom of the screen. What you say is recorded in `~/.z2term/events.jsonl` as a `voice` event; connect it to anything with a **`z2-when event:voice run …` rule**. The words arrive in `$Z2_WHEN_ACTION`, and the recogniser's other guesses in `$Z2_WHEN_EVENT_NAME` (separated by `|`). **It listens on the lock screen too** (1.0.74). While locked, only music, volume, time, battery, steps, the flashlight, news, weather, timers, alarms and "what can I say" run at once; calls, apps, navigation, notes, reminders, AI and your own words go on once you unlock (within 2 minutes). If you ran `voice.sh setup` before 1.0.74, run `sh ~/.z2term/macros/voice.sh setup` again (it adds the rule for what is said while locked). Pressing the tile while the phone is speaking (`z2-say`) stops the speech instead of listening. Recognition stays on the device; Android 12 and later.

**The bundled receiver voice.sh (1.0.65)**: without writing anything, start with `z2-macro install voice` and `sh ~/.z2term/macros/voice.sh setup` (Settings › Show a guide › `voice` walks you through it). "next song", "volume down 3", "set a timer for 5 minutes", "wake me up at 7", "remind me to take out the bins tomorrow at 7 am", "weather", "note buy milk", "open …" and "call …" work, and "what can I say" puts the list in a notification.

- **The words live in a word table** (`~/.z2term/voice/words-en.txt`). Open it in z2term's editor with `sh ~/.z2term/macros/voice.sh words` (1.0.67; "Save" writes it back); add ways to say something with `|` (`next song|skip it`), or leave the right side empty to turn one off. To try one without speaking: `voice.sh try next song`.
- **"open …"** (1.0.69): an app opens even when you say its name the way it sounds rather than as it is written (in Japanese, a katakana reading finds a name written in letters). **Kinds of app** — "browser", "maps", "camera", "mail", "settings" and so on — open the phone's default one. For an app that still does not open, add a line `app_names = nickname:app name|nickname:app name` to the word table and say the nickname (tables made before 1.0.69 do not have this line; add it).
- **Navigation and a place's phone number** (1.0.70): "navigate to Tokyo Station", "take me to …" and "phone number of …" open the place in the phone's map app (the route and the number are on its page for the place). Saying just "navigate" opens the listening screen again for the destination; if nothing is heard, a notification asks for it in a reply box 20 seconds later.
- **Web search** (1.0.197): "search for Tokyo Tower", "look up …" or "google …" opens the results in the phone's default browser, in a new tab (whether it is a new tab is up to the browser). The site is Google by default; write `search_url=https://duckduckgo.com/?q=` (the words go on the end) in `~/.z2term/voice/config` to change it. "phone number of …" still opens the map. Said while locked, it opens once you unlock. ⚠ If you installed voice.sh in 1.0.196 or earlier, look at `z2-macro diff voice` and then reinstall with `z2-macro install -f voice` (your word table keeps working as it is).
- The table **in the app's language** is used. Change it with `voice.sh lang ja` (en / ja / zh-CN / zh-TW / es / ko).
- **AI is off at first.** Install and sign in to a supported AI CLI, then pick one of the names `sh ~/.z2term/macros/voice.sh ai` lists with `voice.sh ai <name>`. Even then it is only asked when you start with "AI" or "question" (saying "AI …" while it is off posts a notification whose Copy button holds the line that turns it on). Change the model with `voice.sh model <name>`; empty means that AI's default.
- The weather asks wttr.in only when you say "weather". Set the place with `weather_city=London` in `~/.z2term/voice/config`.
- Your own phrases go in `~/.z2term/voice/commands.txt` as "words = command" (checked before the word table).

```sh
z2-macro install voice
sh ~/.z2term/macros/voice.sh setup      # 4 rules (voice command / voice command while locked / voice timer / steps). Steps only keeps the counter running and runs nothing
sh ~/.z2term/macros/voice.sh listen     # open the listening screen and speak (same as the tile; 1.0.75)
sh ~/.z2term/macros/voice.sh words      # open the word table
sh ~/.z2term/macros/voice.sh ai         # the AI setting and how to turn it on (off at first)
```

**🎤 voice input key (1.0.61)**: in the layout editor, set a key's action to the app action `voice_input` to make a 🎤 key (it can go on the accessory bar or on a face of your own). Press it and speak, and **what you said is typed into the tab. Enter is not pressed**, so you can check it before sending. When the whole utterance is "**enter**", "**send**" or "new line" (or the Japanese 改行 / 送信), Enter is sent; "**control c**" (or コントロールC / 中断) sends Ctrl+C. A command word inside a sentence does nothing. The key lights green while listening. **Press it again (or flick ⏎ left again) to stop.** It also ends after 10 seconds with no response from recognition, and when you leave the z2term screen. If "Speech recognition isn't responding" keeps appearing, force stop the device's recognition app (such as Android System Intelligence) in Android Settings › Apps. Recognition is the same as `z2-listen`: **on the device only**, Android 12 and later. The first press asks for microphone access. It works in terminal tabs (it does nothing in GUI tabs).

### Japanese / kana-kanji conversion
- When the bottom-left key reads **"あ"**, press it to switch to the built-in **Japanese flick keyboard**.
- Flick rules: **tap = あ / left = い / up = う / right = え / down = お** (same as the common 12-key phone layout).
- **Cursor keys ◀ ▶ ▼ ▲**: just **below** ◀ ▶ are **▼** (left = down) and **▲** (right = up) — all four ◀▶▼▲ are the same size. When you're not typing, they move the terminal cursor (walk command history, move within the line). **While typing Japanese, ◀ ▶ move the composing cursor** and can reach the line start.
- **The "小゛゜" key** changes the previous character like `か→が→か`, `は→ば→ぱ→は`, `つ→づ→っ→つ`.
- While typing (unconfirmed), a **candidate bar** appears at the top so you can convert to kanji.
  - **The left end of the candidate bar shows your whole raw kana as typed.** Everything before the cursor (the thin bar) is the "leading chunk" being converted — drawn strong, the rest dim.
  - **Turn on predictive input with Settings → Japanese input → "Predictive input"** (1.0.140; off at first). While it is off, candidates appear only while you type (as in 1.0.136). When it is on, the prediction/conversion split, next words and completions below are available. While a Japanese face (kana or romaji, including duplicated ones) is open, the candidate bar's space stays reserved, so the terminal does not move up and down when the bar appears or disappears. Switching to a letter face changes the terminal's line count, so apps that redraw the whole screen redraw it (the same happens with the system keyboard; 1.1.132–1.2.5 tried other ways, and 1.2.6 went back to this one). The screen is not drawn midway through such a redraw; it switches to the finished screen at once. With apps that clear the scrollback and reprint only the recent part when the size changes, the earlier history is kept (1.2.8; from 1.2.9 the part that overlaps the reprint is removed). The same holds in GUI tabs: the GUI does not change size when the bar appears or disappears (1.1.103).
  - **Set phrases** (1.0.140, with predictive input on): ありがとうございます, よろしくお願いします, お疲れ様です and so on. While typing they follow common words and your own words. Whenever nothing is typed (right after opening, after Enter, ⌫, space and so on), the bar shows words you confirm often, then set phrases, then punctuation such as 、。？！… (1.0.168).
  - **Predictions while typing, conversions after "変換"** (1.0.139): while you type, the candidates include longer words that continue the reading (開発 and 開始 for かい). Press "変換" and the list switches to words that match the reading exactly (会, 回, 解, 買い …). Typing or deleting kana goes back to predictions.
  - **Next words right after a commit** (1.0.139): without typing anything, the bar shows the words you have typed after the last one before (お願いします after よろしく) and likely continuations (が and を after 問題, 1.0.166). Tap one to enter it, and the words that follow it appear next. Typing closes them; keys such as Enter, ⌫ and space switch the bar to punctuation and words you confirm often. It grows the more you use it.
  - With the **"変換" (convert) key**, convert the leading chunk (press repeatedly to cycle candidates). Tap a candidate or press ⏎ to confirm, and it advances to the rest.
  - Right after typing a **long sentence** the cursor sits at the **end** (the whole thing is the leading chunk). **Move ◀ to shrink the cursor leftward and that prefix becomes the conversion target**, changing the candidates (particles and endings like "です・ました" stay in kana).
  - The **light-green chunk** in the candidate bar is the "whole-sentence" conversion (e.g. 明日の天気はいかがでしょうか). Tap it to confirm the entire sentence at once. Moving the cursor with ◀ ▶ rebuilds it to match.
  - **Fix a typo in the middle**: move the cursor (the thin bar) to the spot with ◀ ▶, and you can **insert kana there or delete the char before it with ⌫** (the "小゛゜" key targets that position too). The cursor can reach the line start.
  - **Proverbs convert too** (1.0.28): type the whole reading without breaks, e.g. ねこにこばん → 猫に小判 or あつものにこりてなますをふく → 羹に懲りて膾を吹く. Typing part of it (いしのうえに) shows it as a prediction. Four-character idioms (こしたんたん → 虎視眈々) were already in the dictionary.
  - **Completions while you type** (1.0.137): as you type a reading (from the first character since 1.0.166), words starting with it appear from the second position of the candidate bar (the first is the conversion of what you typed). Common words come first: 仕事 for しご, 新しい for あた, 問題 for もん. One phrase you have used before comes ahead of those (1.0.138; whole sentences you typed earlier are not offered). Words from imported user dictionaries come after the common words (1.0.139).
  - **Predictive conversion from what you've typed**: as you start typing a reading, previously confirmed phrases whose reading begins with it appear near the head of the candidate bar. For example, typing お surfaces phrases you confirmed before such as お願いします / 概ね as predictions you can tap directly. When you pick a prediction it is learned under its actual reading, so it keeps showing up under the same reading next time.
  - **Chunk boundaries are learned too**: e.g. if こまんど first splits into 「こ」「まんど」, merge it into 「こまんど」 with ◀ ▶ and confirm — from the next time it's auto-recognized as a single chunk (コマンド). The more often you use a reading-chunk, the higher its priority.
  - **One confirmation is enough for a boundary to stick** (0.8.493): ⚠ **some chunks previously never changed no matter how often you confirmed the same split.** They were being remembered, but where the dictionary happened to segment that reading cheaply, learning could not outweigh it — which is why the same phrasing had to be re-split with ◀ ▶ every single time. **Now one confirmation takes effect from the next time.** A chunk you have learned is reused even in sentences that share the beginning and differ later (a different ending on the same phrasing).
  - ⚠ **A learned chunk will not cut into the middle of another word**: after learning a short chunk, other words starting with that same reading still convert as before whenever the dictionary gets them right as a single word. Pushing learning harder would **float unusable conversions to the top**, so it is tuned to the strongest setting that avoids that.
  - **Words you use often come first inside sentences too** (0.8.398): typing 「きょうはあめがふるひだ」 used to offer **「教は雨が降る日だ」** first, and picking 今日 never changed that inside a sentence. How often and how recently you used a word now counts towards whole-sentence conversion, so your own words rise as you use them. It is staged: some change **after one pick** (今日), some **after a few** (話, 時), and words normally written in kana (「もの」 → 「物」) only **after repeated use**. ⚠ That last part is deliberate — a word you normally write in kana will not turn into kanji just because you picked it once.
  - **Single kanji are learned too** (0.8.398): single-character confirmations were not learned before, so **the kanji you use most could stay at the back**. Single kanji and katakana are now learned (single hiragana and symbols such as 「の」「、」 still are not — they would fill the front of the candidate bar with particles).
  - **Words that share the reading are listed properly** (0.8.297 / 0.8.298): typing とく now also offers **説く / 解く / 溶く** next to 得 and 特 (likewise きく → 聞く / 効く / 聴く, みる → 見る / 診る / 観る). Before this, some words the dictionary knows never showed up in the candidate bar at all, so there was no way to pick them. Pick one once and it is learned and moves up next time.
  - **More candidates** (0.8.298): the bar used to stop at 16 candidates, and ⚠ **the more you used it, the more the learned entries pushed the rest out until some words could no longer be converted at all** (that is why とく offered no 説く). The cap is now 48, and conversions of the exact reading you typed sit **outside that cap**, so they show up no matter how much learning has piled up. The candidate bar **scrolls to the right**.
  - For **katakana**, tap the katakana candidate in the candidate bar.
- The **face-switch key** at the bottom left moves to the next face (`ABC` for Latin, `12` for numbers).
- **Flicking the ⌫ (delete) key**: flick left to **delete the previous word at once**, flick right to **delete the entire line being typed**. ⚠ It now behaves the same **while the built-in keyboard is used as your OS input method** (fixed in 0.8.312). Two things used to go wrong there: **flicking mid-conversion committed the pending kana instead of dropping it**, and **on the terminal screen the flicks did nothing at all**.
- **Typing emoji (moved in 0.8.306)**: **flick down on ESC** to turn the kana keys into an **emoji pad**. Pick a category from the tabs, scroll, and tap to insert. ⚠ **The leftmost tab is most recently used**, so from the second time on you pick from there. The × at the top left goes back to the kana keys. **Faces and animals are there as whole Unicode blocks**, so an emoji you expect to find is not missing (0.8.301 — the table used to be hand-picked, and 13 glyphs including 😌 had fallen out). ⚠ Up to 0.8.305 the top half of the space key was a 😀 key, which left **the most-pressed key at half its size**; space is whole again and emoji moved onto the ESC flick.
- **Pasting what you copied (0.8.278)**: **flick up on the ESC key** and the same area becomes a **paste pad**. ⚠ Since 0.9.18 the ESC key shows only "ESC" (it used to show 📋 / 😀 above and below, and "▲📋 ▼😀" when held). The flick directions are also listed under Tips in Settings. Copied text is listed newest first; tap to insert it. ⚠ **Pasting closes the pad and takes you back to the keys** (0.8.395 — before that it stayed open and the × in the top-left had to be pressed after every paste). The emoji pad stays open, since emoji are usually typed several in a row. ✕ removes one entry, 🗑 clears all. ⚠ Entries are captured when you **copy first, then open the keyboard** (an Android rule: a keyboard may only read the clipboard while it is up). Clips marked as sensitive by password managers are never kept.
- **Images and files can be pasted too (1.0.122)**: copied images and files also show up in the paste pad and the clipboard history. Images are shown as a small picture, everything else by name and size. What picking one does depends on where it goes. In the **terminal**, it is placed in `~/z2term-inbox/` in your home and its path is typed in (the same folder that files shared to z2term land in). In **another app's input field** (with z2term chosen as the input method), the image or file itself is handed over. If the field cannot take it, nothing is inserted and "This field does not accept images or files" is shown. ⚠ One copy can hold up to 64 MB and 16 items, and the whole history up to 256 MB. Beyond that the oldest ones go. Deleting a row also deletes the image or file captured for it, but what was placed in `~/z2term-inbox/` stays.
- **Pinning what you paste often (1.0.122)**: **long-press** a row in the paste pad or the clipboard history and it stays at the top. Use it for things you paste again and again, such as an address or an email address. A pinned row is not removed by the 50-entry limit or by Clear (🗑 in the pad). Its right edge shows **📌** instead of ✕; tap 📌 and the row is unpinned and goes back to the top of the ordinary history. To delete it, unpin first, then press ✕. Copying the same thing again leaves the pinned row where it is. ⚠ The 🔒 rows that clear themselves after 30 seconds cannot be pinned.
- **The same flicks work on the `A` (latin) face (0.8.362)**: on the latin face too, **flick up on ESC to paste, down for emoji** — the same finger movement as the kana and number faces. ⚠ **The latin ESC shows no 📋 / 😀 marks** (that face is a grid of plain keys and the marks would change its look), and holding it pops nothing up, so **the movement is the only thing to remember**. ⚠ Before this there was **no way at all** to open the paste pad from the latin face: the seat the entry key needs is taken by the face-switch key in Japanese.
- ⚠ While either pad is showing, **⌫ ⏎ ␣ ◀ ▶ still work**, so you can delete what you just pasted or hit return. The 😀 / 📋 / (^^) tabs at the top of the pad switch between emoji, paste and emoticons.
- **Typing Japanese in romaji (1.0.3)**: turn on "Japanese — romaji" in the face list under ⚙ Settings › Keyboard, input, and the switch key starts cycling through an **あa** face as well (it starts off). The keys are laid out like the letter face: `a` → あ, `ke` → け, `kyou` → きょう.
  - A pending `k` stays visible, underlined, and turns into kana with the next key. Double a consonant for っ (`kka` → っか), type `nn` for ん (a single `n` is enough before a consonant), and use `xa` → ぁ or `ltu` → っ for small kana.
  - The **space key** converts while something is being composed and types a space otherwise. **⏎** confirms, **← →** move the segment boundary, and **ESC** discards what you are composing (the same as the kana face).
  - The right end of the fourth row is **、 。 ー**; flick up for the half-width `, . -`. The digits and the `?#` symbol face are the same as on the letter face.
  - ⚠ **This face has no TAB, ⇧, CTRL or ALT** (the letter keys are wider for it). Switch to the letter face when you need them. To enter a single Latin letter as it is, **flick down** on its key (you get the capital).
  - Use "Edit" in the face list to rearrange the keys into a layout of your own.
- **Typing emoticons and ASCII art (0.9.18)**: press the **(^^) tab** at the top of the pad for a list of emoticons and ASCII art. Pick a category from the tabs — "(´ω`)" emoticons, ":-)" emoticons made only of ASCII letters and symbols, "AA" one-line art, "AA≡" multi-line art — and tap to insert. 🕘 on the left is most recently used. **✎** on the right holds **your own entries** (0.9.30). In ⚙ Settings › Keyboard, input › "Your own emoticons and ASCII art", type into the field and press Add. Multi-line art goes in as it is (Enter for a new line) and leading spaces are kept. To look through or remove what you added, press "Manage list" in the same place (1.0.2; search and "remove everything" are there too, and long art is folded to 6 lines — tap to show all of it). They are included in backups. ASCII-only emoticons never break, whatever the font or SSH host. ⚠ **Multi-line art is sent as a paste**, so a shell does not run it line by line as commands (the same goes for multi-line clipboard entries).
- **Pads close with the keyboard (0.8.307)**: close the keyboard with emoji or paste still open and **the next time it opens you get the usual kana keys**. ⚠ Until now it came back exactly as you left it, so a reopened keyboard could be showing the emoji pad with no kana keys in sight. The **face (kana / ASCII / numbers) is still remembered** as before.
- Note: this is a simple dictionary-based conversion, so it isn't as smart as Gboard — but words you use are learned and start appearing near the top.

### When you want the phone's standard keyboard
- Tap the **⌨ button in the toolbar** to switch to your usual phone keyboard (Gboard, etc.).
- With the phone's keyboard, **the text you're composing (before you confirm) now appears inline at the terminal cursor**. You can see the in-progress state of Japanese conversion or predictive input, instead of characters only showing up after you confirm.

### When an external keyboard is connected (0.8.523)
- Plug in a Bluetooth or USB keyboard and **the in-app keyboard folds away by itself**, giving the screen back to the terminal.
- **You never lose the ability to type.** Keys from the attached keyboard go straight to the terminal (or to the GUI on a GUI tab).
- **To bring it back, double-tap ⌨**. It stays out until the next time a keyboard is plugged in or unplugged.
- **Unplug the keyboard and it comes back on its own.**
- **Japanese works too** (0.8.529): type romaji on the external keyboard and it converts, using the same dictionary and the same learning as the on-screen keyboard.
  - **Toggle**: the **half/full-width** key (or **Shift + Space** if your keyboard has none). The kana, henkan and muhenkan keys work as well. ⚠ It **starts in ascii** — the first thing you type in a terminal is usually a command. ⚠ **When the app language is not Japanese, the toggle keys do nothing** (1.0.2; this keeps Shift + Space from dropping people who never type Japanese into kana). To use it, turn a Japanese face (flick or romaji) on in the face list under ⚙ Settings › Keyboard, input.
  - **How to type**: romaji → **Space to convert** → **Enter to commit**. Backspace steps back one character and **Esc drops what you were composing**.
  - **Conversion works as on a PC** (1.2.210). The whole sentence is split into segments and converted right where you are typing. **Space, Tab or ↓**: next candidate. **↑ or Shift+Tab**: previous. **← →**: move between segments. **Shift+← →**: change where the segment ends. **F6**: hiragana. **F7**: katakana. **Esc or Backspace**: back to kana. Typing the next character commits what is shown. While you are composing, the henkan key converts as well.
  - **Either romanization works** (`shi` and `si` both give し).
  - **The toolbar's ⌨ turns into "あ" while kana mode is on** (0.8.546). ⚠ Up to 0.8.545 the marker was drawn in the bottom-left corner of the screen, where it **overlapped the terminal's own text**; it now lives on the toolbar. No keyboard artwork is drawn (the keys are already under your fingers).
  - **The kana you are still composing appears inline at the terminal cursor** (0.8.546), so you can watch the conversion instead of seeing the characters only once they are committed.

---

## 5. Common operations

| What you want | How |
|---|---|
| Copy text | **Long-press** the screen → drag with your finger to select → "Copy" button (trailing blanks are trimmed and each row gets a **line break**; rows the terminal wraps at the right edge are copied as one line) |
| Copy an AI reply as one line | Programs that **insert their own line breaks** to fit the screen width (AI chat tools and the like) otherwise copy with a break after every visible row. Turn on "**Copy text broken to fit the screen as one line**" in ⚙ Settings to drop only the breaks that look like they were added that way (1.2.16, off by default). Japanese text is joined directly and words get their space back. Bullets, tables and blank-line breaks stay. ⚠ It is a guess from what the screen shows, so a real line break can occasionally be joined |
| Select just one word | **Double-tap** the screen (0.8.420). `/usr/local/bin/z2attach`, `root@192.168.0.20` and `~/.bashrc` come out **whole** (even when the line wrapped in the middle of them). `src/main.kt:42:` stops at the `:`, so you get the file name alone. Japanese is cut at word boundaries. Drag the ends afterwards to widen the selection. ⚠ On top of an app that reads the mouse (one you can operate by tapping), the double-tap goes to that app instead — while you are scrolled back through history it selects as usual |
| Magnify while selecting | While selecting, a **magnifier** appears above your finger. The Copy button stays hidden while you drag and returns when you lift your finger (1.0.167) |
| Select beyond the screen | While selecting, move your **finger to the top/bottom edge** → it auto-scrolls so you can keep selecting |
| Paste | The **📋** button in the toolbar. **When the text has line breaks**, a bar shows "3 lines …" first so you can look before pressing Paste (a single line still goes straight in). ⚠ If the bar says each line runs as it is pasted, the current shell (such as Alpine's default ash) will run the lines one after another (1.0.167). **Double-tap** it to open the **clipboard history** and pick a past copy to paste (pasting never rewrites the system clipboard, so it won't "copy what you just pasted"). **Picks from the history that contain line breaks get the same confirmation bar** (0.8.250). **Sensitive copies (the ones shown as dots), e.g. from a password manager, now land in the history too** (0.8.314). ⚠ Those rows alone are marked **🔒 and clear themselves after 30 seconds** — if the phone's clipboard still holds the same value at that point, it is emptied too and a short message says so (1.2.49; if you have copied something else since, it is left alone). **When an image or a file is on the clipboard**, it is placed in `~/z2term-inbox/` in your home and its path is pasted (1.0.122; the same happens when you pick one from the history) |
| Use text copied in another app | Just come back to this app — **the clipboard content at that moment is added to the history** (pick it from the 📋 double-tap). Android only lets an app read the clipboard **while it is in the foreground**, so copies made while this app was in the background are picked up as a single entry when you return |
| Scroll up/down | Drag with one finger. You can also **grab the scrollbar on the right edge** (it follows your finger from the moment you touch it). Use **↓** at the bottom-right to return to the latest. ⚠ **While a full-screen app is open** (a pager, an editor, a "full transcript" view, …) there is no terminal-side history to go back into, so your drag is **delivered to that app as ↑ / ↓** (0.8.393 — before that, a finger did nothing at all in full-screen apps) |
| Make text bigger/smaller | **Pinch** with two fingers (spread/squeeze). While pinching, the current font size ("Font size  14.5 sp" and so on) shows in the middle of the screen (1.2.6). Only the pinched tab changes; the other panes of a group stay as they are (1.0.291). New tabs open at the last pinched size. While broadcasting, only the tabs that receive your input change, each by the same ratio from its current size. Pinch to the minimum or maximum to make them match (1.0.170) |
| Add a terminal | The tab **+** (terminal) / **🖥** (GUI desktop) |
| Open just one tab in another OS | **Long-press** the tab **+** and pick an OS (0.9.28). **Only that tab** opens in it; the OS chosen in Settings does not change (the next tab you open by tapping **+** behaves as before). Only installed OSes are listed; install a new one from ⚙ Settings › Distro. After reopening the app, that tab comes back in the same OS Choose GUI in the "CLI / GUI" switch at the top before tapping an OS to open a GUI tab in that OS (1.1.111). |
| Look at another tab while the GUI installs | **Go ahead.** The install keeps running in the background, and coming back picks the display up where it is (0.8.341. Before that, returning asked "install the GUI?" a second time, and answering "cancel" there **took the running install down with it**) |
| Remove a terminal | **Double-tap** that tab (the last remaining one won't be removed). **If something is running in that tab, a confirmation dialog appears** (to prevent accidental removal while you are working). If nothing is running it closes right away |
| Reorder tabs | **Long-press** a tab then **drag** left/right (you can move it edge to edge in one gesture) |
| Split the screen | Long-press a tab and **drag it to the edge of a pane on screen**; let go and it sits on that side (1.0.177). Let go in the middle to swap. Pane titles in a group drag the same way, so rows and columns can be mixed |
| Change tab width | **Pinch with two fingers** on the tab bar (1.0.148). Spread for longer names, pinch in to fit more tabs. All tabs change together and the width is kept |
| Tab menu | **Long-press** a tab and **let go without moving** to rename it, put it in a group or take it out, or open Edit groups… (1.0.146) |
| Read long lines without wrapping | Turn on "**Do not wrap long lines**" in ⚙ Settings to make it the standard for every terminal tab, including new tabs and later launches (1.0.173). To switch **just one tab temporarily**, **long-press** the tab, **let go without moving**, and choose **No line wrap** or **Wrap lines**. With wrapping off, **swipe sideways** to move. Wrapping is on by default. How many columns a line may reach before it wraps with wrapping off is set by "**Line width without wrapping**" in Settings, from 100 to 500 (200 by default, 1.2.16). Full-width lines and input boxes that programs draw grow to that width too, and larger values use more memory |
| Type into several tabs at once (broadcast) | **Slide left** starting on + / 🖥 in the tab bar and 📡 appears (1.0.147). Arrange the groups and press 📡 Start broadcast. Tap the 📡 switch in the tab bar to turn it ON: what you type in a ticked tab then reaches every ticked tab **in every group** (receiving panes are framed in the warning colour). It starts OFF. To stop, slide again and press "📡 Stop", or long-press GUI → "📡 Stop" |
| Show several tabs at once (groups) | Group tabs in the editor opened with long-press GUI → "Edit groups…" (or the 📡 that slides out of + / 🖥) (1.0.146; the editor is the single place since 1.0.162). Tapping a group stacks its tabs; **tap a pane** to type there. The button at the right end of a title (or a double-tap) shows only that pane; again to return. How many fit in one group is set in ⚙ Settings under "Tabs per group" (4 by default). **Double-tap** a group in the tab bar to close the whole group, all its tabs (1.0.163; you are asked first if any of them is busy) |
| Tell which tabs are working | An inactive tab gets **a small dot** next to its name while something runs in it, and a **`✓`** if it finished while you were elsewhere (it clears when you open that tab). The tab you're on never gets a mark |
| See tab info | **Long-press** a tab to pop up its name and the **engine it's running on** (z2k / z2root / chroot / Android sh; a GUI tab shows which OS it runs, such as "GUI (Alpine Linux)", from 1.1.113) — no need to open Settings; it shares the same long-press as reorder. It also shows the tab's **id** (usable as-is as a `z2-session` target) and, for a GUI tab, its display number (such as `DISPLAY: :1`) (1.2.10), and its **number** in `z2-session list` (such as `list: 3`, usable as in `z2-session attach 3`) (1.2.11) |
| Use a tab as a pop-up | **Long-press** a tab, **let go without moving**, and choose **Pop up** to float that terminal tab in a small window over other apps and type in it (1.1.62). Drag the top bar to move it, any of the four corners to resize it, — to minimize and ↩ to go back to the tab. The same menu on a group in the tab bar pops up the whole group (1.1.68). See [WORKSPACE.md](WORKSPACE.md) |
| Check the app version | Type **`z2version`** in the terminal to print the running app's version, execution engine, the **running OS (distro) and kernel**, etc. (`z2version --short` for just the version) |
| Past commands | The **↑ key** (history persists even after restarting the app) |
| Record the terminal | Tap **⚪** in the toolbar once to start (the button lights up), tap again to stop. Lines are written once they scroll off the screen, plus what is on screen when you stop (1.2.58: what is being redrawn is not kept, so apps that redraw the bottom of the screen no longer repeat the same lines; in exchange a line reaches the file only once it leaves the screen). The file lands in `~/z2term-log/`, so `less ~/z2term-log/<name>` reads it directly. **Double-tap** to change the destination, file name, date format, and so on. The file is created when there is first something to write, so stopping before anything appears leaves no empty file (1.0.154). With tabs in a group, the toolbar ⚪ starts or stops the whole group at once, and the ⚪ / 🔴 on each pane title (left of the expand button) starts, pauses or resumes that tab alone (since 1.2.99 the pane button is always shown). From a command, `z2-session log on|off|status|set` does the same (1.2.57; settings go as options such as `--raw off`, listed by `z2-session --help`). With "Also keep a replay recording" on, the output is also written to a `.cast` with its timing and screen sizes; `z2-session log dryrun <file>.cast` replays it, writes what the log would contain to `<file>.dryrun.txt` and shows the changes from the previous result (1.2.72, for checking a log that looks wrong). `z2-session replay <file>.cast` plays a recording in this tab as it was recorded (1.2.76; `--speed 2` for double speed, Ctrl+C stops; it looks right in a tab of the recorded size). With `--mp4` or `--gif` it makes a video or GIF instead of playing on screen (1.2.77, 1.2.78; `--width` sets the width with the aspect ratio kept, `--fps` the frames per second, `--from` / `--to` the seconds to cut, `--fit` the length to fit everything into; also from Export in the list on the ⚪ double-tap sheet, with buttons to open the result; Play streams the recording in a new tab. Ctrl+C stops playback. Starting in 1.2.91, the tab follows the recorded font size and any changes. Older files use an estimate from the grid. Oversized screens shrink to fit; Delete lets you choose which of the recording, MP4 and GIF to delete, 1.2.87; Copy path is there too, 1.2.97). On the same sheet, Log list shows the readable logs newest first, with Open in terminal (a new tab shows the log without the timestamps at the start of each line), Copy path and Delete (1.2.97; files being recorded cannot be deleted). A recording starts with the screen as it was when you started (1.2.85; before, starting during a full-screen app made playback begin on an empty screen). |
| Send text or a file from another app | In that app choose **Share** → pick **Z2Term**. Text and attachments are saved together under `~/z2term-inbox/receipt-ID/`. Registered actions appear as choices; otherwise the body is inserted when present, or file paths for a file-only share. [Details](SHARE-WORKFLOW.md). It is **only inserted, never run**, so finish the command yourself and press ⏎ |

> When you launch the app it **always opens a single terminal tab** (previously open tabs are not auto-restored).

> **About the terminal log (⚪)**
> - Recording is **per tab**, and always returns to off when you reopen the app (so nothing keeps recording by accident). **Turn on "Record new tabs automatically"** and every tab you open is recorded from the start, so there is no ⚪ left unpressed (that setting is remembered and applies to tabs opened from then on).
> - What you get is an **ordinary text file**. Colors and screen-control codes are stripped, and progress output that rewrites one line (`50% → 75% → 100%`) leaves **only its final state** as a single line.
> - **Whatever appears on screen goes in as-is.** Keys, tokens and one-time codes that were displayed are recorded too (a password you only type never appears on screen, so it is not recorded). The button always stays lit while recording, so you can see it at a glance. A log you no longer want is a normal file — delete it with `rm`.
> - **"Timestamp every line"** (off by default) prefixes each line with a fixed-width `[2026-07-27 08:42:13] `, so you can trace when things happened. ⚠ It is **not applied to raw logs**, which must stay byte-for-byte.
> - **"Mask keys and tokens" is on by default.** It replaces name=value pairs such as `TOKEN=…`, the body of a pasted private key, and fixed-shape tokens like `ghp_` / `AKIA` with `[z2term:masked]`. ⚠ **It is not complete.** Only clearly recognisable shapes are covered; a secret in your own format stays in. **Always read a log before handing it to someone.**
> - `~/z2term-log/` is **visible to other apps** (it is treated like the rest of your home). As with any other file under home, don't keep there what you don't want seen.
> - Full-screen apps (the ones that paint by redrawing the screen) are not recorded by default, because flattening them does not produce readable text.

0.8.567 also fixes terminal history for TUIs that scroll text above a fixed input row. Text pushed off the screen top is retained and can be read with the existing swipe gesture. Rows already discarded before this fix are not recovered.

### Notifications when a background tab calls (1.0.41)

So that you notice when something running in a background tab, such as an AI command-line tool, is waiting for your reply. "Not looking" means the tab is not selected, or z2term is not in front. Tapping the notification opens the tab, and looking at the tab clears it.

- **Notify when a background tab calls** (Settings > Display, on by default): when a tab rings its bell or asks for a notification (OSC 9 / OSC 777). Many tools do this while waiting for input, so false alarms are rare. If the tool lets you choose how it notifies, pick the terminal bell or OSC 9. At most once every 10 seconds per tab.
- **Notify when a background tab stops printing** (off by default): when a tab that kept printing stays quiet for the chosen time (10–600 s, default 30). Needs no setting in the tool, but also fires when a long job merely pauses. Small output (a redrawn prompt and the like) does not count, and after one notification it waits until output flows again.

### Showing a guide (0.8.314)

Settings > Maintenance > **"Show a guide"** puts the steps for using a bundled sample macro on cards above the terminal.

- The order they appear in is the order to follow. **Tapping a card runs that one line** (anything half-typed is thrown away with `Ctrl-C` first, so nothing mixes in).
- **The ✕ on the right drops a step you do not need** without sending it. When every card is gone the guide closes.
- Cards without a command (turn a setting on, install a prerequisite package) are just to read; tapping one removes it.
- Each row is two lines: **the macro's name and what it does**. Available: `otp-clip` (copy one-time codes from notifications) / `otp-sms` (copy one-time codes from SMS) / `unknown-call` (copy phone numbers from call notifications) / `remind` (remind me with a notification) / `voice` (operate the phone by voice) / `rss` (get notified about new feed items and read them) / `qr` (hand something over as a QR code) / `md` (read Markdown) / `painter` (sample macro: draw pictures with your finger, 1.2.168). `watch-basic`, `battery-alert` and `daily-report` were removed from the guide in 1.0.1 (the macros can still be installed with `z2-macro install <name>`).
- `painter` installs and opens the bundled sample macro, Painter. The installed Painter does not change when the app is updated; run `z2-macro update` to get the new one (1.2.203). With the ≡ button on the screen you can open it over other apps too. Cleanup keeps the pictures you drew. Its screen is in Japanese when the app is, otherwise in English. How to use it: `painter.sh` in the [macro guide](MACRO-GUIDE.md).
- `edge-workspace` creates one sample panel with Notepad, Translation and Terminal tabs. When the `rss` or `remind` macro is installed, its tab is added too (1.0.14; if you install the macro later, run the same step of the guide again). The guide includes manual translation-command installation and bundled macro setup. [Steps](EDGE-MACRO-FORMS.md#one-sample-with-three-tabs).
- **A step that needs a value of yours asks first** (feed URL, polling interval, the text for a QR). It will not send an empty answer — this keeps the example values from being registered as they are.
- Chosen from a GUI tab, the guide opens **after switching to a terminal tab** (it needs somewhere to type).
- **If you decide not to use it, "Clean up" at the right of each row puts things back** (1.0.6). It shows the steps that remove the macro, automation rules, panels and tile slots that guide added, on the same kind of cards. Nothing is removed until you tap a card, and ✕ keeps whatever you want to keep. What you entered yourself, such as the feed list or the reminder records, is on a separate card. Android permissions (display over other apps, accessibility) cannot be turned off by the app, so a read-only card points them out.

### Stopping when you have used too much data (0.8.388)

⚙ Settings › Battery and network › **"Data limit"** (from 1.2.64; before that it was in Command list > Servers) stops **z2term's traffic** once **the whole phone's** usage for this period reaches the amount you set. You choose the limit, the day counting restarts, and whether Wi-Fi is counted.

⚠ **One permission is needed, once.** Reading the whole phone's usage requires "usage access". Tap **"Open usage access settings"** in that section and switch z2term on in the list. **Nothing is stopped until you do** (the screen says so in red).

- **The limit takes a slider or a number.** The slider is for eyeballing it; the **"Or type it exactly (MB)" field** lets you match your contract (4500 MB and the like).

- What stops: **SSH connections, and downloads of the OS image, GUI packages and app updates**. SSH sessions already running are cut too (the reason is written into that terminal first).
- ⚠ **Only z2term stops.** Other apps keep working — an app can only cut off the whole device by occupying the VPN slot, and z2term does not go there.
- ⚠ **Your home network is never cut off.** `192.168.x.x`, `10.x.x.x`, `localhost`, names like `nas.local` stay reachable even at the limit (they cost no mobile data).
- **Nothing stops while you are on Wi-Fi** (default), and only mobile data is counted. Turn "Leave Wi-Fi out of it" off to count both and stop regardless of the connection.
- ⚠ **Traffic leaving from inside the Linux side (`apk`, `curl`, `git`…) cannot be stopped** — Android gives an app no way to cut off only its own processes. It **is counted**, so the limit is still reached.
- ⚠ Some devices will not report usage even once access is granted, and then **nothing is stopped** (blocking on an unreadable meter would leave you with no way out). The screen says which case you are in.
- ⚠ With two SIMs the figure **covers both** (an app cannot tell the lines apart).
- Reaching the limit notifies you **once per period**. Counting restarts on the day you chose.

### Taking your setup with you (for a new phone or a reinstall)

If real-root chroot use has changed shared HOME permissions, export and restore prepare the access they need (0.9.6). This also applies to backups without a passphrase. Existing root authorization may be required on a rooted device.

**Edge panels are included (0.9.7)** in manual and scheduled backups: enabled state, panel settings, placement, items, gesture bindings, note text and history, and files stored inside the panels. Notes referencing external files are restored as copies inside the panel; their original external files are left unchanged. Save external images and referenced scripts separately (the existing `.sh` macro-folder backup still applies). Grant Android overlay and accessibility permissions on the destination device. Older backups without edge data leave the current panels unchanged.

Settings > Maintenance > **"Take it with you"** writes your current setup to a single file.

- Included: **settings, SSH connections, snippets, automation rules, macros**
- Not included: **the OS image** (hundreds of MB — a reinstall brings it back) and logs
- In it: **settings, SSH connections, snippets, automation rules and macros**, plus **your theme, tile assignments, icon drawings, dictionaries and what the keyboard has learned** (0.8.380), and **imported fonts** (1.0.144). Out of it: the **OS image** (hundreds of MB — a reinstall brings it back), logs, and **home-screen widget assignments** (they are keyed by the number the launcher hands out, so restoring them would point at a different widget).
- **SSH passwords and keys are left out by default.** Tick the box to include them and you will be asked for a **passphrase** (without it the backup cannot be restored, so pick something you will remember). In that case **all data except the manifest used to show the item counts is encrypted**, including snippets, macros, automation rules and keyboard learning (0.8.449). So you can tell them apart, the suggested name is `z2term-backup-secrets-<date>.zip` with them and `z2term-backup-<date>.zip` without (1.2.35; you can change it).
- When restoring, you see **what and how many** will be added before deciding. Nothing you already have is deleted; only matching items are replaced.

**It can also make one on a schedule** (0.8.386). On the same screen, turn on **"On a schedule"** and pick a **folder, an interval (daily / weekly / monthly), a time and how many generations to keep**.

- The newest few are kept and older ones go automatically. ⚠ **Only the ones it made are removed** — a backup you created by hand survives even in the same folder.
- ⚠ **SSH passwords and keys are not included.** Including them automatically would mean keeping the passphrase that opens them on the device. To take secrets with you, create one by hand as before. Restoring a backup without passwords keeps the passwords and keys already on the device (1.2.29), but only for connections whose host, port, user, (SMB) domain and so on match the device's — others come back empty so they are never sent to a different server (1.2.30); restoring one with passwords replaces them with its contents.
- **Set a passphrase and the files it writes are encrypted** (0.8.452). SSH secrets still stay out, but snippets, macros, automation rules and what the keyboard learned go in as you wrote them — worth doing if the folder syncs to the cloud. ⚠ Forget it and they cannot be restored. ⚠ The passphrase is **never stored inside the backup**, so enter it again on a new device. Left empty, nothing is encrypted, exactly as before. The field is masked by default; use Show only when you need to check it.
- A good day passes quietly; **only a failure is notified** (a daily "it worked" notice trains you to skip the day it did not). When it last succeeded is shown on the same screen.
- **"Back up now"** writes one on the spot, so you can check the setup without waiting for the middle of the night.
- ⚠ Choosing a different folder, or revoking access on the device, stops the writing. You will be notified — **pick the folder again** when that happens.

**"Connect" opens a new tab (0.9.19).** The shell running in your current tab is left alone. The same applies when you connect from a GUI screen.

### Creating an SSH key in the app

In 📜 > **Connections**, add an SSH connection and set auth to public key: a **"Create a key (ed25519)"** button appears.
Press it and the key is made, with **copy / share / add to this device's sshd** right there.
Give the **public** key to whoever runs the server you connect to (the private key never leaves this device).
The field for pasting your own private key is still there. Its contents are masked by default and can be toggled with Show/Hide.

The host field accepts DNS names, IPv4 and IPv6 literals (with or without surrounding brackets); IPv6 is displayed as `[address]:port` so the port is unambiguous.

#### Use the home address while at home (0.8.651)

From home Wi-Fi, connecting to your home's **public address** (for example 203.0.113.10) fails with `ConnectException` on routers that cannot loop traffic back inside. Put the address inside your home (for example 192.168.0.10) and its port in **"Address at home (optional)"** on the connection editor, and z2term connects there directly **only when this device is on that same network and the address answers**. Away from home, or when it does not answer, the address above is used as before.

- It applies to the SSH shell, SFTP, every FTP / SMB / WebDAV / VNC / RDP service attached to the destination, and resident tunnels.
- The home address is reached **without jump hosts**.
- Host keys are confirmed per address, so the first connection at home asks. Resident tunnels cannot ask, so they keep using the address above until you have connected to the home address once from the SSH tab.
- An empty port means the same port as above.

#### Reach a server through jump hosts (0.8.494)

**Servers you cannot dial directly are reachable now.** A destination's editor gained a
**"Jump hosts (-J)"** section. **+ Add** creates one hop (host, port, user, authentication);
press it again for a second hop, a third, and so on — **there is no limit on the number of
hops** (this is exactly what `ssh -J gate,inner` does).

Once there is at least one hop, **the route is shown on one line** underneath:

```
Route: ubuntu@gate.example.com:22 → admin@10.0.0.5:22 → me@target:22
```

⭐ **Reuse a connection you already saved.** **Import** at the top of a hop lists your saved
destinations; picking one copies its host, user and key or password into that hop.
⚠ **It copies, it does not reference** — deleting the connection you imported from will not
break the jump host, but if you change that connection's password you have to update the hop too.

Jump hosts apply to **the SSH shell, SFTP, every FTP / SMB / WebDAV / VNC / RDP service attached
to that destination, and resident tunnels** alike. You set them up in one place only.

⚠ **Each hop asks you to confirm its host key the first time** (once per hop). The confirmation
screen names the machine the key belongs to.

⚠ **Before using a resident tunnel through jump hosts, connect once to every hop.** A resident
tunnel cannot show the confirmation screen, so a single unapproved hop stops it from starting
(the reason appears in the list).

In an SSH destination’s editor you can add **FTP, SMB, WebDAV, VNC and RDP** services. After saving, each gets its own button outside SSH/SFTP and opens either the shared file browser or a screen tab (VNC / RDP). The default is a local port forward through that SSH destination. Set the service port and, optionally, a local port; leaving the local side blank chooses a free port automatically. FTP passive data ports are forwarded automatically for each transfer. Clearing “SSH port forwarding” connects directly to the SSH destination’s host, not the service-specific host, and first warns that SSH encryption will be lost. WebDAV supports HTTP/HTTPS; SMB supports SMB2/3 with SMB1 disabled. SMB cannot connect through localhost, so enter the SMB address as seen from the SSH server (IP address or host name). If it is left empty (or localhost), the SSH host is used (1.0.143). Plain `http://` WebDAV works too (0.8.452; before that the app blocked every cleartext HTTP request, so choosing HTTP always ended in “failed to list”).

**Reordering connections** (1.1.29): press **Edit** in the list header and **drag a connection by the ≡ just left of its ✕** up or down, then press **Done** (the same as snippets, resident servers and automation). The rest of each row still scrolls the list. While editing, the edit and connect buttons are hidden and a **✕** appears instead. ✕ takes the entry off the list without asking, and **Undo** above the list brings it back. It is actually deleted when you press **Done** (or close the command sheet). There is no delete button outside Edit (1.1.118).

**Archiving connections** (1.2.183): while editing, press **Archive** on a connection you rarely use to put it under "Archive (count)" at the bottom of the list. Tap that to open or close it; the connections inside can still be opened and edited. **Restore**, also while editing, returns one to its old place. A resident tunnel keeps running in the archive, and the archive heading then shows ⏻.

**Connection QR button**: removed in 1.0.29. A connection's action row now shows only connection types: SSH, SFTP and any added services.

⚠ **Delete on a destination, and the ✕ on a service or a port forward, now ask first** (0.8.452). Each sits right next to Edit, and a mistap used to take the host, user and password with it. Deleting from the terminal (`z2-conn remove` and friends) is not intercepted — a typed command is explicit already.

In the SFTP / FTP / SMB / WebDAV file screen, both Android Back and the top-left arrow move up one folder. At the root, they ask before closing the connection and returning to the terminal. Tapping an image opens a **full-screen preview** that supports pinch zoom and drag pan (0.8.479); text previews remain selectable and scrollable.

**The same screen can also show the files on this device** (0.8.474). The tabs at the top switch between "Server" and "This device". Start by picking one folder on the device with "Choose a folder". **That choice is remembered, so uploads no longer send you out to the system file picker every time.** You can send a single file or a whole folder. Tap a name to look inside text files and images right there (files that are too large, and other kinds of files, do not open).

### Connect over USB serial (1.0.201, experimental)

**Talk to a microcontroller board, the management port of a router or switch, or a board's UART over a USB cable.** No Linux distro is needed.

1. Tap **New** in the connection list and choose **Serial** at the top.
2. Enter a name and a speed, then save. The default speed is **115200**. Common speeds such as 9600 have buttons, and you can type any other number.
3. Plug in the cable and tap **Connect**. A new tab opens and Android asks whether to allow USB access. Allow it.

- **Supported chips**: CDC-ACM (some Arduino boards, Raspberry Pi Pico, CH343, CH9102, …), FTDI, CP210x, CH340 / CH341, PL2303.
- **DTR / RTS lines**: on CDC-ACM devices (a microcontroller speaking USB itself) they are raised on connect, since many send nothing until DTR is up. On USB-UART bridge chips (FTDI, CP210x, CH340 / CH341, PL2303) they are left down (1.0.211): on microcontroller boards those two lines are often wired to reset and boot mode, and some boards keep resetting if they start with them raised (ESP8266 boards, for example).
- **The other settings are under Details** (data bits, parity, stop bits, flow control). The default is **8N1, no flow control**, which most devices accept as is. If the chip does not support the flow control you chose, the tab says so and carries on without flow control.
- **The connection remembers the device.** The first device you connect (its chip type and serial number) is saved, so with two or more cables plugged in you are not asked again. You are asked which one to use only when the connection has not remembered a device yet and two or more are plugged in. **Forget** in the editor clears it. While the remembered device is not plugged in, the tab names the one it is waiting for, such as "**waiting for Board in FS mode · 2e8a:0005**" (1.0.212), so you notice when a different device will not connect.
- **Unplugging the cable keeps the tab open.** What is on screen stays, and the tab says the cable was unplugged. Plug the same device back in and Android asks for permission again; allow it and the tab reconnects (Android revokes USB permission on unplug, so it asks every time). What you type while it is unplugged is not sent.
- **You can open the tab before plugging in.** It says it is waiting for the USB device and connects once you plug it in.
- **It also connects over the network (1.0.209).** In the connection editor, choose **Network (TCP)** next to USB and enter the address and port (default 2000). The other end is a relay that passes a UART straight through over TCP (the Pico 2 W example below, ser2net in raw mode, …). No cable is needed, so you can reach the console of a device somewhere else. If the connection drops the tab stays and reconnects every 3 seconds. Speed and parity are set on the relay. ⚠ The line is not encrypted; use it only on a network you trust.
- **An AI can use it too (1.0.208).** Under 📜 › Automation › AI, set "AI and serial" to Read only or Read and send, and an AI connected over MCP can read and write the serial tabs (for example "read this switch's configuration and tell me what looks wrong"). What the AI sends and what comes back appear in the tab. The default is Off. See [AI-BRIDGE.md](AI-BRIDGE.md) §4.4.
- **You can use it from a PC too.** SSH into the phone and run `z2-session attach <tab>` on the serial tab to type from the PC keyboard. Notices such as the cable being unplugged show on the PC as well (1.0.202).
- ⚠ Serial has no way to pass the screen size. If the other side wraps at the wrong width, set it there, for example `stty cols 100 rows 30`.
- ⚠ While the same device is handed to Linux with `z2-usb allow`, the serial tab may fail to open it.
- ⚠ **The cable decides what you can connect to.** Board pins need a **USB-TTL adapter** (3.3 V or 5 V, matching the board), an RS-232 port on a router needs a **USB-RS232 adapter** or its console cable, and a microcontroller board needs **one USB cable**. The app cannot change this.
- 💡 With no device at hand, **join TX and RX of a USB-TTL adapter with one jumper wire**. If what you type comes straight back, it works.

### Reach a serial port over Wi-Fi (Raspberry Pi Pico 2 W, 1.0.209)

**Put a Pico 2 W (or Pico W) next to a device and reach its UART over Wi-Fi.** It is for devices you cannot walk up to with a cable, such as a router's console. The Pico's program is [examples/pico-wifi-serial/main.py](../../examples/pico-wifi-serial/main.py).

```
phone (z2term) ─Wi-Fi─ Pico 2 W ─3 wires─ the device's UART
```

1. Put MicroPython (1.25 or later) on the Pico (step 1 of [the keyboard section](#use-the-phone-as-a-pc-keyboard-raspberry-pi-pico)).
2. In `main.py`, set `SSID` and `PASSWORD` to your Wi-Fi and `BAUD` to the device's speed, then copy it with `mpremote cp main.py :main.py`.
3. Wire it. Connect directly only to a **3.3 V UART** (put a converter in between for 5 V devices or an RS-232 port).
   | Pico | Device |
   |---|---|
   | GP0 (UART0 TX) | RX |
   | GP1 (UART0 RX) | TX |
   | GND | GND |
4. Power the Pico and it joins Wi-Fi (the board LED blinks until it does). Find its address in your router's list of connected devices, or in the `wifi-serial: 192.168.…` line shown in a serial tab with the Pico on USB. Put a fixed address in `STATIC` if you want one.
5. In z2term choose New → Serial → **Network (TCP)**, enter the Pico's address and port **2000**, and connect. The Pico's LED stays on while connected.

- One connection at a time. A new connection closes the previous one (so you can reconnect even if the phone's side dropped silently).
- ⚠ The line is not encrypted. Use it only on a network you trust, such as at home; listing the phone's address in `ALLOW` keeps other machines out.
- Output from the device while nobody is connected is dropped (so old output does not flood in the moment you connect).

### Use the phone as a PC keyboard (Raspberry Pi Pico)

**What you type in a serial tab is typed into the PC the Pico is plugged into, as a keyboard.** The PC sees an ordinary USB keyboard, so nothing is installed on it. It works on PCs where you cannot install software, on the login screen and in the BIOS. You can also paste a long password or command on the phone and have it typed.

```
phone (z2term) ─USB─ USB-TTL adapter ─3 wires─ Pico ─USB─ PC
```

You need: a Raspberry Pi Pico (Pico / Pico W / Pico 2 / Pico 2 W), a USB-TTL adapter (CH340, CP2102 …), and 3 jumper wires (female on both ends if the Pico and the adapter both have pins). The Pico's program is [examples/pico-keyboard/main.py](../../examples/pico-keyboard/main.py).

1. **Put MicroPython on the Pico.** Plug it into a PC while holding BOOTSEL and drop MicroPython's (1.25 or later) `.uf2` for your Pico onto the drive that appears.
2. **Write it from the PC.** With MicroPython's own `mpremote`, install the USB keyboard part and copy `main.py`:
   ```sh
   mpremote mip install usb-device-hid
   mpremote cp main.py :main.py
   ```
   If the PC's keyboard layout is US, first change `LAYOUT = "jis"` in `main.py` to `"us"` (otherwise symbols come out as other keys).
3. **Wire it.** Set the adapter to **3.3 V** (the Pico's pins do not take 5 V). Leave VCC unconnected (the Pico is powered from the PC's USB).
   | USB-TTL adapter | Pico |
   |---|---|
   | TXD | GP1 (UART0 RX) |
   | RXD | GP0 (UART0 TX). Sends what you type back to the phone's screen; typing works without it |
   | GND | GND |
4. Plug the Pico into the PC and the adapter into the phone. Open a serial connection in z2term (speed **115200**) and `z2term keyboard ready (jis)` appears. Then just type.

- It types letters, digits, symbols, Enter, Tab, Backspace, Esc, arrows, Home/End, PgUp/PgDn, Insert/Delete, F1–F12, Ctrl+letter (Ctrl+C …) and Alt+character. Ctrl / Shift / Alt can be combined with arrows and the like.
- ⚠ **Characters outside ASCII cannot be sent as such** (a USB keyboard sends key numbers, not characters). Turn on the PC's input method and type in romaji for Japanese. To switch the PC's input method, press **Ctrl+Space** on the phone; the Pico types it as the Hankaku/Zenkaku key (as Ctrl+Space with `LAYOUT = "us"`). z2term's Hankaku/Zenkaku key sends nothing in a terminal tab, so use this instead.
- ⚠ A very large paste can overflow the Pico's receive buffer (4 KB) and drop part of it; paste long text in pieces. Typing runs at a few dozen characters a second.
- ⚠ If the PC misses keys, raise `KEY_GAP_MS` in `main.py`.
- **A Pico W / Pico 2 W can also take the input over Wi-Fi (no wiring).** Change `SOURCE = "uart"` in `main.py` to `"wifi"`, fill in `SSID` and `PASSWORD`, and write it as in step 2. In z2term, open Serial → Network (TCP) to the Pico's address (printed to the REPL at start) and port 2000. ⚠ The line is not encrypted and whoever connects can type anything into the PC. Use it only on a network you trust, and limit which phones may connect with `ALLOW`.
- Ctrl+H, Ctrl+I and Ctrl+M are the same characters as Backspace, Tab and Enter in a terminal, so they are typed as those.

### Open a remote machine's screen (VNC, 0.8.418)

Every SSH host in 📜 → **Connections** has a **[VNC]** button. It opens **that server's desktop in a new
tab** — the machine over there, not the Linux inside the app.

<img src="../images/shot-vnc-remote.png" width="280" alt="Another machine's desktop (Raspberry Pi OS) opened in a new tab">

Before using it, fill in two fields under **✎ (Edit)** for the host:

- **VNC port** — display `:1` is **5901**, `:2` is 5902 (`5900 + number`). "Screen sharing" on
  Windows and macOS is usually **5900**. A newly added VNC entry starts at 5900.
- **VNC password** — **not the SSH password**; it is the one set on the VNC side.
  ⚠ **Only the first 8 characters count** (that is how VNC works). Leave it empty for a server that
  asks for no password.

Once it is up, it behaves like the app's own GUI tab: by default two fingers scroll, and holding one finger while
moving two more zooms and pans; the same keyboard.

Zooming and panning the GUI never sends wheel input, even when zooming back to fit. By default three fingers scroll inside applications and two fingers zoom and pan (1.1.129–1.2.4 alone made two fingers scroll; 1.2.5 restored this). To switch local GUI desktops, right-click the background (place the pointer there and long-press), then choose Virtual desktops → Previous desktop / Next desktop. The new menu appears after restarting the GUI. GUI menus also use existing Android fonts for Japanese text. Close and reopen GUI after updating to apply the font setup.

### Open a VNC screen inside the phone (z2-vnc, 1.1.21)

A VNC server running in a container or a distro can be opened from the terminal **without registering a connection**.

```sh
z2-vnc          # open 127.0.0.1:5901 (screen :1)
z2-vnc :2       # screen :2 (5902)
z2-vnc 192.168.1.5:5900
```

It asks for the password; type it and press Enter (just Enter if the server has none). Typed in a z2term tab, the screen appears in a new tab. Nothing is saved, so register screens you open often under Connections above to open them with one button.

Example: open a VNC desktop container made with Podman

```sh
podman run -d --name vncdesk --network host <image>
z2-vnc
```

### Run a virtual machine on the phone (z2-vm, 1.1.34)

You can run a **virtual machine** that boots an OS from an ISO file, inside a z2term tab (it uses QEMU). Its screen opens in a tab, the same way as `z2-vnc`.

Install QEMU in your Linux OS first (it is not part of the app). On Arch:

```sh
pacman -S qemu-system-aarch64 qemu-img edk2-aarch64
```

```sh
z2-vm new alpine --iso ~/alpine-virt-aarch64.iso   # create (32G disk, 1G memory, 4 CPUs by default)
z2-vm start alpine                                 # start it and open its screen tab
z2-vm stop alpine                                  # press its power button
z2-vm list                                         # your virtual machines and whether they run
z2-vm check                                        # whether this device can use KVM
```

- **Speed**: an OS for the same CPU type as the phone (aarch64) runs fast with KVM on devices where `/dev/kvm` can be used. On other devices (most of them, and root is needed too), and for PC (x86_64) systems, it runs in slow CPU emulation. Even a small Linux takes a few minutes to boot.
- **Black screen**: the screen stays black until the guest OS draws on it. Some systems print their boot messages only to the serial port, so watch the progress with `z2-vm console <name>` (Ctrl+] to leave; needs `socat`).
- **Memory**: 1G by default. Asking for much more than the device has free can make Android stop z2term (a warning appears when it starts).
- Files live in `~/vms/<name>/`, with the settings in `vm.conf` (edits take effect at the next start). For PC systems use `--arch x86_64` (it is guessed from the ISO name).
- **Change settings and forward ports** (1.1.46). Run `z2-vm set alpine --mem 2G --cpus 2 --iso ~/installer.iso` to apply these settings at the next start. Use `z2-vm set alpine --no-iso` to eject the ISO. For example, `z2-vm set alpine --forward 2222:22 --forward udp:5353:53` forwards TCP on the phone’s `127.0.0.1:2222` to guest port 22 and UDP on `127.0.0.1:5353` to guest port 53. Each invocation with `--forward` replaces the stored forwarding rules. Use `--clear-forwards` to remove them all.
- **Delete a virtual machine (1.1.80)**. Use `z2-vm delete <name>` for a stopped VM. It removes the internal disk, snapshots, settings, and logs in the folder shown. Type the VM name to confirm, or pass `--yes` to skip the prompt. If the VM still holds a USB drive, run `z2-vm stop <name>` to release it first. ISO files in other folders stay in place.
- **Copies and templates (1.1.82)**. `z2-vm clone <name> <new-name>` copies a stopped virtual machine as a whole, including its disk, snapshots and UEFI settings. Port forwarding and the USB drive setting are not copied, so the two do not clash when they run at the same time; set them with `z2-vm set` if needed.

  To run the same OS several times, use a template. `z2-vm template create <name> <template>` copies a VM's disk and freezes it, and `z2-vm new <new-name> --from <template>` makes a VM from it. The new VM's disk only holds the changes from the template, so it stays small. The original VM stays usable.

  ```sh
  z2-vm template create arch base      # copy arch's disk into the template base
  z2-vm new dev1 --from base --mem 2G  # type, CPUs and ISO come from the template unless given
  z2-vm template list                  # templates and their sizes
  z2-vm template delete base           # refused while VMs made from it remain
  ```

  Templates live in `~/vms/.templates/`. VMs made from a template read its disk, so do not move or delete a template folder by hand. Making a template compacts unused space, so it is often smaller than the original disk (the original's snapshots are not copied).
- **Battery and temperature watch (1.1.83)**. While a virtual machine runs, z2-vm can watch the phone's temperature (the battery temperature) and battery level. Nothing is watched by default; set the values and the action for each VM.

  ```sh
  z2-vm set dev --watch temp:45:pause                              # pause and notify at 45°C or above
  z2-vm set dev --watch battery:20:notify --watch battery:10:stop  # notify at 20%, shut down at 10%
  z2-vm set dev --watch mem:500:suspend                            # save and stop when free memory drops below 500 MB (1.1.84)
  z2-vm set dev --no-watch                                         # stop watching
  z2-vm pause dev                                                  # pause by hand
  z2-vm resume dev                                                 # resume
  ```

  Actions are `notify` (notify only), `pause` (pause and notify; press Resume in the notification or run `z2-vm resume` to continue), `suspend` (save the state, stop and notify; 1.1.84) and `stop` (press the power button and notify). `mem` is the phone's free memory in MB, checked every 5 seconds. Android may stop apps without warning when memory runs low, so use it to save before that happens. Giving `--watch` replaces the earlier rules. The battery is watched only while not charging. z2-vm checks every 30 seconds, and each rule acts once; it watches again after the temperature drops by 2°C, the phone starts charging or the battery recovers, or 100 MB more memory is free. Rules take effect at the next start and appear in `z2-vm list`. A paused VM does not use the CPU.
- **Save and continue (1.1.84)**. `z2-vm suspend <name>` saves a running virtual machine, memory included, to a file and stops it. The next `z2-vm start <name>` continues from where it was saved, with everything inside still open. To discard the saved state and start over, run `z2-vm start <name> --fresh` (it asks first; `--yes` skips the question).

  ```sh
  z2-vm suspend dev        # save and stop (z2-vm list shows it as saved)
  z2-vm start dev          # continue
  z2-vm start dev --fresh  # discard the saved state and start over
  ```

  The saved file is at most about the size of the VM's memory (unused memory takes less) and lives in the VM's folder. While a state is saved, z2-vm refuses changes to memory, CPUs and the ISO and refuses restoring snapshots, so the VM can still continue. A VM that uses a USB drive cannot be saved, because the drive may change while it is stopped. Neither can a VM with a shared folder mounted inside; run `sudo umount /mnt/<share>` in the VM first. Right after resuming, the clock inside is behind by the time it was stopped (time synchronisation corrects it after a while). QEMU 8.2 or later is required.
- **Shared folders (1.1.85)**. A Linux guest can read and write a phone folder (through 9p). List folders with `--share <folder>[:<share>][:ro]`; they apply at the next start. Without a share name the folder name is used, and `:ro` makes the share read-only inside.

  ```sh
  z2-vm set dev --share /sdcard/Download                         # share name Download
  z2-vm set dev --share ~/work:src --share /sdcard/DCIM:photos:ro
  z2-vm set dev --no-share                                       # stop sharing
  ```

  The guest does not mount them by itself. `z2-vm start` prints the commands to run in the Linux inside (for example `mkdir -p /mnt/src && mount -t 9p -o trans=virtio,version=9p2000.L src /mnt/src`). To mount every time, add `src /mnt/src 9p trans=virtio,version=9p2000.L 0 0` to the guest's `/etc/fstab`. File owners and permissions stay as they are on the phone. Windows guests have no 9p driver, so this does not work for them. Debian's `genericcloud` image also reports `unknown filesystem type '9p'`, because its small kernel leaves 9p out: install `linux-image-arm64` inside and remove `linux-image-cloud-arm64` and the running cloud kernel, or start from `debian-13-generic-arm64.qcow2`. Shares cannot change while a state is saved (`suspend`).
- **Make a VM from a cloud image (cloud-init, 1.1.86)**. Ubuntu, Debian, Alpine and others publish ready-installed disks (cloud images). z2-vm can make a VM from one without going through an installer; on the first boot cloud-init creates a user and installs your SSH keys. Download the image yourself and pass it (for example Debian's `debian-13-genericcloud-arm64.qcow2`, Ubuntu's `noble-server-cloudimg-arm64.img` or Alpine's `alpine-3.24.4-aarch64-cloudinit-r0.qcow2`; on a phone the arm64 / aarch64 ones run fast).

  ```sh
  z2-vm new dev --cloud ~/debian-13-genericcloud-arm64.qcow2 --mem 2G
  z2-vm start dev
  ssh -p 2222 user@127.0.0.1          # use the port shown when it was made (a few minutes after start)
  ```

  - The user name is `user` (change it with `--user`). `sudo` works without a password (Alpine has no `sudo`; install and use `doas`).
  - The first boot is slow. On a phone without KVM (emulated CPU) it took 7–11 minutes, sometimes longer, until cloud-init finished and SSH worked (Alpine, aarch64, 512M of memory). Later boots are faster (about 6 minutes in the same case).
  - The public keys in `~/.ssh` (such as `id_ed25519.pub`) are installed; use `--ssh-key <public key>` for another key. Add `--password` (asked on the spot) if you also want a password to log in from the screen (VNC).
  - SSH is forwarded automatically from a free phone port (from 2222) to port 22 inside. `z2-vm start` shows how to connect too.
  - The disk is grown to 16G (set it with `--disk`; it is never shrunk), and the OS inside expands into it on the first boot. The image is copied, so you can delete the original file.
  - The settings disk (`seed.img`) lives in the VM's folder and can stay attached (later boots skip it).
- **Virtual TPM (1.1.87)**. A VM made or set with `--tpm` gets a virtual TPM 2.0 (Windows 11 needs one to install). Install `swtpm` in the Linux OS (Arch: `pacman -S swtpm`; it is not part of the app).

  ```sh
  z2-vm new win --iso ~/Win11_ARM64.iso --tpm --mem 4G --disk 64G
  z2-vm set dev --tpm        # add it later (from the next start)
  z2-vm set dev --no-tpm     # remove it
  ```

  The guest OS needs a TPM driver (the TIS kind; without it the TPM is not visible inside. On Debian the small `genericcloud` kernel has it but the regular `linux-image-arm64` does not, so there you get either the TPM or shared folders (9p). Alpine's `virt` kernel does not have it). The TPM contents stay in `tpm/` in the VM's folder and are reused at the next start. `z2-vm clone` copies them too. It cannot be added or removed while a state is saved (`suspend`). Secure Boot is not handled yet (the Windows 11 installer checks for UEFI boot, not for Secure Boot being on).
- **Internal disk snapshots** (1.1.46). Save the contents of `disk.qcow2` while the VM is stopped. Starting, stopping, changing settings, managing snapshots, and deleting a VM require `flock` in the Linux environment to prevent concurrent operations on a VM.

  ```sh
  z2-vm snapshot alpine create before-update
  z2-vm snapshot alpine list
  z2-vm snapshot alpine restore before-update
  z2-vm snapshot alpine delete before-update
  ```

  Restore rewinds the disk to the saved point. Save any newer data you need first. The snapshot covers only the internal disk.

- **Install an OS onto a USB drive** (`--target-usb`, 1.1.40): the USB drive plugged into the phone becomes the virtual machine's disk, and the installer puts the OS onto it. A PC can then boot from that drive. It works with the z2k engine (the drive is connected with z2-disk).

  ```sh
  z2-vm new usb --iso ~/alpine-virt-x86_64.iso --target-usb   # no internal disk is made
  z2-vm start usb                                             # pick the USB drive (sda) as the target in the installer
  z2-vm stop usb                                              # stopping gives the drive back to Android
  z2-vm start usb --no-iso                                    # check that it boots from the USB drive
  ```

  Boot the PC the same way as the virtual machine (UEFI by default). If the installer offers to also install to the removable path (`EFI/BOOT/BOOTX64.EFI`), choose it. Pick a generic kernel rather than one for virtual machines (on Alpine, `setup-disk -k lts`). On this device, booting and installing x86_64 Alpine took about 10 minutes.

  If the PC seems to stop at "Loading initial ramdisk", the kernel arguments contain `console=ttyS0` (installing over the serial line of `z2-vm console` makes the installer copy it). The PC screen then shows no boot messages: on the OS on the USB drive, remove `console=ttyS0,…` from `GRUB_CMDLINE_LINUX_DEFAULT` in `/etc/default/grub` and run `grub-mkconfig -o /boot/grub/grub.cfg` (to try it once, press `e` on the GRUB screen and delete it there). Installing on the `z2-vm screen` display avoids this.
  An installed Alpine waits only 5 seconds for its root disk while booting. A slow USB drive that takes longer to get ready stops at "Mounting root failed" (`usbdelay` does not help). Use a faster drive, or type `mount -t ext4 /dev/sdb3 /sysroot; exit` in the shell it stops at to carry on (`sdb3` being the root partition).

### Write a bootable ISO to a USB drive plugged into the phone (z2-disk, 1.1.38)

You can write an ISO that boots a PC to a USB drive plugged into the phone, format the drive, or back up or clone the entire disk. **It works with the z2k engine** (choose z2k in ⚙ › Linux environment › Execution engine, then use a new tab).

When you plug in a USB drive, Android asks "Open Z2Term?"; choose z2term. That also gives the USB permission (if the prompt does not appear, run `z2-usb allow`).

```sh
z2-disk list                                  # USB drives plugged in, and what is connected
z2-disk write ~/alpine-x86_64.iso --verify    # write a whole ISO, then compare it (bootable Linux and similar)
z2-disk write ~/raspios-arm64.img.xz          # unpack a compressed disk image while writing it (Raspberry Pi and similar)
z2-disk make ~/Win11_English_x64.iso          # make a bootable USB drive from a Windows installation ISO (UEFI)
z2-disk format exfat --gpt --label DATA       # format as exFAT with GPT
z2-disk backup ~/usb.img 1                    # back up all of disk 1 to a new image
z2-disk clone 1 2                             # clone disk 1 to disk 2
```

- **Disk images and compression (1.1.89)**. Besides ISOs, `write` writes whole disk images (`.img`). Images compressed with xz, zstd or gzip (such as `.img.xz`, `.img.zst` and `.img.gz`) are recognized from the start of the file, and unpacked while writing. With `--verify`, they are unpacked again and compared after writing. Unpacking uses `xz`, `zstd` and `gzip` from your Linux OS. `SHA256SUMS` and `--sha256` are checked against the compressed file, as distributors publish them. `z2-disk verify` also accepts compressed images.
- **Dry run (1.1.76)**. For example, `z2-disk format ext4 --gpt 1 --dry-run` shows the target and planned format. It works with `write`, `make`, `format`, `backup`, `clone`, and `erase`. The command resolves USB devices from the current list and exits after printing the operation. Capacity and tool checks happen during execution.
- **Check the ISO’s SHA-256 (1.1.77)**. Pass `--sha256 <64 hex digits>` to `write` or `make`, or put a matching entry in `SHA256SUMS` beside the ISO. A hash mismatch stops the operation before the drive is attached. A dry run shows the expected hash.
- **Progress (1.1.77)**. With compatible versions of `dd` and `awk`, `write`, `backup`, and `clone` show an estimate of the remaining copy time. `format` and `make` show the current stage.
- **Check before erasing**. Before writing, formatting, or cloning, the command shows the target drive's name, size, and partitions and asks you to type `yes`.
- **Formatting**. `format` creates one partition as FAT32, exFAT, NTFS, ext4, Btrfs, XFS, or F2FS. The default is FAT32 with MBR. Use `--gpt` to use capacity beyond 2 TiB on a disk with 512-byte sectors. The filesystems Android's file manager can read depend on the phone.
- **Choose partition sizes (1.1.79)**. List `--part FORMAT:SIZE[:LABEL]` options in order. For example, `z2-disk format --gpt --part ext4:2G --part swap:1G --part exfat:rest 1` creates a 2 GiB ext4 partition, a 1 GiB swap partition, and an exFAT partition using the remaining usable space on USB drive 1. Use whole `M` (MiB), `G` (GiB), or `T` (TiB). Use `rest` on the final partition, or omit it to leave the remaining space unallocated. Use up to four partitions with MBR or sixteen with GPT. Each `--part` can include a label.
- **Review the layout**. Repartitioning replaces the whole disk’s partition table. Use `--dry-run` to preview the requested layout. When running the operation, z2-disk checks that the layout fits before writing the table.
- **Backup and cloning**. `backup` saves the whole disk, including its partition table and unused space, to a new file. The destination needs as much free space as the capacity of the source disk. For `clone`, specify both source and target. To restore a backup of a disk with 512-byte logical sectors, use the image path prefixed by `file:` as the source. The target must have the same capacity and logical sector size as the source. Both commands always compare SHA-256 hashes of the source and copy afterwards.
- **Handing a drive between Android and z2-disk (1.1.81)**. If Android has the selected drive mounted, z2-disk asks before taking it (type `yes`; `--yes` skips the question). It flushes pending writes (`sync`) first, but files Android is still writing may be damaged. After z2-disk disconnects the drive, it waits up to 10 seconds for a mount of the same drive under `/storage` only when the drive has a FAT, exFAT or NTFS partition. It does not wait for drives that only have formats Android cannot open, such as ext4.
- **USB SSDs (1.1.92)**. SSDs that Android connects over UAS are supported when they also offer Bulk-Only Transport (BOT). z2-disk switches to BOT while it uses the drive and hands it back to Android on detach. UAS-only devices are unsupported.
- **Concurrent operations (1.1.81)**. While another z2-disk operation is using the same USB drive (or image), retry when it finishes. Operations on different USB drives can run side by side. To use a USB drive assigned to a virtual machine, stop that VM first.
- **Tools**. Formatting requires `sfdisk` (util-linux) and the Linux package for your chosen format. Use dosfstools for FAT32, exfatprogs for exFAT, ntfs-3g or ntfsprogs for NTFS, e2fsprogs for ext4, btrfs-progs for Btrfs, xfsprogs for XFS, and f2fs-tools for F2FS. The `make` command uses 7zip and mtools, plus wimlib when needed. The command names missing packages.
- **Keep changes (a portable Linux)**: `z2-disk write <ISO> --persist` makes a save area (ext4) in the free space after the ISO and changes the boot settings. Packages you install and files you create after booting are still there next time. Supported ISOs (all need `e2fsprogs`). The save area is fully prepared while writing, so on large drives writing takes a few minutes longer (1.1.94):
  - **Arch Linux**: the save area is labeled `Z2PERSIST`, and `cow_label=Z2PERSIST` is added to the boot entries. It works when the PC boots the drive in UEFI mode (not with legacy BIOS boot). Also needs `mtools`.
  - **Ubuntu (1.1.89)**: labeled `writable`; `quiet splash` in the boot settings becomes `persistent`. Works with UEFI and BIOS boot. While it starts, text scrolls by instead of the logo.
  - **Debian live (1.1.89)**: labeled `persistence` (with `persistence.conf` inside); `quiet splash` in the boot settings becomes `persistence`. Works with UEFI and BIOS boot. While it starts, text scrolls by instead of the logo.
  - Not for compressed images. The changes are inside the ISO area, so a later `z2-disk verify` reports them as differences.
- **Kinds of ISO**: most Linux ISOs boot when written whole with `write`. A Windows installation ISO does not boot that way, so use `make` (an install.wim over 4GB is split to fit).
- **Read and write files (1.1.75)**. For example, `z2-disk mount 1 p2` opens the second partition on USB drive 1. Open the contents from the shell under `/run/z2disk-mounts/<name>/`. You can omit `pN` when there is one partition. With no partitions, the command opens the whole disk. Use `file:/absolute/path/disk.img` for a disk image. To mount a drive already connected with `attach`, finish using it and run `detach` first. z2-disk waits up to 60 seconds for the mount (1.1.81). If it does not finish in time, z2-disk stops the driver and disconnects the drive.
- ext2/3/4 needs `fuse2fs` and NTFS needs `ntfs-3g`. On Arch Linux ARM, run `pacman -S fuse2fs` or `pacman -S ntfs-3g` to install the driver for your filesystem. When finished, close your files, leave the mounted directory, and run `z2-disk unmount <name>` with the name shown earlier. With one mounted filesystem you can omit its name.
- To use your own tools, `z2-disk attach` shows the drive in `/run/z2disk/usb0/` as `disk` (whole) and `p1`..., and `z2-disk detach` gives it back.

### Open a Windows desktop (RDP, 0.8.459)

**[RDP]** sits in the same place as VNC. In 📜 → **Connections** → **✎ (Edit)** → "Services via this SSH
host", press **+ RDP** and the destination gains an RDP button.

Three things go in:

- **Service host** — the address of the machine **as seen from the SSH server**. If it is the machine
  you SSH into, leave it as `localhost`.
- **User / password** — the login on the far side (**RDP requires them**).
- **Domain** — only for a machine joined to a domain. Leave it blank otherwise.

**Leave the port at 3389 and leave SSH port forwarding on.** Pressing the button connects over SSH
first and opens the desktop through that tunnel, so the desktop never has to be reachable from
outside — being able to SSH in is enough.

**The first time, a dialog shows the fingerprint of the host's certificate.** It works like an SSH host
key: press "Trust and connect" and it is remembered. It stays quiet after that, and only asks again if
the fingerprint ever changes.

⚠ **The far side must require Network Level Authentication.** On Windows, turn on the Network Level
Authentication option for Remote Desktop. If it is off, you get a message that says exactly that
rather than a bare "could not connect".

⚠ **RDP is still being built.** **0.8.478 puts a Windows screen on the phone** (the RDP 8 graphics
pipeline plus RemoteFX). The mouse and keyboard work too (0.8.476). **Rotating the phone or resizing
the split rebuilds the remote desktop at that size** (0.8.480); ⚠ the screen goes blank for a moment
while it is rebuilt. VNC deliberately does not do this: there you are looking at **a real screen that
is already running**, and resizing it would change someone else's environment. An RDP connection
creates its own session every time, so nothing is left behind on the peer.

**The peer's audio plays on the phone** (0.8.481), with nothing to configure. ⚠ It stays silent if the
host is set up not to redirect audio. ⚠ **Nothing played before 0.8.491** — this side was telling the
peer it wanted no audio, and was missing part of what a client must declare to be sent any. That was
never a problem on the remote end. Sound drops out when the link is congested, but **the screen and
your input never stall for it** — audio is never waited on.

**A whole folder can be handed over** (0.8.494). Separately from copying files one at a time,
**a folder on the phone can be opened directly from the far desktop.**

Turn on **"Share a folder"** under RDP in 📜 → Connections → **✎ (Edit)**.

- **Shared folder on this device** — leave it blank to use `/sdcard/Download/z2term`
  (**the same place files you receive land in**). Type a path only if you want somewhere else.
- **Share name** — the name shown on the far side. Blank means `z2term`.

On Windows it opens as **`\\tsclient\z2term`** — paste that into Explorer's address bar, or open
it under "This PC". **The far side can read, create, change and delete files there**, so anything
you want back on the phone just needs to be dragged into that folder.

⚠ **It is off by default.** The folder is visible to the far side only while it is on.
**Point it at a folder you are willing to hand over** — nothing outside that folder is visible.

**Files travel by copy and paste too** (0.8.482), though the two directions differ slightly.

- **Phone → peer**: press the **📎 button** in the GUI toolbar, pick your files (several at once is
  fine), then paste (Ctrl+V) on the remote screen. They arrive as an ordinary file copy.
  ⭐ **The 📎 button is new in 0.8.484.** It used to be "copy on the phone, then paste", but
  **many Android file managers keep a "copy" inside their own app**, where nothing else can see it.
  📎 always gets the files through.
  ⚠ The button appears **on RDP screens only** (VNC shares text alone). You can hide it under
  ⚙ Settings › Display › Toolbar.
- **Peer → phone**: copying a file on the remote screen shows **a small "📎 name and N more
  [Receive]" strip along the bottom of the screen**. ⭐ **Nothing is transferred until you tap it**, so
  copying a file to move it around on the remote machine sends nothing to the phone; ignore the strip
  and it goes away, or **close it right away with the ✕ next to [Receive]** (0.8.485). Tapping [Receive] **saves into the `z2term` folder inside Downloads** — you are
  never asked where to put it. ⭐ It also goes onto the phone's clipboard, so **apps that accept a
  pasted file take it directly**; apps that do not can still open it from their own file picker under
  Downloads → z2term.

⚠ Whole folders are not sent (only the files inside). ⚠ A transfer that breaks is deleted rather than
left half-written. ⚠ Files received while the app is in the background are still saved, but they do
not reach the clipboard — Android only lets the foreground app write to it.

**Copied text travels both ways** (0.8.475). While you are looking at a VNC or RDP screen, text you copy on the phone reaches the far side, and text copied there arrives on the phone. Japanese text survives the trip.

**📜 → Connections works from the GUI screen too** (0.8.475). It used to be hidden, so reaching another server meant going back to a terminal tab first. Double-tapping 🔅 for the brightness bar works there as well now.

- **The white arrow is the cursor you control** (0.8.427). Its position survives leaving the tab and reconnecting. **It is the only arrow on screen** (0.8.431; before that the pointer drawn by the server sat next to it and you saw **two**).
- The default is **relative mode**: the cursor moves by the distance your finger moves. Press **🖱 in the GUI toolbar** to switch to **absolute mode**, where the cursor jumps to the place you touch (0.8.431; 🖱 lights up in absolute mode, and a green ring appears at the arrow root). ⚠ Through 0.8.430 this lived on a **double-tap of 📜**, which is visible nowhere on screen and has nothing to do with a command list, so it is now **a button of its own, shown only on GUI tabs** (never on terminal tabs; hide it under ⚙ Settings › Display › Toolbar).
- **A single tap is a left click** and **a double tap is a double click**, as before.
- **A right click is a press and hold** (0.8.431). Keep your finger still and **a green ring sweeps around the arrow tip; lift your finger after it closes and the right click is sent** (1.1.114). The phone vibrates when the ring closes. ⭐ **Even after the ring has closed, moving your finger cancels it** and you carry on moving the cursor — pausing to decide where to go no longer pops up the menu by itself. The ring itself waits 0.25 s before appearing, so slow pointer movement is less likely to be mistaken for a hold.
- **The hold timing can be changed in ⚙ Settings › GUI** (1.1.114): "GUI long press: wait before the ring appears" (default 0.25 s; 0.4 s in 1.1.129–1.2.4 only) and "GUI long press: ring fill time" (default 0.25 s). Lengthen the first if slow movement brings up the ring, the second if the ring closes too quickly.
- **Hold with one finger and act with another** (1.1.115, as on a laptop touchpad). Rest the first finger, wait a moment (the "GUI tap and hold: wait before the next finger" time; default 0.25 s, 0.05–1 s, 1.1.127), then place a second finger. **Nothing is assigned by default**, so add combinations below to use it (1.2.5; 1.1.115–1.2.4 came with "swipe = left drag" and "tap twice = right click", so placing the second finger slowly dragged instead of panning).
  - **Swipe with the second finger = drag** (move a window, select a range). The button stays held until you lift the resting finger, so you can lift and re-place the second finger to keep going.
  - **Tap twice with the second finger = right click.** A single tap does nothing, so touching after a drag selection does not turn it into a menu.
  - Placing two fingers almost together is a two-finger gesture (scroll by default).
- **Pointer speed and acceleration are in ⚙ Settings › GUI** (1.1.115): "GUI pointer speed" (default 1.00×) and "GUI pointer acceleration" (Off / Low / Medium / High, default Off). With acceleration, slow movement is fine and a quick swipe travels far. It applies in relative mode only.
- ⭐ **Choose what each touch does** (1.1.116). ⚙ Settings › **GUI** (its own heading from 1.1.118, separate from Linux environment, with the touch settings listed right there instead of on a separate screen) lists the **gestures in use** (the defaults included). Tap a row to change it, or **Add a combination** to assign a new one (1.1.125). Pick from top to bottom:
  - **Keep holding**: none (on its own) / **tap and hold** / **double-tap and hold**.
  - **Gesture**: on its own — tap, double tap, long press then lift, double tap then move, two-, three- or four-finger tap, move two or three fingers, two- or three-finger swipe left or right. With a hold — **tap, tap twice or swipe** with another finger; **pinch in / out, tap or move** with two more fingers; **tap or move** with three more fingers (the same for both holds; two and three fingers from 1.1.128). Example: tap and hold + move two more fingers = zoom and pan.
  - **Action**: what that gesture can do (listed below). Pick "Nothing" to remove it.
  - Tap and press: left click / right click / middle click / double click / **send keys** / nothing. Write keys like `Ctrl+C`, `Alt+Tab`, `Ctrl+Shift+T`, `Escape`, `F5` (modifiers Ctrl, Shift, Alt, Super; write `Shift+A` for a capital).
  - One-finger moves (double tap then move, hold + swipe): left drag / right drag / middle drag / move the pointer / scroll / nothing.
  - Two- and three-finger moves: zoom and pan / scroll / nothing.
  - **Pinch in / out with two fingers** (1.2.28): with no holding, the change in distance between two fingers can have its own action: zoom (the local view only) / Ctrl+wheel (zoom in the GUI app) / scroll / nothing. The default is nothing, in which case it stays part of “move two fingers” (zoom and pan) as before. With an action chosen, it counts as a pinch only when the distance changes more than the fingers' midpoint moves; moving them in parallel stays “move two fingers”. A one-finger move cannot be reassigned, because in touchpad use it is the only way to move the pointer.
  - **Two- and three-finger swipes left and right** (1.1.119): pick a tap-style action (a click, a key combination and so on) for each direction. For example, three fingers left → `Alt+Tab` to switch windows, two fingers right → `Alt+Left` for the browser's Back. Each swipe acts once. By default all of them do nothing, which keeps the usual moves (1.1.129–1.2.4 alone sent `Alt+Left` for two fingers right and `Alt+Right` for two fingers left); only a sideways swipe in a direction with an action counts as a swipe, and vertical moves and pinches work as before.
  - A **four-finger tap** (1.1.119) joins the taps (nothing by default).
  - **Scroll speed and direction** (1.1.119): "GUI scroll speed" (default 1.00×, 0.25–4.00×) and "GUI reverse scroll direction" (default off = content follows your finger, as on a phone; on = the same direction as a mouse wheel). They apply to one-finger, three-finger, hold-one-finger and pinch scrolling (the direction of Ctrl + wheel zoom does not change).
  - **Scrolling that carries on after you lift** (1.2.14): “GUI keep scrolling after lifting the finger” (on by default). Flick and release, and scrolling carries on at that speed, slowing down until it stops. Touch the screen to stop it; the same finger then moves the pointer (lifting without moving is not a click, 1.2.15). Once the scrolling looks stopped, touches are ordinary again (1.2.25; before, the glide lingered a little after it looked stopped, so a long press or press-and-drag right after scrolling did not work). ⚠ GUI apps can only be sent whole wheel notches, so it never moves by less than one notch (slowing down means the notches come further apart). Scrolling goes to **the pointer** when you use the screen as a touchpad (relative) and to the finger when you touch the screen directly (absolute); up to 1.2.13 it went to the finger even in relative mode.
  - **Default assignments** (the behaviour up to 1.1.113, restored in 1.2.5): tap = left click, double tap = double click, long press then lift = right click, double tap then move = left drag, move two fingers = zoom and pan, move three fingers = scroll. Everything else does nothing. 1.1.129–1.2.4 used the author's own assignments as the defaults, which changed things for everyone else, so they were dropped; pick them here if you want them. "Reset to defaults" restores them all. If both double tap and double tap then move do nothing (or the latter just moves the pointer), a tap's left click is sent at once instead of waiting.
  - The wait before **tap and hold** is recognized can be changed separately from the long-press ring (1.1.127). Shorter reacts sooner, but in two-finger gestures (zoom and pan, two-finger tap, swipes) a finger that lands slightly before the other is more likely to be taken as tap and hold (if tap and hold + swipe is a left drag, a two-finger move becomes a left drag). Below 0.1 s, place both fingers together for two-finger gestures.
  - The **double-tap interval** (default 0.3 s, 0.1–1 s) and **how long still counts as a tap** (two- and three-finger taps and taps while holding one finger; default 0.4 s, 0.1–1.5 s) are on the same screen (1.1.117). A shorter interval delivers a tap's left click sooner; a longer one catches slower double taps.
  - For **tap and hold**, rest the first finger a moment (the "GUI tap and hold: wait before the next finger" time; default 0.25 s, 0.05–1 s, 1.1.127) before adding the second; for **double-tap and hold**, keep the second tap of a double-tap down and add another finger (1.1.115, 1.1.118). Tap and tap twice take tap actions, swipe takes drag, scroll and so on (a drag holds until the resting finger lifts), and pinch takes zoom the screen / Ctrl + wheel to zoom inside the app / scroll. By default nothing is assigned (a hold with nothing assigned stays a two-finger gesture; 1.2.5). When both tap and tap twice have an action, the single tap waits for the double-tap interval. **Pinch and the two- and three-finger gestures use that many fingers besides the one you hold** (three in all for a pinch; 1.1.126, 1.1.128). When both pinch and "move two more fingers" have an action, it is a pinch if the fingers first move mostly closer or apart, otherwise a move.
  - "Reset to defaults" now also returns **timings, speed, acceleration and scroll speed and direction** to their first values (1.1.118, 1.1.119; it asks first).
  - Moving one finger always moves the pointer. The same settings apply to every GUI tab: local GUI, VNC, RDP and virtual machines (`z2-vm`).
- ⚠ **Tapping or dragging shows no ring**. **The ring only appears once the touch is clearly not a tap** (after 0.4 s by default) and then closes over the next 0.25 s by default (0.8.438; both adjustable in Settings from 1.1.114) — it does not flash on every tap.
- To **drag** (move a window, select a range), **double-tap and keep moving**. ⭐ **Move straight away — no pause needed** (0.8.436). ⭐ **And no time limit** (0.8.435): holding the second tap still never ends the decision, so you can take aim first. ⚠ **Holding the second tap for a right click is gone** — the press-and-hold covers it, and it was getting in the way of dragging.
- ⚠ **A single tap's left click reaches the server 0.3 s after you lift** (0.8.436). Sent any sooner, a drag that follows looks to the server like **a double click that was then dragged** (through 0.8.435 you had to pause after a double tap for a drag to work). ⭐ **The on-screen cursor still follows your finger instantly** — only the button press waits. The next tap flushes it immediately, so tapping in quick succession never loses a click.
- To switch the remote Japanese input method, place **Half/Full** (or Convert, Non-convert, Kana or Eisu) anywhere in the custom key-layout editor. If the remote uses `Ctrl+Space` or `Super+Space`, place that modified key instead.

- ⚠ **The server decides the size of the screen.** z2term never resizes it to fit your frame — it may
  well be a screen somebody is sitting in front of. If it looks small, pinch to zoom.
- ⚠ **A server that only listens to itself will not accept you** (the default on most Linux boxes).
  Open a terminal tab, run `ssh -L 5901:localhost:5901 <host>` to forward it, and point the host
  field at **`127.0.0.1`**.
- When it fails, the middle of the screen tells you **what to fix** (nothing listening / wrong
  password / a password is needed / an unsupported method).

### Grouping the commands you use most (0.8.387)

A **group bar** sits at the top of the **snippet tab in 📜**.

- **`+ Group`** makes a shelf ("daily", "git", …); tapping it lists only the snippets on that shelf. **"All"** brings everything back. Under "All", each row shows its group name above the command (ungrouped ones show none; 1.0.26). Each group has its own colour for the name, and with a group open the command names are shown in that colour (1.2.79, 1.2.81; eight colours assigned in the order of the groups). The group you picked last is selected again the next time you open the tab (0.9.4).
- Which shelf a snippet sits on is chosen in the **Group field inside ✎ (edit)**. With a group open, "+ New" creates the snippet **already on that shelf**.
- **Tap the name of the open shelf again** (it carries a `✎`) to rename or delete it. ⚠ **Deleting a shelf never deletes the snippets on it** — they go back to "Ungrouped" and stay listed under "All".
- You can still reorder while a shelf is open. Press **Edit** in the header and **drag a row by the ≡ just left of its ✕** up or down, then press **Done** (1.0.29). Shelf (group) chips get a ≡ too and can be dragged left or right. While editing, ✎ and QR are hidden, a **✕** appears, and tapping a row does not insert the command. ⚠ Doing so leaves the order of snippets on other shelves untouched.
- **Shelves (groups) can be reordered while editing too** (1.1.118): drag the shelf chips left or right.
- **Deleting also lives in Edit** (1.1.118). ✕ takes a row off the list without asking, and **Undo** above the list brings rows back one at a time. They are actually deleted when you press **Done** (or close the command sheet). The normal list shows no ✕.
- **While Edit is on, swiping down or tapping outside does not close the command sheet** (1.2.10; the same for Edit in connections, resident servers and automation rules). Back acts as **Done**. To close the sheet, tap the handle at the top.
- Shelves travel in the backup, so a new phone gets the same shelves back.

### Reusing a command you typed before (History)

**📜 → the "History" tab** lists the commands you ran in the terminal, **newest first**.

- Type in the field at the top to filter. **Space-separated words all have to match**
  (`git log` also finds `git --no-pager log`).
- Tapping a command only **puts it on the input line** — it is not run. Edit it, then press ⏎.
- The content is the shell's own history (`~/.bash_history` and `~/.zsh_history`), so it matches
  what `history` shows in the terminal. The app does not keep a separate copy.

---

## 6. Installing software (packages)

It depends on which Linux is running inside.

| Distro | Example command |
|---|---|
| Alpine | `apk add git vim` |
| Ubuntu / Kali | `apt update && apt install git vim` |
| Arch | `pacman -Sy git vim` |

You can pick a distro in **⚙ Settings → Distro** (the first time triggers a download). The OS you pick opens in a **new tab** and the tab you were using stays as it is (0.9.23; before that the current tab was rebuilt and whatever was running in it was lost).

**The first time you open Arch**, the tab prints "🔑 Setting up the pacman keyring" and takes tens of seconds (0.8.316).
That builds the keys used to verify package signatures; it happens once and needs no network. Let it finish
(Ctrl-C is fine — the next tab retries). ⚠ Until it completes, `pacman` fails to install **anything** with
`error: required key missing from keyring` (the GUI install and `sshd` stop for the same reason).

**Using the AUR on Arch**. With yay 13 installed, open a new tab and use `yay -S package`. Shells opened through the built-in SSH server work the same way. The root warning still appears. Builds run as a regular user (alarm when present). If there is none, the first run creates z2aur, an account without login used only for builds. Run `yay --z2-arm64 package` to fetch the recipe without building. If ARM64 is missing, review the suggested changes and search matches. Check each candidate’s actual downloads for compatibility. A failed single-package `-S` also checks the matching cache entry if present.

Switching users does not guarantee isolation on Android. Review the recipe and its sources before proceeding and use only trusted packages. Run `/usr/bin/yay` directly to bypass the helper.

### When a service fails to start

Use `z2compat check` or `z2doctor --linux` to probe systemd, both D-Bus connections and access to process and hardware information. A dash pair means unavailable or unconfirmed. An unresponsive systemd manager is normal on Android. Use `z2compat session COMMAND` for a session bus. Only run `z2compat bus-start` if you need the system bus. It requires the distro’s D-Bus package and configuration. Stop it with `z2compat stop system-bus`.

- Preview packages with `z2compat plan PACKAGE`. On Arch this shows download URLs. Run `z2compat install PACKAGE` to use apt-get, apk or pacman. On failure the tool prints diagnostics and returns the original exit code.
- Use `z2compat start NAME COMMAND ARGS...` for a foreground service. `z2compat status NAME` checks process liveness. Check port readiness separately. `z2compat log NAME` prints the tail of the latest launch log.
- Use `z2compat stop NAME` or `z2compat restart NAME COMMAND ARGS...`. Service control requires Python 3.9 or later with pidfd support. A service started with `z2compat start` is not restarted when it dies, nor at boot.
- For a service that should be restarted when it dies and come back at boot, use `z2compat enable NAME` (1.2.116). It reads the start command from a systemd file such as `/usr/lib/systemd/system/NAME.service`, registers it as a resident server under 📜 › Servers and starts it. If the file uses a form it cannot run (such as `Type=forking`, which forks into the background), it says why; give a foreground command yourself with `z2compat enable NAME COMMAND ARGS...`. To bring it back at boot, turn on Auto-start on boot in 📜 › Servers. `z2compat disable NAME` stops it and removes it from the list (servers you added yourself are only stopped). Resident servers run on the OS selected in the app, so run this in a tab of that OS.
- If files created by ordinary users appear owned by root, try `z2compat owners COMMAND` in a new z2k tab. Experimental metadata persists in extended attributes and is visible to other commands using this mode. It cannot recover past ownership or isolate users.

### Running programs built for another CPU

z2k now prefers an installed copy of Box64 for x86_64 programs and uses QEMU when Box64 is absent. z2k looks for an executable ELF for the host CPU at `/usr/local/bin/box64` and then `/usr/bin/box64` in the current OS. Neither Box64 nor QEMU is bundled.

Execution by file descriptor, a custom process argument zero (such as with `exec -a`), and direct exec paths without a slash require QEMU. Use `Z2K_X86_64=qemu ./program` if a program fails under Box64. z2k never retries a started program automatically to avoid running it twice.

Install Box64 in the Linux environment. If Arch Linux ARM has no package, consult the [Box64 installation guide](https://github.com/ptitSeb/box64/blob/main/docs/COMPILE.md) and place the ARM64 build for your device at one of the paths above. Automatic launches hide startup logs by default. Use `BOX64_LOG=1 ./program` to check whether Box64 runs.

For QEMU, install `/usr/bin/qemu-<CPU>` or `/usr/bin/qemu-<CPU>-static` (for example, `/usr/bin/qemu-x86_64`). Supported targets are x86_64, i386, aarch64, arm and riscv64. In foreign containers z2k also checks the original OS for static QEMU. Dynamically linked programs may need libraries for the target CPU. Without a suitable emulator you get an exec format error.

---

## 6.5. Running `claude` (Claude Code)

In a tab of any OS, just run the official installer (0.9.19).

```sh
curl -fsSL https://claude.ai/install.sh | bash
```

When it finishes, type `claude` to start it. It installs into `~/.local/bin`, which is on PATH
out of the box, so there is nothing to add to `~/.bashrc`.

> Notes
> - This setup is needed **once per OS** (the program itself is stored separately per OS; your
>   login and settings are shared).
> - On Alpine, install `apk add bash curl libgcc libstdc++ ripgrep` first.
> - Up to 0.9.18 it could not be installed on Alpine, and on the other OSes you had to put it on
>   PATH yourself. A `PATH` line you added to `~/.bashrc` back then is harmless if left in place.
> - The actual files live in `~/.local/share/claude/versions/<version>`, and `~/.local/bin/claude`
>   is a shortcut (symlink) to them.

---

## 7. Connecting to Z2Term from a PC (SSH server)

**Slow input with the screen off?** Turn on Settings › Battery and network › Prioritize SSH response with screen off (off by default). This applies to the built-in `sshd` run as a resident server. Only while someone is connected does it keep the CPU awake, even in low-power mode. Battery use rises only during connections; with no SSH connection, it stays the same. Restart the resident `sshd` to apply keepalive changes after finishing your work, since restarting disconnects clients. During a connection with the screen off, the phone pings the Wi-Fi router about every 50 ms. The pings stop after 2 minutes without activity and resume on the next activity (1.2.201; the first few seconds after that may respond slowly). Output that keeps changing on its own does not count as activity; file transfers do. An open connection still keeps the CPU awake, so close unused SSH sessions. Probes are skipped on VPNs and networks without a supported gateway.

You can turn your phone into an SSH server and log in from a PC.

1. Run `passwd` in the terminal to **set the root password** (first time only).
2. Type **`sshd`** in the terminal. → The SSH server (dropbear) starts.
   - The Settings (⚙) → "Start sshd" button does the same thing.
3. Connect from the PC to the IP shown:
   ```
   ssh -p 2222 root@<phone's IP>
   ```

**Changing the port**
- Edit `Port` in `/etc/ssh/sshd_config`, and `sshd` will start on that port.
- For a temporary change, you can also specify it like `sshd -p 50000`.
- Note: the port number must be **1024 or higher** (lower ports are blocked by phone restrictions).
- The command shown on the home screen widget and in the SSH help under ⚙ Settings also reads the `-p` of the `sshd` you registered as a server, so it shows the port that is actually opened (1.0.58).

**Keeping it running**
- Register `sshd` (or `sshd --lan` to expose it to the LAN) under Command list → Servers and it keeps running without opening the app.
- When started as a resident server it automatically runs in **foreground (stay-alive) mode** even without `-D` (0.8.165; before that it was restarted every few seconds, so connections were refused or dropped shortly after connecting).

> Tip: plain `sshd` runs the bundled lightweight dropbear; the button in Settings and the resident server use it too.
> To use OpenSSH `sshd`, install it yourself and start it **by its full path**, e.g. `/usr/sbin/sshd -p 50000`
> (`/usr/bin/sshd` on Arch). Connections work from 0.9.33; before that every connection was dropped.

---

### Keeping a tunnel running (get in from outside, bring a service here)

Editing a host in 📜 → "SSH / SFTP" lets you add **port forwards**, in one of three kinds.

⚠ **Up to 0.8.493, opening the connection from an SSH tab installed `-R` as `-L`** (fixed in
0.8.494). Turning **Resident** on always did the right thing, so anyone using these as resident
tunnels was unaffected.


| Kind | What it does | Example |
|---|---|---|
| **-L** | brings **a remote service here** | view your home PC's web server at `127.0.0.1:8080` on the phone |
| **-R** | lets **the remote reach this device** | ssh into the phone from your home server while you are out |
| **-D** | **goes out through the remote** (SOCKS, 0.8.524) | browse the wider internet from the phone over your home line |

**Using -D (SOCKS)**

Unlike `-L`, **no destination is fixed up front**. You only set the listener; **the caller names a
destination per connection**. Pick **-D** on the left of the row and enter `127.0.0.1` : `1080` as
the listener — that is all (the `→` row disappears, because having no destination is what `-D` is).

Then point anything that speaks SOCKS at `127.0.0.1:1080`:

```sh
curl --socks5-hostname 127.0.0.1:1080 https://example.com
```

- **Names are resolved on the far side** too (that is what the `hostname` in `--socks5-hostname`
  asks for), so names that only exist over there just work.
- Browsers, `git` — anything that takes a SOCKS proxy works the same way.
- ⚠ Listening on `0.0.0.0` makes it usable **from every machine on the same Wi-Fi**. That is an
  open door for anyone, so turn it on only while you need it.

**What to type (making your home PC able to reach the phone)**

1. First **add your PC as a connection** (host = the PC's IP, port = 22, user = your login on the PC).
   ⚠ These are **not** the phone's details: this feature has **the phone dial out to the PC**.
2. Connect once normally and accept the host key (a resident tunnel cannot show that prompt).
3. Edit that connection → **"+ Add"** under port forwarding → pick **-R** on the left and fill in:

   | Field | Value | What it means |
   |---|---|---|
   | on that PC | `127.0.0.1` : `65152` | the entrance appears on the PC |
   | to here | `127.0.0.1` : `65152` | whatever arrives there goes to this device's `sshd` |

   `65152` is **this device's `sshd` port** (whatever you passed to `sshd -p`). Both sides read
   `127.0.0.1` because it means "from the PC itself" and "into the phone itself" —
   ⚠ **neither is the other machine's IP**.
4. Turn the toggle below on and save.

From the PC you then go in via **the PC's own `127.0.0.1`** (no need to find the phone's IP):

```sh
ssh -p 65152 root@127.0.0.1
```

⚠ If you used to connect to `192.168.x.x`, the PC's `known_hosts` treats this as **a different
host**, so it asks once.

Once at least one forward exists, a **"Keep this tunnel running"** toggle appears. With it on, the
**forwards survive closing the SSH tab** (they are treated like resident servers and come back after a reboot).

- **`-R` only makes sense together with residency** — if you need a tab open on the phone to get in,
  you did not need remote access in the first place.
- **Connect once from the SSH tab first so the host key is trusted.** A resident tunnel cannot show a
  confirmation dialog, so it **refuses to connect** to an unknown host rather than trusting it silently.
- If the link drops it reconnects on its own after 5s, 10s, … up to 5 minutes.
- ⚠ `-R` makes this device reachable from the other end. Turn it on only when you need it.

**⭐ A side effect worth having on its own: one resident tunnel stops the phone from
"disappearing" off your Wi-Fi (0.8.367).**

A phone that **sends nothing for a while lets its radio drop into power save, and other machines
stop seeing it**. Even with `sshd` resident, `ssh` or `git push` from your PC fails with "no route
to host" and then fixes itself a few minutes later — that is this. **It is not an app bug but the
Wi-Fi chip's power saving**; the CPU is awake the whole time, even with the screen off.

A resident tunnel **sends a small greeting (a keepalive) every 10 seconds**, so the phone never goes
quiet. Measured: the share of time it was unreachable went from **37% to 1%**. It does not matter
where the tunnel points (whatever host you already use is fine).

- ⚠ With low-power mode on (⚙ Settings › Battery and network) the greeting stretches to
  **60 seconds**. That setting asks for battery over reachability, so expect the effect to fade.
- ⚠ If a `-R` forward is refused because the port is still in use, the forward is shown with a `✗`.
  **This is common right after a reconnect** — the other end has not released the old port yet. It
  is retried **every 30 seconds**, so the `✗` clears itself if you wait.

## 7.5. Using `adb` without a PC (`z2adb`)

You can run `adb` against this phone itself — no PC, no USB. `z2adb` helps with this.

1. **Enable Wireless debugging**: Settings → Developer options → turn on "Wireless debugging" (Android 11+).
   - If Developer options is hidden, tap "Settings → About phone → Build number" 7 times to reveal it.
2. In the terminal run **`z2adb setup`** to install `adb` (auto-detected for your distro).
3. Open **"Pair device with pairing code"** under Wireless debugging, and use the shown
   **port** and **6-digit code**:
   ```
   z2adb pair <port> <code>
   ```
4. Use the **connect port** shown directly under the "Wireless debugging" screen:
   ```
   z2adb connect <port>
   ```
   The first time, an "Allow this device?" prompt appears on screen — **allow** it.
5. Once connected, it's just regular `adb`:
   ```
   z2adb shell        # shell into your own phone
   z2adb logcat       # view logs
   z2adb status       # list connected devices (adb devices -l)
   ```

> Tip: the ports change every time. If you type `z2adb pair` / `z2adb connect` with **just a number**,
> you'll be asked for the port on the spot. Anything you'd write as `adb …` works as `z2adb …` too —
> `z2adb` passes it straight through to `adb` (`z2adb shell` ≈ `adb shell`).

### Switching debugging on / off from a command (1.2.47)

```
z2adb wifi on      # Wireless debugging on (off turns it off)
z2adb usb on       # USB debugging on (off turns it off)
```

This needs a permission that the Android settings cannot give, so give it **once** through adb, from a PC or with `z2adb connect` above:

```
adb shell pm grant com.zerotoship.z2term android.permission.WRITE_SECURE_SETTINGS
```

It survives updates and is lost when the app is reinstalled. To take it back, run the same command with `revoke` instead of `grant`. It is a strong permission that could change other important settings too; z2term uses it only for these two switches and the four in `z2-dev` below.

- Wireless debugging can be turned on only while connected to Wi-Fi. On a new network Android asks for confirmation. The port changes every time it is turned on.
- `z2adb wifi off` cuts any adb connected wirelessly at once.
- Neither can be turned on while Developer options themselves are off.

The same permission also covers these four developer options:

```
z2-dev awake on        # keep the screen on while charging (off puts it back)
z2-dev anim 0.5        # animation speed (0 = none, 1 = normal)
z2-dev childlimit off  # lift Android's child process limit (Android 12+, restart the phone)
z2-dev freeform on     # allow freeform windows (restart the phone)
z2-dev status          # current state as JSON
```

---

## 8. Exchanging files

### Viewing inside Z2Term from another app (file manager)
- The same place as the terminal's `~` (home) is visible from the phone's "Files" app as the **Z2Term home**.
- Files you create in the terminal are visible from the file manager, and vice versa.

### From the terminal to the phone's shared storage
- In the terminal, **`cd /sdcard`** moves you to the phone's shared storage (photos, downloads, etc.).
- The first time needs permission: **⚙ Settings → "Allow all storage"** button → turn it ON on the permission screen.
- A dedicated folder usable without permission is **`/storage/app`**.

---

## 9. What you can do in Settings (⚙)

Pressing ⚙ opens the **settings page (full screen)**. Go back with the **←** at the top-left or your phone's back button.

<img src="../images/shot-settings.png" width="280" alt="The settings page, with groups such as Display, Keyboard and input, and Linux environment">

Settings are split into **11 groups** ("Display / Language" / Keyboard, input / Battery and network / Linux environment / GUI / Permissions, lock and notifications / Edge panels and QR / Maintenance / Developer / How to use (Tips) / About this app), and **tapping a heading opens or closes it**. The open/closed state is **remembered even after you close the app**, so you can keep the groups you use often expanded.

> **How to use (Tips)** (0.8.399): double taps, long presses, flicks — the gestures that **show nothing on screen** are collected here, in six groups by place (1.2.144). What a double tap does on the toolbar buttons, how to close and reorder tabs, that long-pressing the tab **+** opens one tab in another OS (0.9.29), the ESC and ⌫ flicks, long-pressing the action macro bar (1.2.143), that `z2gui clean` reinstalls the GUI when the desktop stops coming up (0.8.519), that typing `z2term` lists the built-in commands, and that an AI can write your macros. These are things you would never run into by accident, so open it once.

**Screen actions look (0.8.603)**: Command list → Automation → Screen actions now looks like the Automation rules tab: monospace headings and text, bordered rows, bordered buttons and hint boxes. Each row ends with ▶ to run, Duplicate, ✎ to edit and ✕ to delete. Confirmation, step editing and picker dialogs use the app's colours. The floating bar shown while picking coordinates is unchanged. The Screen actions / Automation rules subtab labels are monospace too.

**Notes and action macros (0.8.586)**: Double-tap an edge-panel note to begin editing; a single tap leaves the keyboard closed. Command list → Automation → Screen actions directly contains the macro list, creation, editing, duplication, running, stopping and history. Switching tabs, closing or going back confirms unsaved changes. Coordinate picking returns to the editor inside the original tab. Build and device behavior not yet verified.

**Command list tabs (0.8.583, 0.8.584)**: Top tabs return to equal-width rounded buttons, with a green border and tinted background when selected and 12sp monospace labels on one line. The Screen actions / Automation rules subtabs retain the newer underline design. The fixed top position and restored tab selection remain available.

**Management consolidation (0.8.581)**: Manage resident servers and automation in the Command list tool. Servers contains definitions, start/stop, startup on boot, low-power mode and the data limit. Automation switches between Screen actions and Automation rules. From 0.8.586, screen actions also handles creation, editing, execution, stopping and history directly inside its tab, alongside inline rule editing.

The former settings group is now Permissions and notifications, with Permissions and Notifications and logs tabs. Permissions includes notification posting and reading, Accessibility, overlays, shared storage, SMS, battery exemption, system settings, usage access, APK installation, device administration, IME and attached USB devices. Root rechecking is available after unlocking the developer engine controls. Folder-specific grants remain with the feature that selects the folder.

Notification, SMS, event and unlock-failure detection and log formats remain in Notifications and logs. Enabled detection with a missing permission links to Permissions. State refreshes after returning from Android settings or a permission result; USB refreshes only while visible. Each button requests its own permission.

| Setting | Description |
|---|---|
| Theme | Color scheme (9 options) |
| Font | Display typeface (the 5 bundled fonts plus any you import, with preview). "Import a font file" adds your own .ttf / .otf / .ttc (1.0.143; pick a monospaced one; included in backups from 1.0.144) |
| Font size | 4–32 (also changeable by pinching) |
| Scrollback lines | How many lines you can scroll back through |
| Toolbar | **Choose which buttons appear above the terminal.** The real buttons are laid out; tap to remove or bring one back. A removed button's position is remembered. ⚙ is always rightmost and cannot be removed. The 🔅 screen-on lock and 🔒 keep-alive switches are in "Battery and network" even after you remove the buttons (1.2.64) |
| Toolbar position (landscape) | **Left / Right** — which edge the vertical toolbar column stands on in landscape (0.8.433; left by default; since 1.0.81 the tabs run along the top) |
| Distro | Alpine / Ubuntu / Arch / Kali |
| Execution engine | **z2k** (default, 1.2.0) / **z2root** (the earlier engine). z2k handles system calls inside the process, so file operations and starting programs are faster, and Podman / Docker run. If something does not work, pick z2root. Up to 1.1.134 z2root was the default; if you had picked z2root yourself, it stays on z2root after 1.2.0. The choice applies **to tabs opened afterwards**. "This tab's engine" below shows what the current tab really runs (on a device where z2k cannot start, it falls back to z2root automatically) If an Electron app exits before opening a window, retry from a new z2k tab after updating. |
| Keyboard style | Simple / 4-direction flick |
| Keyboard faces | Built-in **Japanese (flick and romaji), letters and numbers**, plus every saved custom layout, each have their own ON/OFF switch (0.8.413). Move any face up or down to freely choose the order used by the next-face key. At least one face always remains enabled. |
| Key layout (your own) | Edit in the face list changes the name and keys of the built-in **letter, Japanese and number faces** as well as your own faces, in place (built-in faces from 1.2.62; the list marks them "(edited)", and "Restore the built-in default" in the editor brings back the layout that comes with the app). To keep the same face twice, use Duplicate to make a face of your own (its default is the state when duplicated). The editor is a dedicated Settings page. The heading and settings scroll; the keyboard preview, Multiple selection, Cancel and Save stay at the bottom (0.8.634). Select keys below while editing their settings above. A tap selects one key; turn on Multiple selection only when applying width, appearance or gestures to several keys. ↶ (Undo) and ↷ (Redo) next to Multiple selection step back and forward through your edits, one action at a time (a reset can be undone too; a burst of typing or one slider drag counts as one step; 1.0.141). Width accepts intermediate decimals such as `1.` and uses the same ticked 0.1-step slider as Settings. "Row side margins" leaves space at the left and right ends of the selected key's row (0–3, where one even frame is 1; 0 = full width), for offsetting rows like a real keyboard (1.0.27). "Label size" under "Appearance and feel" sets the label of the selected keys alone to 50–200% (1.2.52; it also applies to the uppercase look while ⇧ is on. For every key, use "Key label size" under ⚙ Settings › Keyboard). Besides tap and the four flicks, a key can also have diagonal flicks (↖ ↗ ↙ ↘), a long press (`long`) and a flick held in place (`↑ long` and so on) (1.2.222). For a hold, lift your finger after the character shown changes. The change takes 0.4 seconds at first; adjust it per key with "Hold / repeat delay" under "Appearance and feel" (use Multiple selection to change several at once; 1.2.225). A key with a long press does not repeat while held. While a hold is active that key shows its long-press characters (1.2.223). Turn on "Show long-press characters on all keys while holding" to change every key in the layout (1.2.225; shown for layouts with a long press). It stays a long press until you lift your finger, so you can move to another direction to choose (1.2.224). Assign the app action `hold_labels` to a key to switch the usual display between normal and long-press characters (display only, typing works the same; the choice is remembered). The special key bar does not support diagonal flicks or held flicks. Each custom layout is an independent face whose use and next-face position are set above. A duplicated face can also be removed with Delete in that list (after a confirmation; built-in faces have no Delete; 1.0.142). Invalid structures cannot be saved, a missing escape action is warned, and layouts **travel with settings export/import**. |
| User dictionary | **Add your own words from a file** (0.8.280). "Choose a dictionary file" picks a text file on the phone and its words start appearing in conversion straight away. One word per line, in **either of two layouts** (0.8.282): `reading /candidate1/candidate2/` (the SKK dictionary format, e.g. `ずぃーとぅーたーむ /Z2Term/z2term/`) or `reading<TAB>word<TAB>part-of-speech` (what dictionary tools export, e.g. `あいぎょう→愛楽→名詞`; a fourth note column is fine). Lines starting with `;` or `#` are treated as notes and skipped. ⚠ **Write readings in hiragana.** UTF-8 and EUC-JP files are both read. Imported files are listed so you can remove one when you no longer want it. "Words" on a dictionary lists its words (1.2.63); tap one to change its reading or spelling, or to delete just that word. Other words and other dictionaries stay as they are. ⚠ Up to 8MB per file. If no words could be read you are told immediately, so a format mistake is not silent |
| Special key bar (with the OS keyboard) | Use the toggle in **Key layout (your own)** and **Edit** below it to change positions, widths, splits and gesture bindings. The same layout is used on terminal and GUI tabs, independently of the regular face cycle. Existing on/off preferences are retained; Restore default returns to the original keys |
| Japanese input (group) | Groups Improve Japanese conversion, Learning history and User dictionary below (1.0.117). Tap the heading to open or fold it. When Japanese input is not available (the app language is not Japanese and the Japanese faces, kana and romaji, are off), it starts folded. It is never hidden, so you can still review and delete registered dictionaries and learned words with those faces off. |
| Improve Japanese conversion | **Switches conversion to a larger dictionary of about 1.28 million words (the Mozc dictionary)** (1.2.13). It is not part of the app; only people who tap “Download and install” fetch it (about 20 MB, about 57 MB on the phone). Conversion uses it as soon as it is installed. The download carries on if you close Settings, and “Cancel” stops it. Learned conversions and user dictionaries keep working. “Delete and return to the built-in dictionary” removes it and goes back to the dictionary inside the app |
| Learning history | The phrases the converter has learned. Search and delete them one by one, or clear them all |
| Built-in keyboard elsewhere | Settings → Permissions and notifications → Permissions → Enable the keyboard opens Android input-method settings. Use Switch keyboard to select it. Layouts, size and dictionaries remain under Keyboard settings. |
| Overlap with the 3-button bar | When used as an OS input method, the bottom row of the keyboard **overlapped the 3-button navigation bar (back / home / recents) and could not be pressed**; fixed in 0.8.279. The keyboard is now lifted by the height of the bar. Devices on gesture navigation get no extra gap. Since 0.9.11 the keyboard is lifted only by the height that actually overlaps the bar, so devices whose keyboard already sits above the bar no longer show a gap |
| Which face it opens on (ASCII / Japanese) | **Only when used as an OS input method does it reopen on the face you last used** (0.8.295). Switch to the Japanese flick face with 「あ」 and close it, and the next time it opens in another app it is still on the Japanese face (press ABC and the next one is ASCII again). ⚠ **The built-in keyboard on the terminal screen always starts on ASCII, as before** — people start typing ASCII in a terminal and Japanese in other apps, so only the other-apps side remembers. There is no setting to turn this on (each switch is remembered automatically) |
| Keyboard position (landscape) | Left / bottom / right — effective only in landscape |
| Side keyboard width (landscape) | Slider 280–700 dp |
| Keyboard width (bottom) | Slider 40–100% of the screen width (100% fills it, less centres the keyboard; portrait and landscape are remembered separately, 0.8.431) |
| Key label size | Slider 50–150% (default 100%, 1.2.52). Makes the labels of every key larger or smaller, on all faces of the in-app keyboard and the system keyboard. Shrink it when labels wrap and get cut off on a phone with a large display size. To change a single key, use "Label size" in the key layout editor |
| Keyboard font | Chooses the font of the key labels, separately from the terminal font (1.2.174). Besides the bundled fonts, "Import a font file" lets you use a font saved on your phone (.ttf / .otf / .ttc). Applies to every face of the in-app keyboard and the system keyboard, and to the special key bar. The default is "System Monospace" (the phone's own font); on some phones, changing the system font also changes the key labels. Characters the font does not have are drawn with the system font. Remove imported fonts under "Font family" |
| Keyboard height (landscape / portrait) | Slider 200–500 dp (remembered separately per orientation) |
| GUI audio | Play sound (video, etc.) in the GUI (desktop) — only when ON |
| GUI | Configure the screen size (wide, custom or fit to phone), audio and display magnification. No terminal is installed or launched automatically; open installed GUI applications from ☰ |
| Language | **It is at the top of the "Display / Language" group (from 1.2.64; before that at the end of "Keyboard, input / Language"). This label stays in English in every locale. The collapsed group heading also includes "Language", so the setting remains recognizable after changing languages.** **System** (default) / Japanese / English / Simplified Chinese / Traditional Chinese / Spanish / Korean / Brazilian Portuguese / German / French / Indonesian / Italian / Russian / Turkish / Vietnamese (switches instantly; Simplified since 0.8.424, Traditional since 0.8.426, Spanish since 0.8.517, Korean since 0.8.520, Brazilian Portuguese since 1.0.86 — a phone set to Portuguese from Portugal gets it too). ⚠ The default follows **the phone's own language setting** (0.8.363 — before that the app started in Japanese whatever the phone was set to). Picking one pins that language regardless of the phone. **The terminal follows too** — the help and messages of the `z2-*` commands use the same setting. ⚠ **Anything not translated yet appears in English** (0.8.422; before that it stayed in Japanese). The Japanese flick keyboard is offered only in Japanese (other languages get the ASCII and numeric faces). ⚠ **No Chinese/Japanese conversion engine and no Hangul composer are bundled for other languages** — switch to your OS input method for that |
| Display size | Right under Language (1.2.135). Pick **Small / Medium (default) / Large** to make the app screens' text, buttons and spacing smaller or larger together (it switches at once). Medium is the size used so far. Use it when buttons feel cramped on a small phone or spread out on a large one. The edge panel settings change too (1.2.136). ⚠ **The terminal text and the keyboard do not change** — set the terminal text by pinching and the keyboard with its height setting. The edge panel itself (sized in its own settings), tab pop-ups and home-screen widgets do not change either |
| Confirm before downloading | Show a confirmation dialog before fetching a distro / GUI |
| SSH access from a PC | Steps for connecting from a PC, with the IP shown |
| Shared storage access | Configure it under Permissions and notifications → Permissions → Shared storage. Android 11+ checks all-files access; Android 10 checks the runtime storage permissions. |
| External storage (SD card) | When on, an inserted SD card is made visible from inside the OS (`/sdcard_ext`) |
| Battery and network (1.2.64) | Battery and network settings that apply to the whole app. **View usage history** at the top (1.2.200) shows the battery drain and z2term's CPU time by hour or by day; tap a row to see what used the CPU, most first, with percentages and bars (the same record as `z2-usage`; easier to read since 1.2.211). The settings are **low-power mode**, **background keep-alive 🔒**, **screen-on lock 🔅**, **data limit** and **background process protection** (phantom-process guidance with a command to copy). Low-power mode and the data limit moved here from Command list → Servers, process protection from "Permissions, lock and notifications" (values are kept). Battery-optimization exemption stays in "Permissions, lock and notifications → Permissions". |
| Reset terminal | Returns the app to **the state it had when first opened**. Only one terminal tab is left (other terminal tabs and GUI tabs are closed), and that terminal goes back to its initial state: running programs are terminated, screen and scrollback cleared. Tapping it opens a confirmation. **Saved servers, settings, snippets and the OS itself (installed packages and files you made) are not removed** |
| Clear cache | Sweeps the package/build caches that pile up inside the OS (pacman, apt, apk, `~/.cache`, …) plus the app's temp files. Tapping it opens a confirmation that **itemizes what and how much** will be deleted. Installed packages, settings and files you made are not removed |
| Delete OS data | The selected OS can also be deleted after confirmation in Delete OS data. Its terminal, GUI and background processes stop before removing its rootfs, OS-specific home directories and downloaded images. Shared home and other OS data are kept. Affected tabs move to a remaining OS, or to the Android shell after the last OS is removed. Deletion is refused while startup or installation is in progress; active root chroot processes or mounts must be stopped and unmounted first. Failures appear in Settings and the diagnostic log. |
| Notification detection | Grant the OS "notification access" and turn it on, and incoming notifications are appended to `~/.z2term/notifications.jsonl` (a generic hook). **The output format is fully customizable** (a template of `{time}` `{app}` `{title}` `{text}` … ; presets: readable / one-line / TSV / JSONL). Turn on **"Newest at the top"** to prepend new entries to the head of the file instead of appending at the end. That mode reads and rewrites the whole file per entry, so **once the log passes 10MB the settings screen shows a warning** (turn it off before it gets slow, or trim the file from the terminal). What you record / filter / serve is **up to you on the terminal side** (e.g. `tail -f`, or serve it with a resident server). Since the side new entries arrive on changes with the append direction, **the "command to read it" shown in settings follows that setting** (`tail -f` when newest is at the bottom, `watch -n 1 head -n 20 …` when newest is at the top). Turn **"Save notification log"** off to keep detecting without writing anything to the file (detection only). **You can choose how many days to keep** (1.0.50, unlimited by default). Older entries are cut from the same file the next time an entry is written (it stays one file). Entries from before this version, or after you edit the file by hand, are counted from that day. **0.8.585**: Read delivered conversation/history Bundles directly, avoiding the platform decoder's 1,024-unit truncation. Notification-level timestamp changes do not identify new messages. Copies across plain, conversation and inbox payloads deduplicate within 10 seconds, while actual message times, senders and extra occurrences preserve identical new messages. A later full body is appended once as a correction. Generic new-message notices are saved when that is the only supplied content. Unpublished text, sender/OS truncation and redaction cannot be recovered. Deduplication uses bounded process-local caches; without identities, identical new text and reposts cannot always be distinguished. Default off, fully local. Release build and lint pass; all 28 notification unit tests pass. The APK for two device tests compiles but has not run. The user confirmed improved deduplication on 2026-09-12; truncated bodies and generic notices during bursts remain unresolved |
| SMS detection | Turn it on and **grant the SMS permission**, and incoming SMS are appended to `~/.z2term/sms.jsonl` (fields: `time` `from` `body`; format customizable). **Vs. notification detection**: Android 15+ **redacts OTP-bearing notifications** before handing them to ordinary apps, so SMS OTPs may not be readable via notifications (same for MacroDroid etc.). SMS detection reads the **SMS body directly**, bypassing the redaction, and works **even while locked**. For auto-copy, register `z2-macro install otp-sms.sh` as a resident server. Non-SMS OTPs (e.g. authenticator-app notifications) are out of scope. **You can choose how many days to keep** (1.0.50, unlimited by default). Older entries are cut from the same file the next time an entry is written (it stays one file). Entries from before this version, or after you edit the file by hand, are counted from that day. Default off, fully local |
| System event detection | Turn it on and screen on/off, unlock, charge start/stop, battery low/okay, Wi-Fi connect/disconnect and **Bluetooth earbuds connect/disconnect** are appended to `~/.z2term/events.jsonl` (a generic automation trigger; sibling of notification detection). **The output format is customizable** (`{time}` `{event}` `{level}` `{ssid}`; presets: one-line / TSV / JSONL). Turn on **"Newest at the top"** to prepend new entries to the head of the file (in that mode, **once the log passes 10MB the settings screen shows a warning**). Build automations like "when battery drops below 20%…" or "when charging starts…" **terminal-side** (e.g. a script reading `tail -f ~/.z2term/events.jsonl`; **the "command to read it" shown in settings follows the append direction**). Default off, fully local, shows an ongoing notification while active (Wi-Fi SSID is blank without location permission). **The log has no size cap** (it keeps appending into one file; clean it up from the terminal, e.g. `: > ~/.z2term/events.jsonl`) |
| Unlock-failure detection | With this on **plus device admin activated**, lock-screen unlock **failures/successes** are recorded to `~/.z2term/events.jsonl` as `unlock_failed` (`level` = consecutive failure count) / `unlock_succeeded`. It's the **detection hook for anti-theft macros** like "after N wrong passwords, notify / record location / sound an alarm". No photo or upload is built in — you build the reaction as a macro. Device admin is used only to watch failure counts (`watch-login`); it **does not lock or wipe** your device remotely. Default off, fully local |
| App lock | **Asks who you are before the screen appears** (0.8.421). Fingerprint or face, and **your screen lock (PIN/pattern) works too** — so a wet finger or no enrolled biometrics never locks you out. ⚠ **It cannot be turned on if the phone has no screen lock set** (there would be nothing to check against, and the app could never be opened again). Choose when it locks: **at once / after 30s / after 1 min / after 5 min / on launch only** (default: after 30s, so short round trips like copying from another app don't ask). **Starting the app always locks, whatever you choose here.** While you are away it also hides the **thumbnail in the recent-apps switcher**. ⛔ **It hides the screen, nothing more** — sessions, resident servers and `z2-session attach` keep running while locked (stopping them would break anything left working overnight). It is for handing the phone to someone without them seeing the screen, not for keeping intruders out |
| Reset settings | Returns **every setting to its defaults** — theme, font, keyboard, execution engine (back to the default **z2k**; **z2root** up to 1.1.134), saved servers, unlocked hidden features and so on. Tapping it opens a confirmation (cannot be undone). **The OS itself (installed packages and files you made) is not removed** |

### Resident servers (run without opening the app)

Open Command list → Servers to register, edit, start and stop resident servers.

1. Tap "**+ New**". Picking a preset (SSH / HTTP / SMB / FTP / VNC) fills in a start command (edit it freely). The HTTP preset listens **on the phone only** and serves just `~/public` (1.0.49). To reach it from other devices on the Wi-Fi, change `--bind 127.0.0.1` to `--bind 0.0.0.0` (there is no password, so keep only what you are happy to show in `~/public`).
2. Install the server itself (`sshd` / `smbd`, …) into that OS beforehand from the terminal — the app does not bundle them.
3. Tap "**Start**" to launch all servers now. Each row shows its state (`running`, …) and is **auto-restarted** if it exits. If it keeps failing to start, the wait doubles from 3 seconds up to 5 minutes; after an hour without ever lasting a minute, z2term stops it and notifies you (the row shows a red `[failed]`; 1.2.116). Resume from the notification, or switch its toggle off and on. Stopping a server also stops the other programs its command started (the parts of `cd dir && command` or `a & b`; 1.2.7).
   - **You can add, edit and delete servers while they stay resident** (applied within a few seconds). Previously, running something you had just added meant restarting everything — taking the other servers down with it. ⚠ **Deleting with ✕ asks for confirmation** (0.8.452).
   - The **▤ button** on a row shows what that server printed (its log). When something won't work, the reason is usually there. "Clear log" empties it at any time.
   - If a server keeps dying and restarting, the row shows "**restarted N× / last exit code**". A number that keeps climbing means it fails to start every time — open ▤ and read the log.
   - Press **Edit** in the header, **drag a row by the ≡ just left of its ✕ up or down to reorder**, then press **Done** (the same as snippets, automation and connections; 1.0.29). The order is remembered, and running servers keep running while you rearrange them.
   - To delete, use **✕** inside **Edit** too (1.1.118). It takes the server off the list without asking, Undo brings it back, and **Done** deletes it.
4. Turn on "**Auto-start on boot**" and the servers **come up automatically after the device boots, without opening the app**.
5. To stop, use the "**Stop servers**" notification action or "**Stop**" on this screen (stops them all at once).

Note: ports below 1024 (e.g. 80) cannot be opened without root — use a high port (e.g. 8080).
Note: excluding the app from battery optimization makes it less likely to be killed in the background (link inside ⚙ Settings).
Low-power mode is in ⚙ Settings › Battery and network (from 1.2.64; Command list → Servers in 0.8.581–1.2.63). It affects resident servers and terminal keep-alive; reaction and reachability while the screen is off may be slower.

Note: **0.8.268 fixes battery drain caused by residency alone.** Until then the servers were checked once a second, and each check spawned several small processes inside the device — including for servers that were not even running. That added up and kept the phone permanently warm, so the **check interval is now 5 seconds** and the residency notification is only rewritten **when the running count changes**. In exchange, turning a server on/off — and adding, editing or deleting one — takes up to **5 seconds** to apply.

#### Ending the terminal while resident servers are running

While resident servers run, the app stays in the background, so **swiping it away from recents will not close the terminal**. During this time the toolbar's **🔒 is dimmed and can't be toggled** (turning it OFF would do nothing).

**Tap the dimmed 🔒** to choose one of two things:

- **End session only**: returns the terminal to a **freshly opened state** (running programs end; screen and history are cleared). **Resident servers keep running.**
- **Stop everything and quit**: **stops the resident servers, system event capture and the terminal, then closes the app** (a reliable way to quit, since swiping won't). Your settings are unchanged, so capture resumes the next time you open the app.

Pick "End session only" for a clean slate, or "Stop everything and quit" to stop it all.

---

**Startup race fix (0.8.596)**: A theme initialization crash found after the device update is addressed by constructing the shared palette during Application startup and applying the asynchronously loaded theme on the main thread. This prevents composition from racing with the first creation of palette state.

**QR tools (0.8.597)**: The QR button at the top-left of the command sheet reads camera frames or images and lets you review a URL, save an SSH endpoint or import a short command. Share images or decoded text from another app to “z2term — QR” to open the same review screen. Automation places Rules on the left and Screen actions on the right; Rules remains selected by default.

**0.8.600-alpha (versionCode 608)**: QR tools remain available. File sharing now requires a self-hosted relay, with a small “Share files through a relay” entry at the bottom of the Servers tab. Choose a saved SSH profile and configure your own public HTTPS origin and server-side loopback port. Automatic third-party relays and direct device-address sharing have been removed. The QR appears after the public URL passes a health check. Stop, expiry or network change closes the share connections and removes the sending copy. See [usage and server setup](QR-TOOLS.md).

**QR entry and sharing screens (0.8.601)**: Open QR from the Snippets or Connections tab header, next to “+ New”. The top of the command sheet is only the drag handle, which closes it when tapped. QR tools and Share files through a relay now match the command sheet, and the relay entry at the bottom of the Servers tab is a row with a chevron. See 9.6 for the first edge panel and its guide.

**Open what you scan (0.8.602)**: After a scan, one Open button matches the content. A URL that an installed app accepts opens in that app. Phone numbers open the dialer, mail and SMS open a compose screen, Wi-Fi opens the connection screen, and contacts and events open an add screen. Nothing opens by itself. To open a `word:value` form without `//`, or pass a link to your own command, register its scheme under Link handling in QR tools (1.2.152, [QR-TOOLS.md](QR-TOOLS.md)). Open QR tools from Settings › Edge panels and QR (a separate "QR tools" heading until 1.1.118). `z2-qr` in the terminal opens them with the camera scanning, so you can put it on a quick-settings tile (`z2-tile set 1 z2-qr`) or an edge panel.

**QR history (0.8.603)**: Scanned content stays in a history below QR tools. Tap an entry to show it in the content field again; long-press to pin or delete it. Clear all keeps pinned entries. Up to 50 unpinned entries are kept, newest first. Content made with Show QR is not added. History stays on this device only and includes content such as Wi-Fi passwords.

---

## 9.5. Home screen widget (use it without opening the app)

Puts Z2Term's **current state** on your home screen and runs **your favourite macros with a single tap**.
The app does not open — you stay on the home screen while the macro runs in the background.

There are two macro widgets (1.0.55). The status at the top and what a tap does are the same in both.

| Widget | How macros are laid out | Use it when |
|---|---|---|
| **Z2Term status + macros (grid)** | Up to 4, in a 2×2 grid of tiles | You want a few big, easy targets |
| **Z2Term status + macros (list)** | Up to 30, one per row, scrolling inside the widget | You want more than four |

The "Z2Term status" widget of 1.0.54 and earlier becomes the grid one. Widgets already on your home screen stay where they are.

**Adding it**

1. Long-press an empty spot on the home screen → "Widgets"
2. Pick **Z2Term status + macros (grid)** or **(list)** and drop it on the home screen
3. The settings screen opens right away — **tick the macros you want and press Save** (up to 4 for the grid, up to 30 for the list; they appear in the order you tick them)

If you have no macros yet, run `z2-macro install all` in the terminal first
(everything under `~/.z2term/macros/` becomes selectable). Your own `.sh` files
dropped into that folder show up the same way.

The widget's colours follow **the device's light / dark setting** (on Android 12 and later it uses the device colour scheme made from your wallpaper; 1.0.56).

**What it shows**

| Where | What |
|---|---|
| Second line | `ssh -p 2222 root@192.168.x.x` — the command to get into this device from a PC. **Coloured means `sshd` is running** (grey = just the address) |
| Third line | `servers 1/3`, `rules 2/5`, `battery 87%` (see the table below) |
| Corner buttons | **Settings** — pick which macros to show / **⟳** — refresh right now |
| Tiles / rows | The macros you picked. A tap runs one in the background. Each shows the name, a description (the comment at the top of the script) and its state |
| Bottom line | The macro that **finished** last today and when, plus when the widget was last refreshed |

**Macro states**

| Shown | Meaning |
|---|---|
| `not run today` | It has not run today |
| `running` + elapsed time (the tile gets a coloured fill) | It is running now. **Tap it again to stop it** |
| `07:10–07:12 done` | It finished normally today (start and end time) |
| `06:30 failed (1)` (the tile turns red) | It ended today with a non-zero exit code, shown in brackets |
| `09:00–09:01 stopped` | You stopped it from the widget, or it did not get to the end (the app was closed, for example) |

**Up to 1.0.54 a failed macro still got a `✓`.** The widget now goes by the exit code the script returns.
The reason it failed is in `~/.z2term/widget/run.log`.

**What the numbers at the top mean**

`1/3` reads "**how many are live now / how many are registered**". The three numbers count
**three different things**:

| Shown | Counts | Where you add them |
|---|---|---|
| `servers 1/3` | Resident servers | Command list › Servers |
| `rules 2/5` | Automation rules | `z2-when` in the terminal (files in `~/.z2term/when/`) |
| The tiles / rows below | Macros | `z2-macro` in the terminal (files in `~/.z2term/macros/`) |

So **`rules` has nothing to do with the number of macros below it**. Adding four macros does
not change `rules`, and `servers 0/3` means "three are registered, none are running right now" —
which is what you see when the resident servers have not been started.

**When it looks like it started and stopped straight away**

The macro may simply have **finished instantly** (one that only does an `echo`, for example).
If `running` is gone and it says `done`, it was not stopped — it **completed normally**.
The bottom line also shows the macro and when it finished. A macro that keeps running stays `running` with its time counting up.

**Stopping a macro**

**Tap a running tile or row again to stop it** (the coloured fill marks it as running). That makes it possible to
stop long-running macros — the ones that keep watching for events — straight from the home screen.
Note that **quitting the app also ends any macro started from the widget** (it then shows `stopped`).

**Tips**

- The macro list in the config screen, and each tile / row, show **a description under the macro name**, read from the
  comment at the top of the script. When writing your own `.sh`, put `# what this macro does` on the
  line after the shebang (`#!/bin/sh`) and it will show up here.
- Tap **⟳ to refresh right now**. Otherwise it updates every 30 minutes
  (Android does not allow anything shorter). It also redraws itself when resident servers
  start/stop, when you add, remove or toggle a `z2-when` rule, and when a macro finishes.
- Tap **the Z2Term title at the top left to open the app**.
- Macro output is kept in `~/.z2term/widget/run.log`. If something does not work,
  run `tail ~/.z2term/widget/run.log` in the terminal.
- To change which macros are shown, **tap the settings button on the widget** (long-pressing the
  widget to open its settings still works too).
- **Text size** is in the settings screen too. The status, names, descriptions and states all grow or shrink by the same step.
- **States and times clear when the date changes** (the next day it says `not run today` again). Only `HH:MM` is shown,
  so a result left over from yesterday would be unreadable.
  To clear them right now, use **settings → "Clear run history"**. Your macros are not touched.
- **To get more macros into that list**, put your own `.sh` in `~/.z2term/macros/` in the terminal,
  or run `z2-macro install all`, then reopen the settings screen.

### The other widget: live tail

Keeps the **end or the start of a file** on your home screen, so you can see what a macro wrote or
when a `z2-when` rule fired **without opening the app**.

1. Long-press an empty spot on the home screen → "Widgets"
2. Pick **Z2Term live tail** and place it
3. The config screen opens — choose **the file** and **which end of it**, then Save

- There are two ways to choose it:
  - **type the path** in the field at the top (e.g. `~/.z2term/events.jsonl`)
  - **tap through the folders** in the list below and tap the file you want
- **Pick the end (tail) or the start (head)** (0.8.240).
  - **end** — for a log that keeps growing, where new lines are added at the bottom. The newest lines are in view when it opens.
  - **start** — for a file already written, like a report or a config file where **what matters is at the top**.
  - The line under the text always says which one you are looking at: `tail` or `head`.
- **Scroll inside the widget to read further back** (1.0.55; up to 200 lines).
  Up to 1.0.54 it showed only what fitted the height and cut long lines at the edge. **Long lines now wrap**, so nothing is cut off.
- **Error lines change colour** (lines containing `error`, `failed`, `denied`, `Traceback` and the like).
  A word that merely contains one of these, as in `0 errors`, does not count.
- The usual ones are:
  - `.z2term/widget/run.log` — output of macros started from the widget
  - `.z2term/events.jsonl` — detected events (screen on/off, charging, Wi‑Fi …)
  - `.z2term/when/<id>.log` — what that automation rule ran
- **⟳** re-reads right now. Besides the 30-minute automatic refresh, it also redraws itself
  **whenever a macro or an automation rule finishes**.
- **The settings button** changes the file, which end, and the text size.
- Tap the text to open the app.
- It only ever reads **part of the end you chose** (16 KB), so it stays fast however large the file grows.

---

## 9.6. Floating edge panels

**They do not turn with the screen (1.0.81)**: when you turn the phone sideways, edge panels and their edge handles keep the same orientation, size and position they have in portrait, as if fixed to the phone itself. Next to the rest of a landscape screen they look turned by 90°, so hold the phone upright to use a panel. The edge handles stay flush against the same edge of the phone as in portrait; if the status or navigation bar is on that edge, a touch there may go to it instead.

**Opening from Settings (0.8.654)**: Settings › Edge panels › “Open edge panel settings” also opens the settings screen. It works while the panels are off: the edge bar stays hidden and they stay off after you close it. With no panel yet the edge-panel guide opens instead, and without the overlay permission its permission screen opens.

**Choosing whether a long press outside opens the settings (1.0.85)**: turn off Settings › Edge panels › “Long-press outside an open panel to open its settings” and a long press outside an open panel no longer opens its settings; it just closes the panel, like a tap (on by default). The settings still open from “Open edge panel settings” or from the panel’s ⚙ if it is shown. A long press on an empty spot inside the panel opens the settings regardless of this switch.

**Sample panel and guide (0.8.601, 0.8.603)**: Turning panels on does not create a panel. Settings › Maintenance › Show a guide › “edge-panel” lets you tap through the overlay permission, the accessibility service, creating the sample panel and turning the panel on. The sample is an app list opened from a bar on the right edge, listing the z2term, browser, camera, phone, messages and settings apps found on this device. Its guide card shows the exact `z2-edge panel` and `z2-edge set` line it sends. Swipe the bar inward to open it. Add apps with the panel's “+”. Scrolling by swiping the bar up and down requires the “z2term Android actions” accessibility service. With the panel open, long-press outside the menu to open settings. 0.8.601–0.8.602 created the sample automatically when panels were turned on with none defined.

**ON/OFF buttons (0.8.589)**: In the panel editor, edit an application, macro or run item and enable **Show ON/OFF**. ON uses a thicker coloured border and background; OFF uses a subtle border. No ON/OFF text or check marks are added to the menu, including icon-only layouts. The optional OFF command defaults to the same command. A state query should return `on/off`, `true/false` or `1/0`. Without a query, successful toggles are remembered; external changes and application exits are not detected. Failed or timed-out commands do not flip the state. State survives reopening and app restart, and command-definition changes invalidate it. Queries run on opening, after successful actions and at the configured refresh interval. Macros can also report state with `z2-edge state PANEL:ITEM on` / `off`.

**State synchronization and automatic OFF (0.8.591)**: Choose **State source** below Show ON/OFF. Automatic follows the actual state of directly assigned `z2-torch` and `z2-screen keepon DURATION` commands. Torch observations include changes made through Quick Settings and other applications. Screen keep-on follows expiration, cancellation and deadline changes, including when the panel was closed. API operations inside macros also record the last supported feature as their source. Select Flashlight or Prevent screen sleep explicitly to synchronize before the first run or when a macro controls several features. ON while running; OFF on exit clears the state on completion, failure, timeout or stop; tapping a running button stops it. For detached background work or custom work started elsewhere, configure a state query and refresh interval. An explicit state query takes priority. No state text or check marks are added to menus.

**Bar colour (0.8.587)**: Panel editor → **Appearance → Handle → Bar colour** offers Automatic, White and Black. Automatic samples the background just inward of the bar about once per second, choosing black over light backgrounds and white over dark backgrounds. A thin opposite-colour outline remains visible. This requires Android 11+ and z2term Android actions accessibility, enabled through Settings → Permissions and notifications. When sampling is unavailable the outline remains; fixed-colour bars do not request sampling. Images are never saved or sent. Sampling stops when the screen is off or locked or the handles are removed, and pauses while the panel is open or handles are suspended for action macros.

**Note colours (0.8.587)**: **Items → Edit note** provides Note background colour and Note text colour. Choose a swatch or enter #RRGGBB, then save to apply to both viewing and editing. Automatic clears the override. A custom background with automatic text chooses contrasting white or black. Ruled lines and the cursor follow the text colour. Changes use the existing Save, Cancel and unsaved-change confirmation, preserving the note text and undo/redo history. Build and device behavior not yet verified.

**Adding items and switching tabs (unreleased)**: “+” opens item editing with choices to add an app or a custom macro/command slot. Custom slots can select saved macros like tiles or accept commands directly. The icon field offers a preview list of bundled and saved z2-icon images. Add and settings controls remain 48dp tall and adapt to 24–32dp widths so both fit side by side in narrow panels. Swipe across a normal menu to switch tabs: left/right for vertical and grid layouts, up/down for horizontal layouts (left/up advances, right/down goes back). No initial tab tap is required; the first and last tabs do not wrap. The same swipe switches tabs when started over a text input (0.9.5). An unfocused field waits for a completed tap before editing, so a swipe does not open the keyboard. Tab-direction swipes take priority while editing too; long-press text selection, scrolling along the item layout, choice lists and sliders retain their behavior. Tap the bar to open its menu, then **long-press outside the menu** to open bar editing; Settings → Tips also describes this shortcut.

**AI app control (z2-ui, 1.0.30)**: an AI running in the terminal can read other apps' screens (`look`), tap (`tap`) and enter text (`type`) with the `z2-ui` command, even when those apps offer no API. **It is off by default**; turn on "Allow AI to control apps" in commands → automation → **AI** (the "z2term Android actions" accessibility service is also required). Each app can be set to Off / Read only / Ask each time / No approval; apps not in the list are Read only. Apps set to Ask each time request approval from a notification for every move, and "Allow for N min" approves them for N minutes (N is 1–60 on that screen). z2term, Android settings, installers and the notification shade are never available, whatever the permission. While the AI works, a notification offers **Pause**, **Send instruction** (the text you type reaches the AI) and **Stop**. From 1.0.102 a ‖ ■ bar also stays on top of the operated app, so you can stop it even when the notification is out of reach (turn it off in the AI screen; from 1.0.110 its ■ ends the current task without turning AI operation off; from 1.2.61 the AI calls `z2-ui done` when it has finished, which removes the bar and the notification at once and brings z2term back; from 1.2.70 the bar's second line shows what the AI is doing and a short line from it, and you answer the AI's multiple-choice questions and the confirmations before send, delete and the like with buttons under the bar (confirmations also still in the notification), and from 1.2.71 you fold the bar by tapping its text (what a question does while it is folded is set on the AI screen); from 1.2.69 the AI can run saved screen-action macros with `z2-ui run`, after a check of their content that asks you about irreversible or coordinate presses; from 1.2.65 the AI can hand over "tap this if it is shown" and "repeat until this appears" in one `seq`, and the phone reacts in about 0.1 s instead of waiting seconds for the AI to think), and pulling down the shade pauses too. Password fields are never read or typed into. Activity is logged to `~/.z2term/ui/log.jsonl` (typed text is not recorded). ⚠ This protects against an AI's mistakes; it does not stop an AI with a shell from taking another route such as `z2-action` (since 1.0.182 its conditions can also read screen elements and colours, likewise outside these permissions). If your AI lets you choose which commands it may run, allow only `z2-ui`. Since 1.0.31, for screens that expose no buttons (games and so on), `z2-ui shot` captures only the foreground app window, and `swipe` by coordinates, `scroll` on an element, `look --tree` with parent/child structure and `look --in N` for part of a screen are available too. Since 1.0.36, adding `--shot` to an operation returns the screen after it in the same call (captured once it stops moving), and every `z2-*` command hands requests over with less work (1–2 external commands on the terminal side instead of 8–10). Since 1.0.34, `z2-ui drag` moves through many points without lifting the finger and coordinate operations return without waiting (for timed puzzle games; set such games to No approval). Since 1.0.32 it also speaks MCP (a common protocol for connecting AIs and tools): register `ssh <phone> z2-ui mcp` as an MCP server in your PC's AI and it can use z2term's operations as tools directly. Per-app notes (`z2-ui note` / `notes`), saving a working sequence as a `z2-action` macro with `z2-ui mark` → `save`, and pressing notification buttons with `z2-ui noti list` / `press` are available too. Saved macros run from tiles and panels without the AI (ranges that include typing or scrolling cannot be saved). Commands and the JSON format: [AI app control](AI-BRIDGE.md); guidance for the AI itself: `z2-ui --help` (since 1.0.33 a detailed guide written for AIs; this section and the document above are for people).

**Stop button while running (1.0.95)**: a macro brings its target app forward, so z2term's own Stop is out of reach. There are four ways to stop it. (1) Turn on “Show a stop button over other apps” in Command list → Automation → Screen actions; while a macro runs, a bar with ‖ ■ and the progress (“pass 3/10 · step 2/5”) sits over the target app. Press ■ to stop, ‖ to pause (▶ resumes while paused). Grab the rest of the bar to move it; its place is remembered. Whenever a macro tap or swipe passes under it, the bar turns faint (since 1.0.113; it used to hide for a moment). While faint it cannot be pressed and a touch reaches the app below. (2) Pull down the notification shade. The run pauses at that moment and the notification offers Resume and Stop macro (1.0.96; it used to end as a failure and the notification vanished). Closing the shade does not restart it. Resume closes the shade and continues once the target screen has been steady for half a second (if none appears within five seconds the run stays paused). A step cut off midway is sent again from its start, so an interrupted tap is pressed again. The time limit does not run while paused. (3) Turn the screen off with the power button; a macro always stops when the screen goes off. (4) `z2-action stop` (`z2-action pause` and `z2-action resume` pause and resume; 1.0.97).

**Bar to choose and run a macro (1.0.102)**: put `z2-action pick` on an edge panel or a tile ("Action macro: choose and run" in the item editor's macro list). Pressing it shows a bar over the current app: choose with "▾ name", run with ▶, close with ×. Once the run starts the bar turns into the stop bar and closes when the macro ends, so one icon covers every macro. That icon gets its own drawing (▶ with three lines) automatically (1.0.104).

**Drag speed (1.2.145)** Choose Drag speed in the screen macro editor and save 1×, 2×, 4×, 8× or 16× (16× since 1.2.177; it beats 8× on long straight lines). Before playback, long-press ～ on the picker bar and tap the multiplier beside the jitter controls to save the drag speed for the selected macro. During playback, long-press ～ on the stop bar and tap the multiplier to cycle speeds. The change starts with the next Drag through points step and lasts for this run. Waits keep their original duration. From 1.2.154 a macro called with `call` uses its own saved drag speed (or its caller's when it has none), and the stop bar replaces each macro's saved speed for that run only. From 1.2.155 a line such as `dragspeed 1` inside a macro changes the speed from there on (stronger than the stop bar). See Drag speed in [ACTION-MACROS.md](ACTION-MACROS.md). From 1.2.151 a faster drag keeps its shape: points are never closer than one screen frame plus margin (24 ms), and speed comes from skipping points on nearly straight stretches. The finger slows into each corner and only the straight middle runs fast. Time with the finger held still (such as a long press) is not shortened either. Curves and lines with many corners (such as scribbled fills) may not reach the chosen multiplier.

**Drag through points (1.0.35)**: screen-action macros have a new step, Drag through points. Tap the points in order with Pick coordinates and choose the time per segment; on replay the finger moves through all of them without lifting. Made for screens such as board puzzles where lifting the finger ends the move. Details: [Android action macros](ACTION-MACROS.md).

**Named Android action macros (0.8.571)**: Save text definitions through the CLI and run coordinate taps, holds, swipes, waits, app launches, shell commands and timed scrolling through one runtime. Execution provides one active run, completion tracking, cancellation, deadlines and history. Panels, tiles, existing macros and z2-when call the same definitions. See [Android action macros](ACTION-MACROS.md) for syntax, limits and examples. Build and device behavior not yet verified.

**Action-macro GUI appearance (0.8.578)**: the list is one row per macro - tap the name to edit, with run, duplicate and delete at its right. Whatever is running, and the Stop button, sit together in one bordered block, and above it is "Android action permission" (nothing runs without it). Steps line their numbers up in a left column and print the line itself in a fixed pitch, with repeat and branch bodies shown by a left rule and an indent. The colours are the same ones the edge-panel editor uses, built from your terminal theme.

**Screen actions on the foreground screen**: Coordinate, scrolling and UI-element steps can be saved without an app target. GUI Run moves z2term to the background and waits for another app to settle before starting. Each step resolves the foreground app at its start and holds the target during the action. Use `target PACKAGE` / `launch PACKAGE` for a specific app and `target current` to return to the foreground screen. See [Android action macros](ACTION-MACROS.md). Build and device behavior not yet verified.

**Add a view from the editor**

1. Tap ⚙ in the edge panel. If it is hidden, leave the panel open and long-press the space outside it (if that long press is turned off, use Settings › Edge panels › “Open edge panel settings”).
2. Open Layout → Add custom slot (macro / command).
3. Choose Display, then View (z2-view). In 0.8.640, the component is called Text display.
4. Enter a label and a command that produces HTML and calls `z2-view`. With the updated macros installed, use `rss.sh view` or `remind.sh view`. For your own prepared HTML, use `z2-view "$HOME/page.html"`.
5. Choose Manual only or Automatic in View refresh mode. Under Display, you can hide Refresh and Expand individually. Set the automatic interval or timeout in Advanced settings if needed, then Save → Done (or choose Save after Done). In manual mode, press Refresh the first time.

Since 0.8.641, the editor includes Choosing a component, guidance for the selected behavior, and field examples. Buttons, entries, choices, switches and lists are covered along with views. Use example only fills an empty draft field; it does not save or execute it.

**1.0.5 (versionCode 703)**: Added "Z2 Mono" to the terminal fonts. It is a monospaced font made for this app and covers Latin letters, digits and symbols (Japanese and other scripts are drawn with the system font as before). Pick it under "Font family" in Settings. It ships in both the GitHub APK and the F-Droid build.

**1.0.4 (versionCode 702)**: The three terminal fonts (IBM Plex Mono, JetBrains Mono, Fira Code) now ship in the F-Droid build as well. Until now the F-Droid build had none of them and offered only the system font. On some devices the system font leaves a wide gap after every character; these three are now available there too. The GitHub APK is unchanged.

**1.0.3 (versionCode 701)**: The built-in keyboard has a new face for typing Japanese in romaji (`a` → あ, `ke` → け, `kyou` → きょう). Turn on "Japanese — romaji" in the face list under ⚙ Settings › Keyboard, input and reach it with the switch key (あa); it starts off. It is the letter face without TAB, ⇧, CTRL and ALT, which makes the letter keys a little over 10% wider. The letters and ESC, ⌫, ⏎ and the arrows sit where they do on the letter face. The right end of the fourth row is `、 。 ー`, and the space key converts while something is being composed and types a space otherwise. Conversion, candidates and learning are the same as on the flick kana face.

**1.0.2 (versionCode 700)**: Emoticons and ASCII art you added now have a list of their own. ⚙ Settings › Keyboard, input › "Your own emoticons and ASCII art" keeps just the input field and a count; press "Manage list" to open the list. There you can search, remove entries one by one or remove everything, and long art is folded to 6 lines (tap to show all of it). Until now every entry was listed inside Settings, pushing the other items down as the list grew. Also, Japanese input from an external keyboard (toggled with the half/full-width key, Shift + Space and so on) now works only when the app language is Japanese or you have turned the kana face on yourself. If you do not use Japanese, Shift + Space no longer switches to kana.

**1.0.1 (versionCode 699)**: Each pane title in the split view now has an expand button at its right end. Press it to go back to one pane showing just that tab (the same as double-tapping the title, without long-pressing the GUI button and choosing "One pane"). Also, `watch-basic`, `battery-alert` and `daily-report` were removed from the list under ⚙ Settings › "Show a guide" (the macros themselves can still be installed with `z2-macro install <name>`).

**1.0.0 (versionCode 698), stable**: The first stable release. One change since 0.9.34: running a file that has no execute bit (mode 644 and the like) directly now fails with "Permission denied", as on Linux (it used to start; `chmod +x` makes it runnable). Files in places where the execute bit cannot be set, such as shared storage (`/sdcard`), can still be run directly as before.

**0.9.34 (versionCode 697), release candidate**: After switching from root to another user you can get back to root with `su` / `sudo` again (0.9.33 made the switched process really appear as that user, which left no way back). On an OS that is already installed this takes effect once `su` / `sudo` are reinstalled (e.g. `pacman -S sudo util-linux` on Arch). Using them as root works as before without reinstalling.

**0.9.33 (versionCode 696), release candidate**: You can now connect to OpenSSH `sshd` (every connection used to be dropped). Also, after switching from root to another user (`su`, `runuser` and the like) the process now appears as that user (it used to appear as root no matter what).

**0.9.32 (versionCode 695), release candidate**: Fixes the action-macro problem that 0.9.31 did not actually fix: "tap → wait for the next screen with `wait-ui`" still stopped (the part that stopped it was the watchdog that runs during a macro).

**0.9.31 (versionCode 694), release candidate**: In action macros, tapping an element and then waiting for the next screen of the same app with `wait-ui` stopped every time with "Target application changed".

**0.9.30 (versionCode 693), release candidate**: The emoticon / ASCII art pad on the keyboard has a new ✎ tab for your own entries. Add them from ⚙ Settings › Keyboard, input › "Your own emoticons and ASCII art" (multi-line art is fine). They are included in backups. The built-in multi-line ASCII art grew from 16 to 40 pieces.

**0.9.29 (versionCode 692), release candidate**: "How to use (Tips)" in Settings now mentions that long-pressing the tab **+** opens one tab in another OS.

**0.9.28 (versionCode 691), release candidate**: Long-pressing the tab **+** lets you pick an OS and open just that one tab in it. The OS chosen in Settings does not change.

**0.9.27 (versionCode 690), release candidate**: `/system/bin/pm` and `am` ended with "cmd: inaccessible or not found" on Alpine, Ubuntu and Kali.

**0.9.26 (versionCode 689), release candidate**: Two problems that remained when 0.9.25 was checked on a real device. Android commands (`/system/bin/cmd`, `pm`, `am`) ended with "Failed transaction" when called from a tab as they are, and some realtime signals (36 / 38) started out ignored.

**0.9.25 (versionCode 688), release candidate**: Fixes found by installing extra commands on each OS and exercising them. Arguments longer than 4095 bytes were cut short; scripts without a `#!` first line failed with "Permission denied"; root could not write read-only files or delete read-only folders (this stopped a package install half-way on Ubuntu); walking a folder tree by name saw the wrong contents for mounted-in folders (`/proc`, parts of the home folder); `chroot` was unavailable (one of the reasons OpenSSH `sshd` dropped every connection; it still cannot accept connections).

**0.9.24 (versionCode 687), release candidate**: Fixes for commands that did not work on any OS. `uptime` and `w` ended with "Cannot get system uptime" (Arch / Ubuntu); calling an Android command such as `/system/bin/ls` gave "Unknown command"; `/system/bin/pm` and `am` failed to start with "expected absolute path". `/proc/uptime`, `/proc/loadavg` and `/proc/version` can now be read.

**0.9.23 (versionCode 686), release candidate**: Picking an OS under Linux environment in Settings now opens it in a new tab. It used to close and rebuild the tab you were using, which lost whatever was running there and its scrollback. The original tab is left as it is.

**0.9.22 (versionCode 685), release candidate**: Fixes for things that tended to hang on every OS. A job stopped with Ctrl+Z now comes back with `fg` instead of freezing the tab; `su` / `sudo` no longer fail with "System error" (Ubuntu, Arch); pipe writers that never finished and `trap` handlers that were never called are fixed. Commands installed into `~/.local/bin` can be run by name with no setup. On Alpine, CLIs that embed their JavaScript in a single executable now start. Connecting from "Connections" opens a new tab instead of replacing the current one. Adding users (`useradd`, `passwd` and friends) and installing packages that contain hard links (such as `tzdata` on Alpine) now work too. Programs that wait for connections (`tmux`, encrypting with `gpg` and so on) now also work when you log in over SSH.

**0.9.17 (versionCode 680), release candidate**: More symbols are available from conversion. Typing きごう now lists every symbol in the dictionary instead of stopping partway, and adds symbols the dictionary lacked, such as ①②, ♡, ✓, αβ and ㎝. They can also be reached by reading: まる → ①②…, はーと → ♡, ちぇっく → ✓, ぎりしゃ → αβγ…, たんい → ㎝㎏…. Dictionary words that exactly match the reading are always listed in full, however many candidates there are.

**0.9.16 (versionCode 679), release candidate**: The preview in the special key bar layout editor now scrolls sideways with the same key width as the real bar, instead of squeezing every key onto one screen.

**0.9.15 (versionCode 678), release candidate**: The speed toast shown when an edge-panel scroll starts is now short, and a new one replaces the previous one instead of queuing behind it, so repeated scrolls no longer pile up toasts and slow the screen.

**0.9.14 (versionCode 677), release candidate**: The special key bar now ends with F1–F12 by default. Scroll the bar sideways to reach them. If you have saved an edited layout, use Restore default in the editor to get them.

**0.9.13 (versionCode 676), release candidate**: Fixed continuous edge-panel scrolling that hitched every time the pointer was set down again at the end of its range, and that stopped getting faster above a certain speed. When the pointer reaches the end, a second pointer lands at the start before the first one lifts, so the view sees one unbroken touch and keeps moving. The range length no longer caps the speed.

**0.9.12 (versionCode 675), release candidate**: Fixed continuous edge-panel scrolling not getting any faster above a certain speed. A step cut short at the end of the range still took a full segment (80ms), so once a single step reached the end of the range, higher speeds changed nothing. A shortened step now takes only the time the set speed needs for it.

**0.9.11 (versionCode 674), release candidate**: Fixed a gap between the 3-button navigation bar (back / home / recents) and the keyboard when it is used as an OS input method on some devices. The lift for the bar also applied on devices whose input-method window already sits above the bar (Android 14 and earlier, for example), so the keyboard was lifted twice. The keyboard is now lifted only by the height that actually overlaps the bar, so it sits right on top of the buttons on every device.

**0.9.10 (versionCode 673), release candidate**: Fixed jerky continuous edge-panel scrolling. Each continuation used to be sent only after the previous one reported completion, so the finger paused at every joint. Three continuations are now queued ahead, and Android schedules each one right after the previous movement without a gap. Every segment moves the same distance, with no catch-up bursts. At the end of the range the finger lifts while still moving, and the next stroke lands while the view is still flinging.

**0.9.9 (versionCode 672), release candidate**: Continuous edge-panel scrolling can now move a browser back up with a downward swipe. Scrolling up shows the browser’s top bar again, and strokes that started on that bar did not scroll the page. Strokes now cover 60% of the viewport and stay at least 15% away from its top and bottom. To reduce jerky movement, each continued segment lasts 160ms, and travel owed after a pointer reset is repaid at no more than 1.5 times one segment’s normal share.

**0.9.8 (versionCode 671), release candidate**: Continuous auto scrolling retains direct terminal actions and uses continued vertical gestures for other surfaces. Travel accounts for touch slop, callback time and pointer resets. A slow release tail suppresses unwanted flings at resets and stops.

**0.9.7 (versionCode 670), release candidate**: Edge-panel scrolling now includes the app’s own windows, and the terminal exposes touch-free vertical scroll actions. Vertical actions keep horizontal pagers out of the target selection. Scroll timing checks whether fractional amounts are supported and uses reported travel to adjust page-sized actions. Swipe mode uses longer strokes to reduce repeated starts and stops. Manual and scheduled backups now include edge-panel settings, items, notes and note history.

**0.9.6 (versionCode 669), release candidate**: Fixes backup restoration failing after real-root chroot use leaves shared HOME inaccessible to the Android app. Both plain and encrypted backups prepare destination access before importing. Failure messages now also mention destination access.

**0.9.5 (versionCode 668), release candidate**: Swiping over an edge-panel text input now switches to the neighbouring tab. An unfocused input starts editing only after a completed tap; swiping does not focus it. Tab-direction swipes also take priority while editing, while long-press selection and scrolling along the item layout retain their behavior.

**0.9.4 (versionCode 667), release candidate**: Fixes background servers failing to start when the process ID recorded from an earlier run is now used by another Android app. Such processes are reported as not existing, so the server starts again. The snippet tab now reopens the group you selected last. Open a new terminal tab after updating.

**0.9.3 (versionCode 666), release candidate**: Fixes background-server start-time checks still failing when the Linux root directory is not writable. Compatibility snapshots are created in `/tmp` and removed after opening for reading. Connections through absolute symlinks to Unix sockets also work. Open a new terminal tab after updating.

**0.9.2 (versionCode 665), release candidate**: Improves background-server startup compatibility. Adds a boot-time fallback when Android denies system statistics, and supports Unix socket paths that become too long after rootfs translation. Open a new terminal tab after updating.

**0.9.1 (versionCode 664), release candidate, build unverified**: In split view, long-press a pane title and drag it toward the other pane to swap them; double-tap a title to show only that tab. The ⌨ triple-tap size bar now overlays the terminal (or GUI), so opening it no longer resizes the session. With the bottom in-app keyboard narrower than 100%, the keyboard floats over the terminal and moves freely by dragging the grip on its top edge (position remembered per orientation; terminal tabs only). 0.9.0 was not published; this is the release candidate.

**0.9.0 (versionCode 663), release candidate, build unverified**: This ends the 0.8 alpha series and is the candidate for the 1.0 stable release. Features are unchanged from 0.8.654. Until 1.0, only bug fixes ship, as 0.9.x. F-Droid submission starts with this version.

**0.8.654-alpha (versionCode 662), build unverified**: Settings gains an “Edge panels” group whose “Open edge panel settings” goes straight to the panel settings screen. It works while the panels are off: the edge bar stays hidden and they stay off after you close it. With no panel yet it opens the edge-panel guide, and without the display-over-other-apps permission it opens that permission screen.

**0.8.653-alpha (versionCode 661)**: Local GUI menus can use existing Android fonts for Japanese text. The keyboard toggle strip is removed; double-tap ⌨ in the toolbar to show or hide the keyboard. The accessory bar toggle and editor are now in Key layout (your own), with shared positions, widths, splits and gesture bindings for terminal and GUI tabs. Existing on/off preferences are retained. Close and reopen GUI after updating. Desktop release build, 168 related unit tests and lint (zero errors/warnings) passed. GUI rendering and touch interaction remain unverified on device.

**0.8.652-alpha (versionCode 660) — build unverified**: RSS views can add, change and remove subscriptions. GUI pinch-to-fit no longer emits wheel input that could switch virtual desktops; explicit desktop switching is available in the background context menu.

**0.8.651-alpha (versionCode 659)**: SSH destinations have an optional "Address at home". From home Wi-Fi, connecting to your home's public address failed with `ConnectException` for VNC, RDP and the shell on some routers. With a home address set, z2term connects there directly, without jump hosts, only when on the same network and it answers; away from home the public address is used as before.

**0.8.650-alpha (versionCode 658)**: Fixes and cleanup. `z2doctor` no longer reports an sshd running as a resident server as "not running". The edge panel scroll amount is only passed on Android 15 and later, where it exists (Android 14 ignored it). The share server's periodic check no longer runs many times at once when the app returns from the cached state. English text no longer pairs a number with a noun that may not agree (such as "1 files"), and Spanish plurals are complete. Unused strings are removed, and lint warnings are down from 251 to 0.

**0.8.649-alpha (versionCode 657)**: The edge panel Layout preview now matches the panel when sizes are automatic. In panels with a terminal and similar, note and terminal rows fill the remaining height in the preview too, and dragging starts from the real percentage. Icon rows have their real height, and empty space under the rows is drawn.

**0.8.648-alpha (versionCode 656)**: The edge panel Layout page has Reset all sizes under the preview. It returns every row height and item width of the tab to automatic at once; the rows stay as they are.

**0.8.647-alpha (versionCode 655)**: Edge panel icons now grow or shrink with the row height and item width. A row with a height fills it, and a narrow item fits its icon instead of letting it spill out.

**0.8.646-alpha (versionCode 654)**: The edge panel Layout page is easier to use. The preview now has the real panel's proportions; long-press an item to drag it to another row or onto a line between rows for a new row. Dragging the line under a row changes its height, and the line between items changes their widths (Reset size returns to automatic). The list's up/down buttons are replaced by ←→ for the order inside a row and a "Row N ▾" menu that moves an item to another row in one step, and the list keeps its scroll position.

**0.8.645-alpha (versionCode 653)**: Edge panels are now arranged in rows. Items in one row sit side by side and rows stack from the top, so app icons can sit in a row with a note below them. The arrangement belongs to each tab and no longer affects other tabs. Rows with a terminal, note or view fill the remaining height when the panel height is set. Settings are split into Layout, Panel, Gestures and Manage; Layout lists items row by row under a preview and moves them with the arrows. Existing panels keep their look and switch to rows on the first move. From the CLI, `z2-edge set ID:item row=N` sets the row.

**0.8.644-alpha (versionCode 652)**: Selecting text in edge panel fields and selectable text (including the settings page) now shows the Cut / Copy / Paste / Select all toolbar. Edge panels are overlay windows where Android shows no toolbar, so the app draws it above the selection (below when it does not fit).

**0.8.643-alpha (versionCode 651)**: Split panes omit the GUI-only outer frame and padding and retain their dimensions when focus moves between GUI and terminal. Keyboard visibility and reserved space are shared. The separate Layout button is removed, restoring the original tab-strip dimensions. Long-press the GUI (🖥) button next to + to arrange sessions; a short press still opens GUI. Settings Tips explains this gesture. Desktop release build, 73 related unit tests and lint (zero errors) passed. Fourteen related device tests passed, including per-frame pane measurements across 12 orientation, split and keyboard combinations, keyboard visibility retention and a touch long-press on GUI.

**0.8.642-alpha (versionCode 650)**: Layout places terminal, GUI, VNC and RDP sessions in two panes or on an external display. Settings adds experimental direct local GUI pixels from XWD, with existing RFB for input. `z2-file pick/save` opens Android document selection/export. Opted-in snippets process selected text from other apps, preview the result, and return it. Task-specific behavior stays in user commands/macros. Direct GUI uses a fixed starting resolution without GPU acceleration. Release installation, startup and the text-processing screen were verified on Android, and six tests passed in the separate debug package. External displays, split-pane interaction, text replacement and direct rendering on Android remain unverified. [Usage and specification](WORKSPACE.md).

**0.8.641-alpha (versionCode 649)**: Edge item editing now includes instructions and examples for every component and behavior. Choosing a component explains the available uses; selecting a behavior shows its purpose and the next settings to configure. Use example fills an empty draft field without saving or running it. Refresh intervals, timeouts, choices and dimensions have inline guidance. Text display is renamed Display to include HTML views. Available in all six UI languages. Swiping the tab strip scrolls its labels; swiping horizontally on a view changes tabs. View refresh is selectable as Manual only (default) or Automatic, and the Refresh and Expand buttons can each be shown or hidden. Purpose-specific logic remains in macros. Desktop release build, 133 related unit tests and lintDebug (zero errors) passed, along with seven Android device tests for touch routing, presentation and generic controls. Manual finger interaction with the actual panel has not been checked.

**0.8.640-alpha (versionCode 648)**: Edge panels now accept generic `type=view` items and HTML sent with `z2-view --edge PANEL:ITEM`. A separate `--controls` definition supplies text, date/time and choice forms and action buttons; values are passed as arguments to an installed macro. The app has no purpose-specific interpretation: RSS fetching and reminder storage, scheduling, addition and deletion remain macro-side. Bundled macros demonstrate the public protocol. No new dependencies. [Viewer and form documentation](VIEWER.md). Desktop release build, 104 related tests, and lintDebug passed. Not yet verified on device.

**0.8.639-alpha (versionCode 647) — built and verified on device**: On the hidden "chroot" engine, installing a package always failed with `not enough free disk space` even with plenty of space free. Read from inside the chroot, `/proc/self/mounts` has **no line for `/` at all**: the Android root lies outside the chroot and the rootfs itself is not a mount point. `/etc/mtab` is a symlink to that file, so anything asking "which filesystem am I on" gets it wrong — pacman could not determine the cachedir's mount point and aborted. The rootfs is now **bind-mounted onto itself** so it appears as `/` (the standard way to prepare a chroot). Verified on device: `pacman -Sy` installs to completion, and sshd starts inside the chroot (host keys generated, then a safe stop because no authorized_keys is set).

**0.8.638-alpha (versionCode 646) — built and verified on device**: The hidden "chroot" execution engine on rooted devices always died with `[process exited]` the moment a tab opened. The cause was the `TZ` value embedded unquoted into the chroot bootstrap script. A POSIX `TZ` writes the abbreviation as `<+09>`, so the shell read `<` as an input redirection and the script died (`can't open +09`) before ever reaching the line that runs `chroot`. The z2root path passes the environment directly and never goes through a shell, so only the chroot path was affected. Verified on a rooted device (Magisk, SELinux Enforcing): real-root chroot startup, the full set of bind mounts, job control, the `z2-*` commands, and the clock inside the distro.

**0.8.637-alpha (versionCode 645) — build and device verification pending at commit time**: Tiles running the Markdown reader `md.sh` now receive the folder icon automatically, including commands with quoted absolute script paths. Unrelated names such as `cmd.sh` and `md.sh.bak` are excluded. This fixes the missing assignment found by the bundled-macro icon test in CI. See the GitHub Release for publication-time verification results.

**0.8.636-alpha (versionCode 644) — build and device verification pending at commit time**: Fixed the scope used to calculate the keyboard layout preview height, addressing a Kotlin compilation error. The preview remains fixed at the bottom, capped at 45% of the available height and 320dp. See the GitHub Release for publication-time verification results.

**0.8.635-alpha (versionCode 643) — build and device verification pending**: The RSS guide now registers named Automation rules for polling and notification actions, then opens the collected article list. Open targets the article; List opens the collected page. The guide includes permission for opening screens from notifications and where to edit existing rules. Tile/widget assignment and rss-open installation are no longer part of setup.

**0.8.634-alpha (versionCode 642) — build and device verification pending**: The keyboard layout preview is fixed at the bottom again, with Multiple selection beside it. Settings scroll above the visible keys; the heading, instructions and mode controls remain in the scrolling area. The preview has a height limit to retain room for editing in landscape and while typing. Extra key rows scroll within the preview. Selecting another key keeps the current settings scroll position, and the redundant Back to keys and Edit selected keys buttons are removed.

**0.8.633-alpha (versionCode 641) — build and device verification pending**: The keyboard layout editor scrolls its heading, instructions, mode controls and keyboard preview together. Only Cancel and Save stay at the bottom. Tap a key to reach its settings; Back to keys returns to selection. Multiple selection stays beside the preview, followed by Edit selected keys. Choices wrap, action buttons have touch targets of at least 48dp, occasional appearance and structure controls fold away, and reset/delete sit at the end of the page. Edge-panel Appearance starts with size and placement, with a scrolling diagram. Width and height separate numbers from units (screen percentage or dp), opacity uses percentages, and grid columns use a picker. Controls follow the selected handle shape and item flow, while coordinates sit in an advanced group. Hidden values are retained and invalid input identifies the affected setting. Save, discard and conflict checks remain in place.

**0.8.632-alpha (versionCode 640) — build unverified**: Notes in an edge panel can now be copied, cut and pasted (reported as "long-pressing selects but no menu appears, so I cannot copy or cut"). In a window drawn on top of other apps, text can be selected but Android's floating selection menu does not always appear. ⇒ While a note is being edited, **Cut, Copy and Paste** now sit right below the text. Cut and Copy are dimmed while nothing is selected. The labels come from Android itself, so they follow the phone's language. ⚠ **The system selection menu is left alone** — where it does appear, it still works.

**0.8.631-alpha (versionCode 639) — build unverified**: In the key-layout editor, **"Multiple selection" has moved onto the preview keyboard** (reported as "it sits at the top where it does not stay put, which is awkward"). It used to live in the scrolling settings column, so it slid out of sight as soon as you scrolled to a key's settings — exactly when you want it. It now sits next to the keys you tap, and while it is on, the number of selected keys is shown underneath. The duplicate count in the settings column is gone.

**0.8.630-alpha (versionCode 638) — build unverified**: Making a QR code no longer needs `qrencode` installed. The encoder (ZXing) is already in the app for the QR tools screen, so the terminal can now call the same one (`z2-qr encode`). `z2-qr encode "text"` writes a PNG (by default `~/.z2term/qr/qr.png`) and prints where it went; `-t` draws it right there with block characters instead. `-p` is the size to aim for in pixels and `-m` the quiet zone in modules. The bundled `qr.sh` keeps using `qrencode` when it is installed and falls back to the app when it is not, **so there is nothing to reinstall every time a tab (distro) is rebuilt.** ⚠ Where the app is out of reach (over `ssh`), `qrencode` is still required.

**0.8.629-alpha (versionCode 637) — build unverified**: A new bundled sample macro, `md.sh`, reads Markdown here on the terminal (the eleventh). `md.sh README.md` lays out headings, lists, tables, code and quotes on the screen; links stay tappable and pictures appear in place inside a tab (`z2-img`). `md.sh -v README.md` opens it in the reading screen (`z2-view`) added in 0.8.628. **Nothing to install** — `sh` and `awk` are enough. Lines wrap to the width of the screen and never start with a closing punctuation mark; a table too wide for the screen breaks into "heading: value" lines; and since this terminal does not draw italics, `*emphasis*` is underlined instead (as man does). Install it with `z2-macro install md`.

**0.8.628-alpha (versionCode 636) — build unverified**: New `z2-view` reads a page you built on the terminal **inside the app** — no server, no browser. `rss.sh` now writes such a page on every poll (the user's report: "following RSS through notifications is hard to read"). Notifications stay as they were, with a second button: Open sends that article to the browser, List opens everything collected, grouped by site, with an Open button on each article. From the terminal it is `rss.sh view`. The page is shown with JavaScript and network loads switched off, and follows the terminal's colours.

**0.8.627-alpha (versionCode 635) — build unverified**: Edge-panel scrolling no longer touches the screen by default. It used to send a real swipe, which an app cannot tell apart from your finger, so on screens where swiping does something that action ran instead, and a stroke across a keyboard could type (the user's report: "the gesture types characters by itself — it is dangerous"). ⇒ it now asks the scrollable view directly and only falls back to a swipe where the app offers nothing scrollable. Appearance → Gestures → How to scroll offers **Automatic / Do not touch the screen / Send a swipe** (`scroll-how=auto|node|swipe` from the CLI). The scroll target is also picked from the window you are touching: a freeform window may hold no input focus, which left it unscrollable even while in front.

**0.8.626-alpha (versionCode 634) — build unverified**: Two changes to the drawings `z2-icon` ships. (1) `sync` is redrawn as **two arrows forming a loop** — the old one did not read as anything in particular (the user's report: "sync has turned into a mark that makes no sense"). (2) **A camera drawing, `camera`, joins the list** (16 bundled now). A tile whose command contains `shot`, `photo` or `camera` gets it automatically (it is looked at before `moon`, because `screenshot` contains `screen`).

**0.8.625-alpha (versionCode 633) — build unverified**: Four fixes to `z2-shot`. (1) While you draw, the hint and shape controls at the foot are hidden so they do not sit on top of what you are framing; they return when you lift your finger. (2) The frequent "could not capture the screen" failure is fixed: automatic bar colouring samples the screen about once a second, and capturing right after that was refused by Android's minimum interval between screenshots, so the capture now waits out the remainder. (3) A Circle shape joins Free, Rectangle and Oval, using the shorter side of the drag as its diameter. (4) Dragging the image in the preview moves what is cropped.

**0.8.624-alpha (versionCode 632) — build unverified**: The + and gear buttons can now be placed at the top or the foot of a panel (Position of + and gear in panel settings, or `tools-place=top|bottom` from the CLI). Left automatic they behave as before: in the navigation row when a tab switcher is present, otherwise at the foot. A panel set to `tabbar=off` also no longer shows a tab switcher when it has child tabs — adding a single tab used to force the switcher into view and pull both buttons up with it.

**0.8.623-alpha (versionCode 631) — build unverified**: New `z2-shot` captures only the part you draw around. Called from an edge panel button, it hides the panel and its handle, takes one screen image, and lets you draw on that still picture. Free, rectangle and oval shapes are available, and lifting your finger confirms the outline (Redo draws it again). You then choose whether the outside is transparent or keeps the original background, and Save (to Pictures/z2term) or Share. The panel, its handle and the selection UI never appear in the saved image. Needs Android 11 or later and the z2term Android actions permission.

**0.8.620-alpha (versionCode 628) — build unverified**: The edge item editor is split into Component and behavior, Display, Command, Value and Connections, and blocks the chosen component does not use are hidden. Advanced settings and item size and position fold at the foot. Edit turns into Close while the editor is open and closes it again, asking first if there are unsaved changes. Manage › Remove panel or tab now uses checkboxes, so several panels and tabs can be deleted at once; ticking a panel deletes its tabs too. The guide card list scrolls, and a swipe no longer sends a card’s command. Japanese labels now use パネル consistently.

**0.8.619-alpha (versionCode 627) — build unverified**: Edge mini terminals retain shells, output and drafts across closing, tab changes and reloads. Output appends; ↻ resets manually. Outside taps and Back end active typing first and otherwise close the panel. Sample handles default to 30% opacity. Guide commands now send bulk paste and a final Enter in one ordered write.

**0.8.618-alpha (versionCode 626) — build unverified**: Panel bindings now show item names and support reordering and disconnecting. Buttons without a name or icon show Run. Result Stop/Copy/Clear controls are hidden by default and can be enabled in advanced settings. The single `edge-workspace` guide creates one panel with Notepad, Translation and Terminal tabs; translation requires a separately installed command and the bundled macro. Restores long-press repeat for letters, uppercase letters and symbols.

**0.8.617-alpha (versionCode 625) — build unverified**: Creation uses Add app and Add item. Select components and behaviors independently, bind arguments, standard input and output displays, and configure per-item dimensions, alignment and free placement. Existing items, files and scripts are retained. See [components and behaviors](EDGE-MACRO-FORMS.md).

**0.8.615-alpha (versionCode 623) — build unverified**: Retains the 0.8.614 integration and corrects the unit-test syntax used by CI. Validation and distribution run on GitHub CI.

**0.8.614-alpha (versionCode 622) — build unverified**: The Linux engine now handles fd, cwd, namespace and memory-map magic links without interpreting their descriptions as filenames. This targets pipes, anonymous files, unlinked open files and working directories, and indirect executable references. Translation forms and mini terminals also receive outside long presses to open settings. Outside taps and Back keep these panels open; the panel captures outside touches. When the translation CLI is missing, the wrapper prints manual installation commands for the current distribution. Also fixes the translation macro icon mapping and Japanese weekday/clock parsing in byte-oriented shells and locales. Verification on the updated device is pending.

**0.8.613-alpha (versionCode 621)**: Horizontal flicks over terminal and translation results switch tabs while vertical drags still scroll output. Up/Down in the mini terminal recall the regular shell history. The action-row ≡ button opens existing snippets for selection, registration, editing and deletion, using the same data as the main app. Selection inserts a command; Run executes it.

**0.8.612-alpha (versionCode 620)**: Edge-panel tabs and Close keep the same position across pages, without switching window geometry. Mini-terminal input sits at the bottom; blank labels omit headings. Terminal and translation results scroll inside their result boxes, and the persistent help text is removed. Items can be deleted directly from the list, preserving its scroll position.

Use Delete on each item row and confirm there; opening the item editor is unnecessary. Deletion preserves the list scroll position and keeps note files. Panels with tabs share their configured height so content length cannot shift the tab row.

**0.8.611-alpha (versionCode 619)**: Edge panels support independent argument boxes, macro actions and result boxes. Bind text, choices or fixed values in argument order; clear, copy or stop results. A translation template uses the same form mechanism. Users install the translation CLI themselves; no SDK, model or automatic download is added to the APK. [Usage](EDGE-MACRO-FORMS.md).

**0.8.610-alpha (versionCode 618)**: Edge panels now offer a mini terminal with one-line commands and live output cleared before each run. Directory and environment changes last only for the current opening; closing also stops ordinary jobs. Explicit `nohup` jobs and detached `tmux` / `screen` sessions can continue. Outside taps and Back keep the panel open; use its Close button. No external dependencies were added. [Usage](MINI-TERMINAL.md).

**0.8.609-alpha (versionCode 617)**: The reminder macro accepts a weekday for a single upcoming reminder, including Japanese input such as `土曜日の夜九時` (Saturday at 21:00). Japanese morning/night expressions, kanji numerals and full-width digits are supported. A later time on the same weekday means today; a time already reached means next week. [Syntax and updating an installed macro](MACRO-GUIDE.md).

**0.8.608-alpha (versionCode 616)**: `z2-share --file` sends file contents through Android's share sheet. Incoming text and attachments are saved as one receipt, with an optional choice of registered snippets. Snippets can request text, numbers, choices and files, preview the command, then insert it for execution with Enter. [Sharing and command input guide](SHARE-WORKFLOW.md).

**0.8.607-alpha (versionCode 615)**: The call macro now describes its actual purpose: a notification to copy a phone number. It includes saved and unsaved callers whenever the title or body contains a bare number. The existing name `unknown-call` and automation rules remain compatible. Installed copies are not updated automatically: after updating the app, inspect `z2-macro diff unknown-call` and, if you have no custom edits to preserve, replace the copy with `z2-macro install -f unknown-call`.

**0.8.606-alpha (versionCode 614)**: Added Korean, Spanish, Simplified Chinese and Traditional Chinese strings for foreground-screen automation, recording, gestures and placement, fixing missing-translation lint errors. Updated the public pages to the current version.

**0.8.605-alpha (versionCode 613) — build not verified**: Screen actions can record a whole sequence of taps, swipes and two-finger touches until stopped. Choose a recording surface or live recording through root. Only leading/trailing idle time is trimmed; pauses and timed paths are retained. Manual acceleration/deceleration, double tap, pinch in/out and two-finger swipe are also available. Place saved macros in Quick Settings tiles or edge panels. Device behavior is not verified. [Details](ACTION-MACROS.md).

**Action macro GUI (0.8.572)**: Command list → Automation → Screen actions opens the list, creation, step editing, ordering, archiving (1.2.182), duplication, execution, stopping and history. Pick tap/hold points or swipe endpoints on the screen and return them as pixels or percentages. Since 0.8.579, picking requires no app launch or target directive. Selection consumes touch input and ends on cancellation, screen changes, screen off, disconnection or after two minutes. GUI text editing shares definitions with the CLI, with unsaved-change confirmation and stale-save detection. The screen respects app lock. Build and device behavior not yet verified.

**Coordinate-only picking and settings restoration (0.8.579)**: Pick coordinates moves the existing settings and editor tasks to the background and immediately starts coordinate selection. No launch or target step is required. Navigate allows normal interaction before resuming selection on the desired screen. Picking checks no target window and returns only numbers to the draft; saving allows unspecified targets and execution retains window checks. Settings visibility and scroll position return after backgrounding or unlocking, and the locked editor no longer overwrites its retained scroll position. Build and device behavior not yet verified.

**Action macro repetition, branching and reuse (0.8.573)**: version=2 adds counted/infinite loops, conditions based on device state or the focused package, and calls to saved macros. The complete call graph is validated and frozen before execution; cycles are rejected. Root and child deadlines, cancellation and a 10000-instruction run limit remain shared. The GUI offers loop/branch templates and a saved-macro picker; hierarchical block forms are added in 0.8.574. Progress includes location, iteration and branch outcomes. See [Android action macros](ACTION-MACROS.md). Build and device behavior not yet verified.

**UI elements and block editing (0.8.574)**: Click/long-click by visible text, description or resource ID, and wait for elements with deadlines. Choose selectors over the target app or inspect through the CLI. Explicit element requests read only the target window, excluding editable/password fields. The hierarchical GUI adds children, moves across groups, duplicates/removes complete blocks and manages else branches. Text, comments and line endings are retained, with shared cancellation and deadlines. See [usage](ACTION-MACROS.md). Build and device behavior not verified; added tests not run.

**Shared actions and gestures (unreleased)**: Gestures → Gestures assigns an ordered action list to tap, double tap, swipe up/down/inward/outward. Add, remove and move actions in the GUI; an empty list disables a gesture. Hold remains reserved for editing/relocation. Assigned directions take precedence over immediate button dragging; hold to relocate instead. Appearance previews never execute actions.

Actions include toggling this panel, Back, Home, Recents, notifications, launching an installed app selected from a list, waiting, commands, single up/down swipes, variable/fixed auto-scroll, stop, faster, slower and reverse. For example, compose “Launch app → Wait → Swipe up once”. Commands wait for exit and single swipes wait for Android completion before advancing. Failure/cancellation stops the remaining actions. Launch completion means the launch request was accepted; add an explicit delay for screen readiness. Use wait-ui in named action macros to wait for UI elements.

Limits: 16 actions, 0–30000ms per wait, 60000ms total waits, 30 seconds per command and three minutes per sequence. A new handle touch, screen-off, rotation, reload or service shutdown cancels the sequence. A new sequence cancels its predecessor; late callbacks cannot restart cancelled work. Starting continuous auto-scroll advances to the next action once started; scrolling may continue after the sequence finishes.

For left-edge variable scrolling, select a left-side bar and assign “Speed follows displacement” to up/down swipes. Release to start: up advances and down goes back. Set the slide distance to maximum speed with `gesture-range`, 32–2000dp (default 160), also available in appearance gesture settings. Speed increases linearly with displacement beyond touch slop, without a 5% minimum, reaching maximum at the configured distance. For example, `z2-edge panel ID gesture-range=640` with maximum 40000 gives 10000 at 160dp and 40000 at 640dp. A trigger without displacement starts forward at the configured speed. Maximum/fixed speed is 50–40000dp/s (default 600, nominal injected speed). Faster/slower multiply/divide speed by 1.5 and reverse changes its sign; adjusted speed is bounded to 2.5–40000dp/s. Touching a running handle pauses scrolling; releasing a bound swipe applies the adjustment. Taps always stop, so assign adjustment actions to swipes.

Scroll X/Y positions are percentages within the focused app window (10–90, default 50). Paths are shifted to stay inside the window. Single swipes use the same position. Only window ID, bounds and focus are read; UI nodes are not searched. Missing targets prevent startup; focus/size changes stop subsequent strokes, and adjustments must retain the original target. Accessibility is required.

With a keyboard open, scrolling is restricted to the terminal viewport excluding the built-in keyboard, and to window bounds above the Android IME. A change in that area stops playback. `z2-key permission` opens the service details or falls back to general Accessibility settings if the device denies that screen.

A stop tap does not open the handle. Physical touches outside also stop scrolling; synthetic input is excluded. Continuous swipes connect normally 80ms segments (at least three MOVE sampling intervals on slower displays) with `continueStroke`, keeping the pointer down even for tiny amounts. ⚠ Three continuations are queued ahead without waiting for completion (0.9.10). Android schedules a continuation of a running gesture right after the last queued movement, so the finger never pauses at a joint. Waiting for each completion paused the finger for the callback and re-dispatch time at every joint, which made scrolling jerky. Because queued events keep their timing, every segment moves a constant speed × duration, with no catch-up bursts. Strokes cover 60% of the target height and stay at least 15% away from its top and bottom, so they never start on a bar that reappears, such as a browser’s top bar (0.9.9). Add touch slop to the initial movement. ⚠ When the pointer reaches the end of the range, a second pointer lands at the start and the first lifts 1ms later (0.9.13). Both move at the same speed, so the distance between them never changes and the view sees one unbroken touch. From 0.9.10 to 0.9.12 the pointer lifted into a fling and the next stroke caught it; every range crossing added a stop, the fling and the touch slop, which made scrolling jerky, and speeds above one range per segment did not scroll any faster. Android reuses pointer ids (0–9) only once every pointer is up, so the relay that would need a tenth pointer lifts and lands again 1ms later inside the same gesture, catching the view before its fling moves. The speed is capped so one pointer takes at least one MOVE sampling interval to cross the range, keeping at most two pointers down. The relay is planned by [`EdgeSwipeRelay`]. A new gesture cancels queued continuations, so only a fresh start waits until the previous pointer has lifted. On stop, a one-pixel return over 160ms is queued after the remaining continuations before lifting, suppressing unwanted flings. Speed changes and reversals release the previous pointer before starting a new one. Single swipes retain the usual 480ms maximum. Speed is a target, with limits from viewport height, display refresh and app processing. See [Android continued gestures](https://developer.android.com/reference/android/accessibilityservice/GestureDescription.StrokeDescription#continueStroke(android.graphics.Path,%20long,%20long,%20boolean)).

Fields: `actions-tap`, `actions-double-tap`, `actions-up`, `actions-down`, `actions-inward`, `actions-outward`. Separate actions with `|`; arguments use `type:UTF-8-form-encoded-value`. Examples: `actions-double-tap=launch:org.example.app|wait:500|swipe-up`, `actions-up=scroll-variable`. Encoding preserves pipes, plus signs and newlines in commands. The GUI handles encoding automatically; each list is limited to 16KiB. Unknown actions and invalid arguments are rejected. Empty explicitly disables a binding; absent keys inherit legacy `open`/`run`/`gesture-*` behavior. `gesture-speed` remains the speed setting and `scroll-x`/`scroll-y` set position. CLI and GUI share `panel.conf`.

Since 0.8.568, the edge-panel ongoing notification does not contribute to the app icon count or notification dot. The next service start after updating migrates to a new channel with badging disabled, preserving the old channel’s notification preferences, including blocked status and importance. The running indicator and stop action remain available in the notification shade.

From 0.8.562, panels show only their items by default. Empty panels have no message or controls. Existing definitions are retained and use the new defaults.
**Hold panel whitespace to open settings. Hold a handle for 300ms, then release without moving to open settings; drag to move it as before. A tap-to-open button moves as soon as you drag it (0.8.565).** Done or Back returns to the panel. With unsaved edits, Back asks before discarding them (0.8.567). Done offers Save, Discard or Keep editing; Save saves and returns without pressing the Save button below. Every edit is checked before anything is written, and a mistake in any field saves nothing and stays in settings (1.0.25). To edit another panel, tap the title at the top (marked ▼) and choose it; it opens on the same page (Layout, Panel, Actions or Manage) (1.0.25). If the keyboard is visible, Back hides only the keyboard and keeps settings open.
Settings use a separate screen independent of panel width. Opening settings does not execute item commands or periodic readers.
From 0.8.566, the editor has Items, Appearance and Manage pages. Items show icons and names; tap a row or Edit to change it. Move items with the up/down arrows or hold and drag. App launch mode and label are in the basic form; commands and polling options are under Advanced settings. Removing an item requires confirmation in its editor and preserves note files.
Appearance groups size/position, icons/layout, title/controls and handles into collapsible sections. The size diagram and Save/Cancel buttons stay visible while the form scrolls; handle changes preview on the actual handles. While the IME is visible, the diagram collapses and fields scroll in the remaining space above the keyboard. Only Save writes definitions. Cancel, close and page/tab changes ask before discarding unsaved edits; screen-off and external reload still discard drafts. Items/Appearance/Manage and panel tabs replace content within the same overlay window, without exposing the app behind it (0.8.567). Manage contains names, panel/tab creation and deletion.
From 0.8.577 the settings screen and the panel take their colours from the app palette built out of your terminal theme (the accent is the brand green), so changing the theme moves the panel with it.
From 0.8.577 the **+** in the normal menu goes straight to the app list instead of opening settings. So you can tell it from the gear beside it, + is accented and bold and the gear stays quiet. Adding a custom slot is still gear → Items.
From 0.8.575 the editor's **look** is rebuilt; what it can do is the same. Items/Appearance/Manage sit at the top (the current page is underlined), with the panel and tab chips below them. Anything you can press is filled or outlined, and a button you cannot press dims. Collapsible headings carry `▾`/`▸`, and a group inside a group is shown by a left rule and an indent. Items is one row per item - icon, name, kind, Edit and the move arrows - and the long explanations moved below the list. ⚠ **The panel itself (the normal menu) looks exactly as before.**
From 0.8.620 the item editor is **split into blocks** (Component and behavior, Display, Command, Value, Connections); blocks the chosen component does not use are not shown, and Advanced settings and size/position fold at the bottom. **Edit opens it, and the same button - now Close - closes it** (tapping the row does too; unsaved changes are confirmed first). **To delete panels, open Manage › Remove panel or tab, tick what to delete** and press Delete selected. Ticking a panel deletes its tabs as well; ticking only a tab deletes just that tab. Several panels can be ticked at once.

**Save panel settings as commands (0.8.595)**: The edge panel Manage page now displays recreation commands with a Copy commands button. It exports saved settings and items as `z2-edge` commands. Selecting a parent includes its tabs and their order; selecting a child preserves existing parent settings and other tabs. Note contents, referenced scripts and images need separate backups. Select the panel/tab on Manage, then use Copy commands to save the text. A missing parent is created with its saved appearance; a child is appended to an existing parent. An already registered tab keeps its position. Reusing an ID adds or updates the specified settings; existing items and unspecified settings remain. Unsaved edits, note history, ON/OFF state and transient display values are excluded. Displaying or copying commands does not run them or enable panels.

Enable “Show + app button” under Panel → Title, tabs and buttons to add apps directly from the normal menu. Cancelling app selection returns to that menu. Hold and drag a run item to reorder it; drop into the first/second half of a target to place it before/after (vertical halves in a column, horizontal halves in a row or grid). Targets are outlined and dragging at an edge scrolls. Dropping outside leaves order unchanged. Whitespace long-press still opens settings (0.8.567).

Menus with child tabs allow direct selection in normal use. When the tab strip is hidden, tap the current tab name at the top to choose a tab (0.8.567).

**Arranging in rows (0.8.645)**: A panel is a stack of rows. Items in one row sit side by side, and rows stack from the top. The arrangement belongs to each tab, so changing an app tab never affects a terminal tab.
Example: five app icons side by side with a note below them.
1. Long-press empty space on the panel to open settings, then open Layout.
2. Add five apps with + App and one note with Add custom slot.
3. On the preview at the top, long-press an item and drag it. Drop it on a row to place it there, or on the line between rows to make a new row. Put the five apps in one row and the note in the row below. In the list under the preview, "Row N ▾" also moves an item to another row and ←→ change the order inside a row.
4. To change heights or widths, drag the line under a row up or down, or the line between two items sideways. The size is saved when you let go and shown under the preview (as a percentage of the panel). Icons grow or shrink to fit the row height and item width. Reset size on the row heading returns to automatic; Reset all sizes under the preview does it for the whole tab (the rows stay as they are).
5. To let the note fill the remaining height, set Panel height to Fixed height under Panel → Size and position and save (a panel with a terminal is fixed already). A note row with its own height does not grow.
A row of one item shows its name; a shared row shows icons only (Panel → Icons and names can always show or hide names). Existing panels keep their look and switch to rows the first time you move an item in Layout.

Presentation fields belong to the parent panel and apply to all its tabs (rows are kept per tab). Settings have no separate persistent state.
Every presentation setting below is also writable with `z2-edge panel ID key=value ...`; `z2-edge get ID` reads saved fields.

| Setting | Field / command |
|---|---|
| Title, close, add and settings controls | `title` / `close` / `add` / `settings` = `on\|off` (default off) |
| Tab bar | `tabbar=off\|on\|auto` (default off; auto shows it when child tabs exist. **off keeps the switcher hidden even with child tabs** — 0.8.624) |
| + and gear position | `tools-place=top\|bottom` (default automatic: the navigation row when a tab switcher exists, otherwise the foot. Setting it pins the side regardless of tabs — 0.8.624) |
| Item labels | `labels=on\|off` (omitted/empty follows tab layout; body text and results remain visible) |
| Width and height | `width` / `height` (dp or %, default 360dp / 72%) |
| Height sizing | `fit=content\|fixed` (default content; an empty panel keeps a 48dp touch area within its height limit) |
| Placement | `place=handle\|left\|right\|top\|bottom\|center` (default handle) |
| Custom position | `at=X%,Y%` (0–100, overrides place; empty clears it; percentage of space remaining after panel size) |
| Arrangement | `flow=vertical\|horizontal\|grid\|free` (omitted/empty follows tab layout; tabs without rows only) |
| Rows | Item `row=1..64` (0.8.645). Items with the same number sit side by side; rows stack top to bottom in number order. Kept **per tab**; a tab where any item has a row ignores `flow` and `columns` |
| Grid columns and icon size | `columns=auto` or 1–16; `icon-size=16..192` dp (default 40) |
| Handle shape, position, activation | `handle` / `side` / `offset` / `x` / `y` / `size` / `length` / `alpha` / `open` (also via `z2-edge handle`) |
| How to scroll | `scroll-how=auto\|node\|swipe` (default auto: direct terminal actions, continued vertical swipes for other continuous scrolling. node never touches the screen; swipe always sends a vertical stroke. In node mode, apps without fractional support move in page-sized steps. 0.9.8) |
| Bar colour | `bar-color=auto\|white\|black\|gray\|red\|orange\|yellow\|green\|cyan\|blue\|purple\|pink\|#RRGGBB` (default auto; also `z2-edge handle ID bar --bar-color blue`. A fixed colour is outlined in black or white, whichever stays visible. 1.0.14) |
| Panel colours | `scheme=THEME` (a terminal theme name: that panel alone takes its colours — frame, buttons and the page inside. Empty follows the terminal. In the settings screen this is Colours; the editor always keeps the terminal's colours. 1.0.14) |
| Add, name and order tabs | `z2-edge tab PARENT ID LABEL`, `panel ID label=Name`, `panel PARENT tabs=a,b` |
| Add/delete panels | `panel ID label=Name handle=bar side=right` / `delete ID` |
| Add/edit/delete/reorder items | `set ID:item key=value ...` / `remove ID:item` / `set ID:item order=N` |
| App launch mode / add note | Item `run=z2-intent -p PACKAGE --window MODE` / `type=note` |
| Macro forms | `type=argument/macro/result`; see [arguments, results and translation](EDGE-MACRO-FORMS.md). |
| Mini terminal | Item `type=terminal`. A running command can be answered from the input row, and Stop ends only that command (1.0.8). Retained across closing; reset manually with ↻; see [lifetime and controls](MINI-TERMINAL.md). |
| Note background / text colour | Item `note-background` / `note-color` = `#RRGGBB` (omitted/empty means automatic; writable with `z2-edge set ID:memo`) |

Optional add/settings controls are icons at the end. Tab/note addition and item editing live in settings. Run items can also be reordered directly in the menu.
Vertical, horizontal, grid and free layouts are available; horizontal rows scroll sideways. Automatic grid columns follow icon size; an explicit flow applies to all item types.
`layout=grid|list` remains the per-tab default. With flow omitted, grid arranges run items only and leaves other types in rows below.

An icon-only vertical bar can be configured with these commands or the corresponding settings:

```sh
z2-edge panel apps width=64 height=60% fit=fixed place=right flow=vertical labels=off
z2-edge set apps:a1 type=run 'run=z2-intent -p PACKAGE --window full'
z2-edge handle apps bar --side right --size 4 --length 20
```

Set panel size with `z2-edge panel main width=80% height=60%`. A `%` suffix means display percentage; plain numbers mean dp.
With fit=content, height is a maximum: short content shrinks the panel and overflow scrolls vertically. Tapping outside closes it without tapping the app behind it.

Bars default to 6dp wide and 6% of screen height. `--size` is clamped to 2–48dp for bars and 32–96dp for buttons.
The minimum rendered length is 8dp. `--alpha 0.05..1` controls opacity.
`--open swipe|tap|both` chooses activation; defaults are swipe for bars and tap for buttons.
Hold a bar for 300ms to move it. A tap-to-open button (`open=tap`, the button default) needs no hold: drag it and it moves (0.8.565). Buttons set to `open=swipe|both` still need the hold, because dragging would collide with opening. Bar hit areas are at least 24dp wide, independent of visible thickness.
While held, a bar fills its hit area at full opacity and shows dots with haptic feedback. A line previews the target edge.
Release snaps to the nearest left/right edge and saves `side`/`offset`; cancellation restores position and appearance.
Rotation recalculates the available area. Top/bottom snapping is not supported.

`z2-edge delete ID` removes that panel and its items, returning its ID and item count. Other panels remain.
An open deleted panel closes and its handle disappears. Use `remove ID:item` to delete a single item.

App addition offers Full screen (normal launch), Freeform, Split screen, and Ask every time.
The choice is saved in `run=z2-intent -p PACKAGE --window full|freeform|split|ask` and can also be edited through the CLI.

The app list also shows apps from the device's other profiles, such as a work profile, with the badge and name Android gives that profile (1.0.92). Picking one saves `run=z2-intent -p PACKAGE --profile N --window …`, which opens the app in that profile. N is the profile's serial number, which survives reboots. Apps in another profile open through Android's launcher API (LauncherApps), so split screen is not offered, and `--profile` takes only the app (`-p` / `-n`) and the window choice, not `-a`, `-d`, `--es` and the like. A paused or removed profile is an error; z2term never opens its own copy of the app instead. Profiles Android hides from z2term, such as a private space, are neither listed nor accepted.

Add item and Edit support all six item types. Blank optional fields clear their settings. Cancel discards input; saving an item changed externally is rejected.
Screen off hides panels and handles. Wake and unlock notifications trigger another check of unlock state before restoring handles. Screen off and service shutdown cancel waiting. Transient drawing failures no longer unregister wake notifications.

Panel and tab deletion requires confirmation within Settings. Notes are saved before deletion; local note files are removed with the panel, while external note files and child tabs are retained. Deleting the last panel disables panels.
Enabling panels when none exist creates a Main bar on the right and opens its empty panel. Existing panels are preserved.
Panel settings supports renaming the current panel or tab, adding a parent panel, moving child tabs earlier or later, and opening another parent panel. Explicit save and move actions write names and tab order to the definitions.

Thin bars draw their entire background at the configured width while retaining a touch target of at least 24dp.
Freeform launch behavior can be adjusted with options after `z2-intent --window freeform` (0.8.563). Edit the item command in panel settings or set the same `run` field through `z2-edge set ID:item 'run=...'`.

| Option | Launch behavior |
|---|---|
| `--reuse-task` | Allow task reuse (the default since 0.8.566; kept for saved commands) |
| `--os-bounds` | Let the OS choose position and size (the default since 0.8.566; kept for compatibility) |
| `--bounds-only` | For comparison, request inner 80% bounds without the private window-mode key |
| `--no-scale` | Skip Motorola's scaled-freeform request for this launch |

Since 0.8.566, the default clears the multiple-task flag and requests only the window mode, leaving existing tasks and remembered bounds to Android. Launches no longer submit inner 80% bounds every time. `--reuse-task --os-bounds` can be combined. Combining `--bounds-only` with `--os-bounds`, or using these options outside freeform mode, is rejected.
These switches allow comparison with the device’s standard launch path. Whether they resolve layout changes during navigation or restore window decoration still requires device verification. They do not change OS settings.

Freeform position, size, movement, resizing and decoration belong to the OS. Since 0.8.569, Motorola devices receive a vendor flag requesting the standard scaled window with inheritance across activity/task launches by default. “Do not scale down” in the item editor, or `--no-scale` in the CLI, keeps the previous window-mode-only behavior per item. The flag applies only to normal freeform requests, not `--bounds-only`. Other manufacturers receive no extra request from this setting. No overlay is added to track external window borders. Split brings the terminal to the foreground and launches a new task beside it.
Reported differences include OS-standard windows scaling the entire content while this launch path only narrows the viewport, followed by full-size content returning inside the window when moving it after navigation. Bounds-only launches can show the same problem; adjusting initial bounds is not considered a fix.
No external app or root is used. Freeform requests the non-public AOSP Bundle key `android.activity.windowingMode=5`, whose support depends on the OS. `ActivityOptions.setLaunchBounds` is used only for explicit `--bounds-only` requests. Split requests `FLAG_ACTIVITY_LAUNCH_ADJACENT`.
The Motorola extension is the non-public Bundle key `key_moto_flags` with `0x100000` (inheritable global freeform). Its value, task classification and inheritance were checked in the Android 16 framework implementation; support on future OS versions or other models is not guaranteed. No external service, signature permission or hidden method invocation is used.
Freeform fails if not enabled on the device. Entering split screen is supported from Android 12L; earlier versions require an existing split session.

**Distinguishing windows from the background** On Android 14 or later, enable Accessibility. Settings › Edge panel › Outline freeform windows is on by default. Small windows opened by z2term get a rounded green inner border independent of the floating icon setting. Windows reported as full-screen are excluded. The border may be absent if the window does not report its local bounds. Edges may lag during resizing. The caption bar at the top of the window (the strip with the close button) is outlined too (1.2.96).

**Floating apps you put away (1.2.17)**: when an app opened in a freeform window (an edge panel item or `z2-intent --window freeform`) is put away with the window's − button, its icon floats on the screen inside a frame with a green outline (the frame since 1.2.50). **Tap** it to bring the freeform window back, **drag** it to move it (the place is remembered per app). To **remove** it, drag it to the **✕ that appears at the bottom** once you start moving it and let go there (1.2.18; it used to vanish on a long press, so pressing a moment before moving removed it). Holding before moving still just moves it. Each app you put away gets its own icon. **Only the − button makes it float** (1.2.22). Closing with × or the trash, going home, swiping it from recent apps, or the app closing or crashing on its own does not. z2term recognises − from the notice that a caption button was pressed; with some devices' button names − cannot be recognised and nothing floats. Maximizing the freeform window stops floating it. Needs the accessibility service (z2term Android actions). Turn it off with “Float apps put away from a freeform window” under ⚙ Settings › Edge panel (on by default). The frame around the icon alone has its own switch, “Frame the icons of put-away apps” (on by default, 1.2.53).

The OS controls the final mode and reuse of existing tasks. Full screen means ordinary launch, not forced maximization of an existing window.

Use “+ Tab” in settings or `z2-edge tab main work Work`. Each tab is a panel referenced by the parent’s `tabs=work,home`.
The parent’s own items form the first tab; child handles are hidden. Up to 64 panels, 64 items each.
Nested, cyclic, and multiple-parent references are rejected. `list` marks children as `tab:parentID`.
Deleting a child detaches its reference; deleting a parent preserves child panels.

In settings, hold an item name and drag before/after another item to save every item’s `order`. Dropping outside leaves the order unchanged. Settings also expose item deletion and app launch-mode selection.

Choose Add item → Text input → Read and save a file to create a persistent editor. It retains the existing `type=note` format and supports Undo and Redo.
A blank note label (including whitespace only) hides the internal ID, icon and heading row so the body starts at the top (0.8.582).
The note item settings include Ruled lines (off by default, `note-lines=on|off`), including wrapped lines.
While editing, icon buttons for Undo, Redo, smaller text and larger text appear below the body. Text size is 10–32sp (default 16sp, `note-size`), saved per note item and applied to both reading and editing.
Undo and redo history is saved across saves, panel closure and app restarts: up to 100 history entries per text file, with a combined 256 KiB budget for past and future text (fewer entries for long notes). History lives in the panel's `.note-history/` directory (the shared home's `.z2term/edge/.note-history/` for external text files). External text changes or damaged history prevent stale history from being used. A history-only save failure keeps the already saved document intact.
Text defaults to `~/.z2term/edge/panelID/itemID.txt`; `file=~/memo.txt` selects another shared-home file.
Relative paths use the shared home; absolute paths must be accessible to the Android app and are not translated from guest-only paths.
UTF-8, up to 64 KiB. Closing, Back, tab switching, screen-off, close/off save edits; changes also save every 10 seconds while open.
External changes and write failures preserve edits in `.recovery` instead of overwriting the original and display a message.
Removing an item preserves its text file. Deleting a panel first saves edits, then deletes its internal text files; external `file` targets remain.
Notes do not accept live-value `push`; edit the file and reopen the panel.

`z2-edge toggle` toggles the service; `z2-edge open main --toggle` toggles the panel.
A tile assigned the single command `z2-edge toggle` displays the actual enabled state. Enabling requires an unlocked screen.
“+ App” in settings or the optional “+” on the panel shows an icon/name list with a search field matching names and packages. Selecting saves the app; rotation preserves the query. `z2-app pick` returns the selected package on stdout;
cancellation or a 120-second timeout fails. Other APIs remain available while selecting. When calling it from a panel command, set `timeout=130` or longer.

Accessibility is separate from overlay permission. `z2-key permission` opens service details with a fallback
to the service list. `z2-key app-info` opens App info for allowing restricted settings. The user operates the switch.
`z2-key status` distinguishes OS `enabled` from service `connected`. Simple `z2-key` items show a setup prompt
when disconnected; arbitrary shell scripts are not inspected. Check this status if actions fail after an APK update.
`z2-key split` attempts the OS action even when absent from the action list and reports rejection. App launch modes use the public Android requests described above.

An edge bar or draggable button opens your own controls while you use other apps. Commands provide
the contents: display text, toggle a state, choose a list entry or enter text.

Run `z2-edge permission` and allow Android to display z2term over other apps. Return to the terminal
and create a panel with a clock and a Home button:

```sh
z2-edge handle main button --at 85%,60% --label Controls
z2-edge panel main width=80% height=60%
z2-edge set main:clock type=text label=Clock 'run=date' every=30 order=1
z2-edge set main:home label=Home 'run=z2-key home' order=2
z2-edge on
```

Drag the floating button to move it (no hold with the default `open=tap`); its position is saved. Switch to a bar with
`z2-edge handle main bar --side right --offset 30% --length 6% --size 6 --open swipe` and swipe inward to open it.
Close with an outside tap, Back, or the optional Close button. Stop everything with `z2-edge off` or Stop panels in the notification.

For Back, Recents and other global actions, run `z2-key permission` and enable “z2term Android actions”.
If Android restricts the switch, allow restricted settings from z2term App info first. `z2-key status`
lists the actions the device provides. Auto-scroll uses focused-window metadata. Explicit element macros, selection and inspection also read target-window text, descriptions and IDs, excluding editable/password fields.

To capture only part of the screen, use `z2-shot`. Set an item to `run=z2-shot`: pressing it hides the panel and its handle, takes one screen image, and lets you draw on that still picture. `z2-shot free` (the default) traces freehand, `z2-shot rect` drags out a rectangle and `z2-shot oval` an ellipse. **Lifting your finger confirms the outline**; Redo draws it again. Then choose whether the outside is transparent or keeps the original background, and press Save to write a PNG into `Pictures/z2term`, or Share to hand it to another app. **The panel, its handle and the selection UI never appear in the image** — they are hidden before the capture, and you draw on the still picture afterwards. Needs Android 11 or later and the permission from `z2-key permission`.

Use `z2-app list` to find an application package, then set an item to `run=z2-intent -p PACKAGE`.
It automatically uses the application label and full-color icon; explicit `label=` and `icon=` override them.
`z2-app icon PACKAGE -o ~/app.png` also exports that icon as PNG.

```sh
# A display updated by another command or automation
z2-edge set main:message type=text label=Status
z2-edge push main:message 'Finished'
z2-edge badge main 'Done'

# Send entered text to a file, adding a newline in the shell
z2-edge set main:note type=input label=Note 'run={ cat; printf "\n"; } >> ~/notes.txt'

# Lists use label<TAB>value; the selected value reaches on-select as $1
z2-edge set main:pick type=list label=Actions 'run=printf "Home\thome\nRecents\trecents\n"' 'on-select=z2-key "$1"'
```

For `type=toggle`, `run=` changes the state and `state=` reads on/off, true/false or 1/0.
`z2-edge state main:ITEM on` updates the displayed state from outside. Use `out=panel` to show an action's
result in place or `out=notify` to receive it after closing the panel.

Text/toggle/list refresh on opening. `every=30` adds a 30-second interval only while the panel is open.
Closing, screen-off and reload stop readers; explicit actions finish unless you request `off`.
Closing, reload and rotation discard unsent input. Command timeout defaults to 30 seconds; `timeout=` allows up to 300.
For event updates, register a command invoking `z2-edge push` with the existing `z2-when`.

`z2-edge get ID` returns saved panel settings; `z2-edge get ID:item` returns saved item settings, both as `key=value` lines. Omitted defaults, comments and live display values are not included. Reading does not change definitions or require panels to be enabled.

Definitions live in `~/.z2term/edge/`. Run `z2-edge reload` after editing files directly. Copy the folder
to back it up; the current settings export does not include it. Pushed values and badges reset on app restart.
See `z2-edge --help` for types and options. Other-app freeform windows and launching apps into split screen
are not supported.

---

## 10. Troubleshooting (FAQ)

**Q. `sshd` won't work / the port is wrong**
→ Type `sshd` (not the full path `/usr/sbin/sshd`). Set the port via `Port` in `/etc/ssh/sshd_config`, or `sshd -p <number>`. Use 1024 or higher.

**Q. I can't type Japanese**
→ Switch to Japanese flick with the "あ" key on the left of the keyboard. Typing kana shows the candidate bar, so you can convert to kanji with the "変換" key or by tapping a candidate (long sentences are predicted automatically per chunk). If you want smarter conversion, switch to the phone's standard keyboard (Gboard, etc.) with the "⌨" toolbar button.

**Q. I can't select text well / can't select to the edge**
→ Long-press first, then drag with your finger. **If one word is all you need, double-tap is quicker** (0.8.420). To reach the edge, move your finger toward the top/bottom edge of the screen and it auto-scrolls. Drag near the end of the selection to change its range.

**Q. My resident servers (sshd, …) were stopped after updating the app**
→ **Since 1.0.204 they come back on their own.** Replacing the app makes Android shut it down once, which takes the resident servers with it. If they were running before the update, they are started again as soon as the update finishes (whatever "Auto-start on boot" says). If you had stopped them yourself, they stay stopped. When updating from 1.0.203 or earlier, start them once by hand: ⚙ Settings → "Permissions and notifications" → "Resident servers" → "Manage servers" → **Start**.

**Q. The terminal stops when I close the app**
→ Turn ON the **🔒 (background keep-alive)** button on the toolbar (🔒 = ON).

**Q. I can't see anything with `cd /sdcard`**
→ Turn ON the permission with "Allow all storage" in ⚙ Settings.

**Q. `ping` doesn't work**
→ It's not possible due to how phones work. Use `curl` for connectivity checks, and `nmap -sT` for port scans.

**Q. A GUI app prints only `segmentation fault` and won't start**
→ **Fixed in 0.8.177.** Update the app, then close and reopen that OS's tab. The cause was that the place for shared memory (`/dev/shm`) is not provided on phones by default, so GUI apps built around it (mail clients, browsers, and the like) shut themselves down partway through startup. No reason is printed, which makes it look like a plain crash. If it still happens after updating, check that it exists with `ls -d /dev/shm` and let the developer know.

**Q. Only the message/page area of a GUI app is blank, or a child process keeps dying**
→ **Fixed in 0.8.179.** Update the app, then close and reopen that OS's tab.

This used to happen with apps built on a web rendering engine (Gecko-based). The app's own frame and settings screens drew fine, but **the child process that renders content** died, leaving the content pane blank (`unable to find a usable font`). It was an interaction between that engine's own sandbox and z2term, and **the fix keeps the app's defenses intact**.

If you still see it after updating, you can work around it by turning that sandbox off when launching the app:

```sh
MOZ_DISABLE_CONTENT_SANDBOX=1 <app>
```

Note that this **removes one layer of the app's own defenses**, so weigh that risk when opening HTML mail from untrusted senders or unfamiliar sites. It is meant as a stopgap rather than a permanent setting — please report the symptom if you need it.

**Q. GUI drawing feels sluggish**
→ Phone kernels have no SysV shared memory (`shmget`), so X11's fast drawing path (MIT-SHM) is unavailable. That is a platform limitation and cannot be fixed here. Most apps switch to another method automatically, so the result is "works, just a bit slower". If some app renders incorrectly, try turning MIT-SHM (shared memory) off in that app's own settings.

---

## 11. Z2Term's own commands (quick reference, `z2*`)

### Use commands without Linux

Run `z2help` for the supported scope. Helpers include `z2-notify`, `z2-battery`, `z2-torch`, `z2-state`, `z2-key`, `z2-action`, `z2-when`, `z2-edge` and `z2-tile`, within Android's available features and permissions.

```sh
z2-battery
z2-notify "Ready"
z2-when charge:start run 'z2-notify "Charging started"'
```

Notification permission and system event capture for charging triggers remain necessary. To create a panel, run the first command, grant overlay permission in Android, then continue:

```sh
z2-edge permission
z2-edge handle quick button --at 85%,60%
z2-edge set quick:light type=run 'run=z2-torch toggle' label=Light
z2-edge on
```

Run shell macros with `sh "$HOME/.z2term/macros/name.sh"`, using the system shell and Android utilities. Linux packages, GUI, Linux servers, `z2-macro` sample installation, `z2-audio` and `z2-img` require Linux.

Settings and rules stay in the shared home and carry over when Linux is installed. Use `$HOME` / `~/` for portable file paths. Installing an OS also switches background commands to the selected Linux environment, so commands depending on Android-only absolute paths or utilities may need adjustment.


**Play terminal audio (0.8.588)**: Open a new terminal tab and run `z2-audio install` once. Prefix the original command with `z2-audio run`, for example `z2-audio run python3 /root/player.py /root/movie.mp4 --audio`. To use the original commands inside a shell, start `z2-audio run zsh`. Its dedicated audio connection ends with the command. No GUI setting is required. Player volume options and Android media volume remain available. `z2-audio -h` / `--help` explains usage. Requires a PulseAudio-compatible player in a local Linux terminal.

These are "Z2Term-only" commands that Z2Term automatically installs into every distro. Just type them in the terminal (they're on your PATH, so the location doesn't matter). They are rewritten to the latest version every time the app launches.

### Version / info
| Command | What it does |
|---|---|
| `z2version` | Shows the running app's version, execution engine, OS (distro) and kernel. `z2version --short` prints just the version on one line |

### Call phone features
| Command | What it does |
|---|---|
| `z2-notify [-h\|-l] [-n name] [-c text] [-b label]... "title" "text"` | Post a notification (text optional; `-h` shows a pop-up banner, `-l` posts it quietly with no sound, vibration or banner, 1.0.199). **`-b` adds reply buttons** (up to 3); pressing one appends a `notify_action` line to `events.jsonl` so a macro can read the answer. **`-c <text>` adds a "Copy" button** (0.8.335) that puts that text on the clipboard. ⚠ For a macro running in the background this is **the only reliable way to hand something to the clipboard**: since Android 10 an app that is not in front cannot write it, so `z2-clip set` is dropped silently |
| `z2-ask [-t sec] [-H hint] [-d default] "question"` | **Ask a question and get the answer** (0.8.267). It arrives as a notification with a **reply field**, so it can be answered from the shade without opening the app. The answer goes to stdout: `name=$(z2-ask "Branch name?")`. Dismissing it, or the timeout (5 min by default), **fails without printing anything**, so `|| exit` expresses "give up if there is no answer". If you only need a choice from a list, `z2-notify -b` fits better |
| `z2-listen [-w word,word] [-l lang]` | **Turn what you say into text** (1.0.59). Capture it with `text=$(z2-listen)`. Recognition runs **on the device only**; your voice never goes to the network. So it works on Android 12 and later, on devices with on-device speech recognition (download your language for offline speech recognition in the device's voice input settings). Speak **with z2term on screen**; it stops when you go quiet. The first run asks for microphone access. With a list such as `-w "next,stop"`, it prints the matched word only when you say one of them (all of the recogniser's guesses are checked, not just the top one, so a word heard with a different spelling still matches). Exit codes: 0 = done, 1 = nothing heard or none of the words, 2 = unavailable on this device or right now (the reason is printed) |
| `z2-toast "message"` | Toast (short message at the bottom of the screen) |
| `z2-share "text"` | Hand text to Android's share sheet |
| `z2-share --file /sdcard/Download/report.pdf` | Share file contents with another app; multiple files supported. [Sharing and input forms](SHARE-WORKFLOW.md) |
| `z2-open <URL or path>` | Open a URL or file in the default app |
| `z2-vnc [host][:port]` | **Open a VNC screen in a new tab** (1.1.21). No connection needs registering. Without arguments it opens 127.0.0.1:5901 (screen :1 inside the phone); a number below 100 is a screen number (`:2` = 5902). It asks for the password (`--password TEXT` passes it, `--no-password` skips the question) |
| `z2-view --interactive <file.html> [title]` | Open only trusted HTML. Once you confirm, inline scripts can handle touches and read or write files you select. Save before closing. This mode opens a standalone full screen. Opening and single-message saves allow 8 MiB. Pages supporting chunks can save and open up to 256 MiB. Supported pages can keep five local drafts that survive cache clearing. |
| `z2-view --send ID TEXT` / `z2-view --receive ID` | Send text or read one reply using the private ID printed at launch. The page must handle messages. The command fails before the page is ready, after it closes, or when there is no reply to read. |
| `z2-view --show ID` | Bring an open page back to the front (1.2.178). It fails once the page is closed, so a macro can show the page or else open it, without adding a screen each time. |
| `z2-view <file.html> [title]` | **Read a page you made here, inside z2term** (0.8.628). No server and no browser. JavaScript and network loads are off, and only `http(s)` links leave for your usual browser. The phone's theme arrives as CSS variables (`--z2-bg` `--z2-bg2` `--z2-fg` `--z2-dim` `--z2-line` `--z2-accent`), so a page written with them follows the terminal colours. Up to 4 MB; embed pictures as `data:` URIs (remote ones are not fetched). `ls -l \| z2-view` or `z2-view -` reads standard input, and text that is not HTML (its first character is not `<`) is shown wrapped and monospaced (1.0.15). The full-screen view has Find for words in the page (1.0.15). See [VIEWER.md](VIEWER.md) |
| `z2-edit <file>` | **Edit a text file in z2term's own editor** (1.0.67). Change it in a plain text box; "Save" writes it back to the file (every save writes it back, and the command ends when you close the screen). A file that does not exist yet is created on the first save. UTF-8 text up to 1 MiB. Pinch with two fingers to make the text larger or smaller; the next file opens at the same size (1.0.68) |
| `z2-qr` | Scan a QR code with the camera and show one Open button for its content |
| `z2-qr link add SCHEME [COMMAND]` / `z2-qr link remove SCHEME` / `z2-qr link` | QR link handling (1.2.152). Without a command the link opens in the app that accepts it; with one, the scanned text is passed to it as `Z2_QR_TEXT`. Same list as Link handling in QR tools |
| `z2-qr encode [-o FILE.png] [-p PIXELS] [-m MODULES] [-t] [TEXT]` | **Make a QR code** (0.8.630). Nothing to install — the app encodes it, the same way the QR tools screen does. With no TEXT it reads standard input. A PNG by default (`~/.z2term/qr/qr.png`), and the path is printed; `-t` draws it here with block characters instead. `-p` is the size to aim for in pixels (default 600), `-m` the quiet zone in modules (default 4). Up to 2000 bytes |
| `z2-img [-w COLS] [-r ROWS] [--clear] <file>...` | **Draw a picture in the terminal** (0.8.495). PNG / JPEG / WebP / GIF / BMP. Pass `-` to read one image from stdin (`curl -s <url> \| z2-img -`). By default it **fits the terminal width**; `-w` (columns) and `-r` (rows) set it explicitly. `--clear` removes every picture drawn so far. Given several files, it prints each name on its own line before the picture. ⚠ **Pictures only appear in a z2term tab, or in a terminal that speaks the kitty graphics protocol.** Over `ssh` or inside a pager you just get gibberish. ⚠ By default it **only writes to a terminal** — down a pipe or into a file the bytes are indistinguishable from garbage — so pass `-f` if you really mean it. ⚠ The aspect ratio assumes a cell is twice as tall as it is wide; if it looks squashed, tune it with `Z2_IMG_ASPECT=0.45 z2-img photo.jpg` (smaller = taller). ⚠ **Large photos are subsampled while decoding** (4 megapixels max). Only a few hundred pixels ever reach the screen, so nothing looks different, but the original resolution is not kept in memory |
| `z2-clip get` / `z2-clip set [text]` | Get / set the clipboard (set reads stdin if no argument). `z2-clip set ""` clears the clipboard (1.2.49). ⚠ **Writing only works while you are looking at z2term** (or while z2term is the input method you use) — since Android 10 a `set` from a macro running in the background is dropped silently. For macros triggered by calls, SMS or notifications, use the `z2-notify -c` copy button instead (0.8.335) |
| `z2-battery` | Show battery level / charging state (JSON) |
| `z2-usage [HOURS]` / `z2-usage days [DAYS]` / `z2-usage 2026-12-27` | **Look back at battery and CPU use** (1.2.200): by hour (the last 24 hours by default), by day (14 days by default), or one day by hour. Below the table are the processes that used the most CPU in that period. `batt` and `mAh` are the drain of the **whole phone** (Android does not tell apps their own share), `cpu` is the CPU time z2term used, `lock` is how long z2term kept the CPU awake, `ssh` is how long "Prioritize SSH response with screen off" kept sending, `sleep` is how long the phone was asleep, and `net` is z2term's traffic. "of which: commands run from here" is the part of the name above it that came from commands it ran which ended between two of the 5-minute checks (their own names are not kept). It records every 5 minutes while z2term runs, without waking the phone, and keeps 90 days in `~/.z2term/usage.jsonl`. Pages shown inside the app (`z2-view` and similar) are drawn by a separate process, so their CPU time is not included |
| `z2-vibrate [ms]` | Vibrate (default 200ms) |
| `z2-say <text>` | Speak text via the device's text-to-speech (reads stdin if no argument). While it speaks a notification is shown; "Stop" there, the "Voice command" tile or **pressing the same volume button twice quickly** (within 0.3 s) stops it midway (normal presses still change the volume). **When it finishes, what was said stays in a "Last spoken" notification** (1.0.125), so you can read the reply with the volume down. Tap it to open **the list of earlier replies** (1.0.126; newest first, with date and time, up to the latest 50), where even a reply too long for the notification can be read to the end. The notification keeps only the latest one, and you can swipe it away. "Clear history" in the list's title bar deletes it. The list stays inside the app and is not included in backups. Nothing stays when you used "Stop" |
| `z2-torch [on\|off\|toggle\|status]` | Turn the flashlight on/off/toggle (default toggle; prints the resulting state) |
| `z2-rec start [-a none\|internal\|mic] [-t SECONDS]` / `stop [-o FILE]` / `status` | **Record the screen** to an MP4 in `Movies/z2term` (1.2.131). Android asks for permission at every `start`, which returns once recording has begun (exit 1 if you decline). `-a internal` adds the phone's own sound (apps that forbid capture stay silent) and `-a mic` the microphone; both need microphone access. `stop` prints the saved path, and `-o` moves the file there. The notification's Stop button and the `-t` limit save too. It cannot start while the phone is locked, and on some Android versions locking the phone ends the recording (what was recorded is saved). The video keeps the screen orientation it started with |
| `z2-media [playpause\|play\|pause\|next\|previous\|stop]` | Control media playback (default playpause) |
| `z2-volume <up\|down\|mute\|unmute\|N\|N%>` | Adjust media volume (prints the resulting current/max) |
| `z2-audio install` / `z2-audio run COMMAND...` | Play Linux command audio on Android without a GUI; release its connection on exit |
| `z2-sensor [light\|accel\|proximity]` | Read a sensor once as JSON (light/accelerometer/proximity; default light) |
| `z2-state [key]` | **Current device state** as JSON; with a key, just that value (`screen` `locked` `idle` `charging` `plug` `level` `temp` `wifi` `ssid` `ringer` `airplane` `headset` `bt_audio` `volume` `volume_max`). E.g. `[ "$(z2-state charging)" = "true" ]` |
| `z2-screen wake` | Request screen wake without dismissing the lock screen or changing the screen timeout. |
| `z2-screen keepon <1h\|30m\|90s>` | **Stop the screen turning off by itself, for that long** (`keepon off` puts it back early, `status` shows what is left). It changes the OS-wide screen timeout, so **it holds with the app in the background**. ⚠ Not the toolbar's 🔅, which only lasts while the app is on screen. The original value is always written back at the deadline (even if the app is killed or the device reboots). Max 24h in one go. **Needs "modify system settings"** (Settings › screen timeout) |
| `z2-dev awake\|anim\|childlimit\|freeform …` | **Switch developer options** (keep the screen on while charging, animation speed, the child process limit, freeform windows; `status` shows the current state). Needs a permission given once through adb → **§7.5** |
| `z2-tile set <1-12> <macro.sh\|command>` | **Put a macro or command on the quick-settings panel** (`list` / `clear <1-12\|all>`, `-l` for the label). Tap to run, tap again to stop (same deal as the widget buttons). The tile looks "on" while it runs (the colour comes from the OS). A locked device is asked to unlock first. ⚠ **There are exactly 12 slots** (raised from 4 in 0.8.294; Android fixes the number at build time, so there are spares). **A slot you have not assigned anything to stays out of the quick-settings list** (since 0.8.271, **with nothing assigned no tile is listed at all**; before that slot 1 remained as a signpost). **Assigning a slot asks you right there whether to put it on the quick settings panel** (0.8.355, Android 13+). The dialog carries **the name and icon you just assigned**, so you are not guessing on the edit screen. Say no and nothing is placed. ⚠ It only appears while z2term is in front, and **only one can be asked at a time** (a macro assigning two slots only asks about the first) — use **`z2-tile add <slot>`** for the rest. **`-i <drawing>` settles the drawing that dialog shows, in the same line** (0.8.357; e.g. `z2-tile set 4 backup.sh -l backup -i sync`). Names come from the `z2-icon sample` list. ⚠ An unknown name **assigns nothing at all** (a tile placed with the wrong drawing is harder to spot). ⚠ **A tile already on the panel does not need it** — `z2-icon` changes those on the spot; `-i` only matters *before* placement. ⚠ **Placing a tile is still your call** (Android does not let an app put its own tiles there). On the edit screen, look for **`z2term <slot number>`**: ⚠ **that list shows neither the name nor the icon you assigned** (Android gives no way to change them at runtime), so use `z2-tile list` to see which number is which. ⚠ `clear`-ing a slot also **removes that tile from the panel** (reassigning means placing it again). **A slot holding `z2-screen keepon` is special**: the "on" look means "the screen is still being held", **the time left is appended to the name** (e.g. "no sleep 60m"), and tapping releases it (the figure is read when the panel opens and does not tick while it is open). When turning something off is its own command, **`--off` puts both on one tile** (`z2-tile set 3 z2-torch on --off z2-torch off -l torch`): taps alternate between them and the tile looks "on" while it is on. Ordinary command pairs remember their toggle state. Direct `z2-torch` assignments follow actual Android observations, including external changes. **A macro can take arguments** (`z2-tile set 2 'remind.sh ask' -l remind`; 0.8.275 — the **first word** decides whether it is a macro). Two slots on the same macro get the same label, so give them `-l`. ⚠ A name ending in `.sh` that is not in `~/.z2term/macros/` is **rejected when you assign it** (letting it through would make it a command, which is not found, and the tile would do nothing). Scripts outside the macro folder go in with a full path. **When a tap seems to do nothing, look at `~/.z2term/tile/run.log`** — failures never reach the screen |
| `z2-icon pick <notify\|1-12>` | **Put your own drawing on the status-bar and tile icons** (0.8.294). **A tile fills its own icon in when the assigned name gives it away** (0.8.299 — `remind.sh` gets a clock, `battery-alert.sh` a battery). Anything you set yourself wins and is left alone from then on. **To go back to automatic, `z2-icon auto <slot\|all>`** (it overwrites your drawing and re-picks). **`z2-icon list` tells you which drawing is on which slot, by name** (0.8.300 — `auto` means it was picked for you, `custom` that you set it; `z2-icon list -p` prints the drawings as well). Pick one from the list by number (`z2-icon sample` lists them; `z2-icon sample <target> <name>` sets one directly). **A drawing of your own can be named and kept in that list** (0.8.300): `z2-icon save <target> <name>` adds it, after which it can be chosen by number or name exactly like a shipped one, so you can put the same drawing on another slot. `z2-icon forget <name>` drops it from the list — whatever you already put on a target stays where it is. To draw your own, `z2-icon edit <target>` opens `$EDITOR` on the grid — save it and it applies at once (`.` ` ` `0` `-` `_` leave a cell empty and **anything else fills it**, so draw with whatever you can see). Blank space around the drawing is ignored and it gets centred, so you need not fill every line. **The grid is 24 / 48 / 64 across** (0.8.379). The status bar shows these about 24px across, so 24 dots are plenty there — but **a tile is drawn much larger**, and there 24 dots show as steps. `z2-icon grid <24\|48\|64>` sets the grid new drawings are made on (24 by default; with no argument it prints the current one), and `z2-icon scale <target> <24\|48\|64>` lays a drawing you already have out on another grid. **The outline is smoothed on the way out** (0.8.382), so a drawing made on 24 dots still comes out smooth on a tile and the grid is not something to worry about day to day (`z2-icon show` prints the drawing as you drew it; the tile is smoother). `grid` and `scale` are for when **you** want to draw finer: `scale` halves the diagonal steps as it lays the drawing out, so what you have becomes the base to draw on. ⚠ **24 → 48 is the cleanest** (exactly double; 24 → 64 smooths up to 48 and lays the rest out, so some steps remain). ⚠ Flat areas and lone dots are only made thicker (apart from four corners being rounded, the shape you drew is untouched). ⚠ Laying one out on a smaller grid **drops thin lines**. ⚠ **A bigger grid does not make a bigger icon** — fill the grid, or the drawing comes out smaller than the one it replaced. From a file it is `z2-icon set <target> <file>` (`-` for stdin), `z2-icon show <target>` prints the current one, and `z2-icon clear <target\|all>` puts the built-in icon back. The targets are **`notify`** (one drawing for every notification this app puts out) and **slots 1-12** (one drawing each). ⚠ **There is no colour** — Android repaints these icons in a single colour of its own (tiles change colour between on and off), so only the shape is yours. ⚠ The status bar shows them about 24px across, so there detail finer than 24 dots is lost (what `show` prints is what appears; a 48 or 64 drawing is printed with two cells folded into one character so the line does not wrap on a phone). Which slot is on which grid is the 4th column of `z2-icon list`. ⚠ **Three things cannot be changed**: the icon in the quick-settings **edit** screen (where you drag the tile from), the **file-picker root icon**, and the **launcher icon** — Android fixes those at install time. Placed tiles and posted notifications do change |
| `z2-alarm at\|daily HH:MM[:SS] [name]` | **Time trigger**: writes an `alarm` event into `events.jsonl` at that time (`in 5m` / `list` / `cancel <id\|name\|all>` too). Unlike cron it fires during Doze. **Whether it lands on the minute is in `z2-alarm list` as `exact`** (0.8.333): `true` means on the minute, `false` means Doze only offers a slot every 9-15 minutes, so a phone left with the screen off can be that late (battery saver too). What flips it to `true` is **Settings › Apps › Z2Term › Battery › Unrestricted** (battery optimisation off). ⚠ The app never asks for the "alarms & reminders" permission — Android grants exact alarms to apps exempt from battery optimisation, and where it is not exempt scheduling quietly falls back (nothing is dropped). The same applies to `z2-when time:` and the deadline of `z2-screen keepon`. ⚠ **Before 0.8.302 the clock inside the distro was fixed to UTC**, so a wall-clock time like `18:30` was scheduled off by the zone offset (9 hours in Japan). From 0.8.302 it follows the device clock — **re-create anything you scheduled with an older build** |
| `z2-session list\|os\|new\|send\|capture\|attach\|close` | **Drives this app's own tabs.** `list` shows them (index, id, name, marks: `*`=visible, `!`=busy, `?`=not started, `@`=attached), `new [name]` adds one (with `--os <OS>`, as in `new --os ubuntu`, it opens in that OS; `<OS>` is an id listed by `z2-session os` or the start of a name; an OS that is not installed is refused and nothing is downloaded; with `--bg` it opens behind the tab on screen and the screen does not switch), `send <target> "text"` **only inserts** into that tab (add `--enter` to actually run it; the tab on screen does not change), `capture [target]` pulls the on-screen text, `close <target>` closes it. `<target>` is the index from `list`, an id, or a tab name. E.g. ``n=$(z2-session new build \| cut -f1); z2-session send "$n" 'make -j2' --enter`` |
| `z2-session key <tab> <key>...` | **Send keys to that tab** (0.8.311). `z2-session key 2 C-c` for Ctrl+C, `M-x` for Alt+x, plus specials like `F5` `Up` `Home`; several at once as `key 2 F5 Up Home`. Anything else goes as bytes: `key 2 --raw '\x1b[A'`. ⚠ **`send` cannot deliver Ctrl+C** — it is a paste, so you only get the characters `^C`. ⚠ Shift-modified character keys such as `C-S-a` are **refused**: a terminal cannot tell Shift apart, so it would be the same as `C-a` (function keys such as `S-Tab`, `S-Up` and `C-M-F5` remain distinguishable) |
| `z2-session group …` | **Manage tab groups** (1.0.149). `group list` lists them, `group new work 1 2 3` groups tabs 1–3, `group add` / `remove` move tabs in and out, `group delete` ungroups, `group show` puts a group on screen. `group send work 'uptime' --enter` types the same command into every terminal tab of the group and runs it (without `--enter` it only types). **`group broadcast start work` starts the 📡 broadcast** (1.0.175; add `--on` to send from the start). `group broadcast on` / `off` switches sending, `stop` ends it, `status` prints the state (`stop` / `off` / `on`). `group broadcast tab 2 3 off` unticks single tabs (`on` ticks them). Opening tabs, connecting, grouping and starting 📡 can all go in a macro you call from `z2-when` |
| `z2-session attach <tab>` | **Stay connected to that tab** (0.8.366). After `z2-session attach 2` you just type into it like any terminal (Ctrl+C works, so do full-screen programs). When you attach, the earlier log (the scrollback) is also sent to your terminal, so you can scroll back to read it (1.1.16; only the current screen while a full-screen program is running). **Leave with `Ctrl+]`** (any time). `~.` at the start of a line works too (as in ssh; type `~~` for a literal `~` there). ⚠ **Over SSH, use `Ctrl+]`** (0.8.370) — `~.` is eaten by the ssh in front of you and **drops the SSH session**. To send a literal `Ctrl+]` to the tab, type `~` at the start of a line and then `Ctrl+]`. ⚠ While attached the tab follows **your** window size — on the phone it wraps wrongly and looks broken, but it goes back when you leave. ⚠ **The tab on the phone stays live**, so what you type shows up there too. ⚠ A notification appears while you are attached (it keeps the app from being killed mid-session). ⛔ **You cannot attach a tab to the one you are typing in** (0.8.419) — its own output would come back as input forever with no way to stop it, so it is refused with a message. Attaching back to A from inside an A→B attach is refused for the same reason |
| `z2-usb list` / `z2-usb allow [number]` | **Use a USB device connected to the phone from Linux** (0.8.425). Run `list`, then `allow`, and approve Android's permission sheet. The number is optional when there is only one device. An ordinary USB-A-to-USB-C adapter works if it carries **data** and the phone supports USB Host/OTG. Permission lasts until the device is unplugged; run `allow` again after reconnecting it. ⚠ This covers dynamically linked programs on z2root that use ordinary `open` / libusb. Statically linked programs and programs issuing the `openat` system call directly bypass the shim and are not covered |
| `z2-server list\|start\|stop\|status <server>` | Start / stop **a resident server**. `z2-server add <name> <command>` registers one and `z2-server remove <server>` deletes one (1.1.95; a new one is added stopped). ⚠ A daemon started straight from a rule runs **outside the residency frame**, so it stops answering once the screen is off; starting it here puts it inside. `<server>` is the index from `list`, an id, or the name from the app. E.g. `z2-when wifi:connect run 'z2-server start sshd'` |
| `z2-conn list\|add\|open\|remove` | **Register and open connections (📜 → Connections) from the command line** (1.1.95). `z2-conn open home` opens SSH in a new tab (serial for a serial connection). `z2-conn open home sftp` opens the file screen, and a service added to the connection opens by name or kind, as in `z2-conn open home vnc`. The last column of `z2-conn list` shows what each one can open. Register with `z2-conn add ssh home me@192.168.0.10 --key ~/.ssh/id_ed25519` (also `webdav` / `smb` / `serial` / `serial-tcp`). ⚠ Passwords never go on the command line: `--password-stdin` asks for one (not shown on screen). Port forwards, jump hosts and services are added in the app's edit screen. `<connection>` is the index from `list`, an id or the name. e.g. `z2-when wifi:connect run 'z2-conn open home'` |
| `z2-when <trigger> run <cmd>` | **Automation hub.** Auto-run a command on charge / battery / time / device events (see "Automation hub" below). Also `list` / `remove <id\|all>` / `on\|off <id>` / `log <id>`. **To narrow it down**: `if=` (all of them) / `if_any=` (any one of them, 0.8.372); **to do something else when it does not match**: `else=` (0.8.372). E.g. `z2-when charge:start run ~/.z2term/macros/backup.sh` |
| `z2-macro list\|install <name>` | **Bundled macro samples** into `~/.z2term/macros/` (`diff` / `show` / `run` / `dir` too; **`remove <name>` deletes an installed sample** (1.0.6) — it stops on a copy that differs from the bundled one unless you add `-f`, and never touches macros you wrote) — a starting point for your first macro. **`list` shows the state of each one** (`new` / `same` / `differs`; 0.8.332). **Since 1.0.198 it also tells `update` (you have not edited it and the bundled one is newer) from `edited`**; After an app update, a notification announces unedited copies with a newer bundled version once (its Copy button holds `z2-macro update`). **Since 1.2.175, `install <name>` / `update` bring installed copies up to the bundled ones.** A copy you edited (`edited` / `differs`) is first backed up to `~/.z2term/macros/.backup/<name>.<date-time>-<number>`, then replaced, and the backup's location is printed (the newest 5 backups per macro are kept; no `-f` needed). **Save a macro you want to change under another name** — only copies with a bundled name are replaced. To keep one under the same name, `z2-macro hold <name>` keeps it out of both the notice and replacement (`unhold` to release, list in `~/.z2term/macros/.hold`). To see the difference first, `z2-macro diff <name>` (yours on the left). ⚠ **`differs` does not mean "out of date"** — your copy can be the one that is ahead (an extension never folded back into the app). Bundled: `watch-basic` / `battery-alert` / `daily-report` / `otp-clip` / `otp-sms` / `unknown-call` / `remind` / `rss` / `rss-open` / `qr` / `md` / `voice`. On install it also tells you **how that script is meant to be run** (drive it with `z2-when` / assign it to a widget button / register it as a resident server). ⚠ **No bundled sample belongs in a resident server** (0.8.338; they all run once and exit from `z2-when` or a button, so residency both restarts them every time they finish and burns battery while idle) |
| `z2-update [--check] [--keep] [--dir <folder>]` / `z2-update --apk <file>` | **Replace z2term itself with a newer version** (0.8.371). `--apk` takes a z2term APK you already have to the same install screen (1.1.3; only one signed like the installed z2term, other apps' APKs are refused). It checks GitHub Releases, and if there is a newer one, downloads the APK and takes you to **the install screen**. ⚠ **The last tap is yours** — Android has no way for an app to replace itself silently. ⚠ The first time it needs "Install unknown apps" (it says so if it is missing). `--check` only looks, `--keep` leaves the APK behind, `--dir` changes where it lands (by default it goes inside the app and is deleted once the update goes through). Settings > App info has the same button and the same two settings. ⚠ **Installed from F-Droid or a store? It refuses** — update it there. e.g. `z2-when time:daily=03:00 run 'z2-update'` |
| `z2-intent [-a ACTION] [-d URI] [-p PKG] [-n PKG/CLS] [-c CATEGORY] …` | Fire an arbitrary Android Intent (launch apps, open settings, set alarms, … see `docs/en/MACRO-GUIDE.md`). `-c` adds a category (1.0.69). With MAIN and a single `APP_` category, e.g. `-a android.intent.action.MAIN -c android.intent.category.APP_BROWSER`, the phone's default app (here the browser) opens |


**Bell and heart correction (0.8.590)**: The bundled icons now join their rounded and straight sections smoothly. Assigned, unedited stock drawings also use the corrected shapes after updating, including resized 24/48/64-cell versions. Drawings you have edited keep their existing shapes.

> Combine "trigger (event detection) → decide (shell) → action (z2-*)" to automate your phone (macros). See **`docs/en/MACRO-GUIDE.md`** for how — you can also feed it to an AI and have it generate the macro for you.

### Get reminders as notifications

**There is no calendar in the app.** Instead a bundled sample (`remind`) wires together the time
triggers, notifications and tiles that already exist into **a reminder that fires with the app
closed** (0.8.275).

```sh
z2-macro install remind                  # install it
sh ~/.z2term/macros/remind.sh setup      # once, up front (registers the hooks and the tiles)
```

**Add one**

```sh
remind.sh 30m take pills               # once, 30 minutes from now (90s / 2h too)
remind.sh 18:30 take out the bins      # once, at the next 18:30 (tomorrow if it passed)
remind.sh 07/30 19:00 fireworks         # month/day (next year if it passed)
remind.sh 2030 07/30 19:00 the day      # with a year
remind.sh 203007301900 the day          # digits only (07301900 = MMDDHHMM too)
remind.sh daily 07:00 weigh in          # every day
remind.sh weekday 09:00 standup         # Mon-Fri
remind.sh weekly tue 20:00 recycling    # that weekday only
remind.sh monthly 25 10:00 rent         # that day of the month
remind.sh yearly 07/30 19:00 birthday   # that month and day
remind.sh every 19:00                   # "every" alone works: this is daily
remind.sh every wed 19:00               #   weekly / every 15 19:00 -> monthly
remind.sh every 07/30 19:00             #   yearly (the next word decides)
```

**Forgot the syntax?** `remind.sh help` prints all of it. **To walk it from the install step, use Settings > Maintenance > "Show a guide" > "Remind me with a notification"** (0.8.314): step cards appear above the terminal and tapping one runs that line.
⚠ Through 0.8.313 `remind.sh help` was also seeded as a 📜 snippet, but **without the macro installed it only printed "not found"**, so it was removed in favour of the guide above.
⚠ **If you get `remind.sh: command not found`, that tab still has the old PATH** (0.8.314 puts the macro
directory on PATH out of the box on every OS, including SSH logins and the GUI's terminal). **Open a new tab**, or run `export PATH=$HOME/.z2term/macros:$PATH` in that tab.

**See and cancel**: `remind.sh list` (⏰ = one-shot / 🔁 = repeating / ✔ = already fired) and
`remind.sh del 2` (`del all` clears everything). ⚠ **You can also remove one from the "list" tile**
(0.8.286): tap it, the list appears as a notification, press **[Delete]** and answer with the number
(or `all`). Repeating ones also appear under 📜 → the
"Automation" tab, where you can toggle them or ▶ run one to try it.

**When it fires**: the notification carries **[Done] [+10min] [+1h]**, so you can snooze from the
shade with one tap. Pressing Done on a repeating reminder does not cancel tomorrow's.

**Add one without opening the app**: `setup` prepares two quick-settings tiles ("remind" and "list").
⚠ **You place them yourself**, from the pencil/edit screen of the quick settings panel. ⚠ **Tapping a
tile closes the quick settings panel** (0.8.284): while it is open, the question would be buried
underneath it and you could not answer. Tapping
"remind" asks "Remind you about what?" and "When?" in a notification reply box.
⚠ **If "When?" is written in a way it cannot read, it says why and asks again** (0.8.283). Your previous
answer stays in the reply box, so you only have to fix it. After three tries it gives up and tells you
"Not set" (before this it just ended quietly, so the tap looked like it did nothing).
**A successful one is announced too**, as an "⏰ Reminder set" notification with the plan and the text.

- **Days work too** (0.8.285): `tomorrow` and `Nd` (`3d`). **Leave the time out and it keeps the current
  time of day** (no invented default like 9am). ⚠ The list shows the **real date** (`07/31 18:30`) —
  keeping "tomorrow" would read wrong once the date rolls over.
- **Anything written the wrong way is not scheduled** (0.8.283): `18:70` (out of range), `daily` with no
  time, `1.5h` (not a whole number), an unknown weekday. You get the reason, in the terminal too.
- Firing can be **a few minutes late** (the booking follows the battery-saving Doze schedule). Not for
  anything that needs to be on time to the second.
- Reminders survive a reboot.
- For how it is built, see "5-9. Worked example: remind yourself with a notification" in
  `docs/en/MACRO-GUIDE.md`.

### Subscribing to feeds (RSS / Atom)

Combine existing tools for scheduled runs, notifications, opening articles in a browser and reading a list inside the app. **Register two Automation rules: polling and notification actions.**

**Use the guide (0.8.635)**: choose `rss` under Show guide. It walks through installation, entering a feed URL, granting permission to open screens from notifications, registering polling and notification actions, then fetching and viewing the list. No tile or widget setup is needed. The rules are named RSS polling and RSS notification actions. Skip steps already registered with ×, and edit rules in **Command list → Automation → Automation rules**.

**1. Install the macro and its requirement**

```sh
z2-macro install rss
python3 -V || apk add python3        # Debian: apt-get install -y python3 / Arch: pacman -S python
```

**2. Add subscriptions** — open `sh ~/.z2term/macros/rss.sh view` and choose Subscriptions → Add to enter an RSS / Atom URL. Each row also offers Change and Remove. Direct editing of `~/.z2term/rss/feeds.txt` remains supported (one URL per line; `#` starts a comment). Changes apply on the next poll, and collected articles are kept.

**3. Register polling in Automation**

```sh
z2-when time:every=30m name='RSS polling' run ~/.z2term/macros/rss.sh
```

Notifications appear only when something is new. **Do not go below 30 minutes** — polling costs battery. Edit the Automation rule to change the schedule.

**4. Register Open and List notification actions in Automation**

```sh
z2-when event:notify_action name='RSS notification actions' run 'case "$Z2_WHEN_EVENT_NAME" in rss:*) case "$Z2_WHEN_ACTION" in 一覧|List|列表|Lista|목록) sh "$HOME/.z2term/macros/rss.sh" view ;; *) z2-open "${Z2_WHEN_EVENT_NAME#rss:}" ;; esac ;; esac'
```

Open sends the article from the pressed notification to your browser. List opens the collected articles grouped by site inside z2term. The URL travels in the notification name, so Open always targets that article even with several notifications on screen. List labels from every supported language are recognized, including after an app language change.

**If an old notification rule already exists, edit it instead of adding another.** Replace its run command with the part after `run` in the example, without the outer single quotes. Leaving an old rule that always opens an article enabled would also open that article when List is pressed.

Opening a screen from a notification requires **display over other apps** permission. The guide has a permission card; `z2-edge permission` opens the same settings (shared with the edge panel).

**5. Try fetching and viewing the list**

```sh
sh ~/.z2term/macros/rss.sh
sh ~/.z2term/macros/rss.sh view
```

Each article on the page opens its original site. JavaScript and network loads are disabled for the list page. From then on, List in a notification opens the same page.

For a terminal list, use `sh ~/.z2term/macros/rss.sh list` (20 items) or `sh ~/.z2term/macros/rss.sh list 50` (choose a count). Tap a title to open it. Piped or redirected output includes the URLs as plain text.

**Using the list (1.0.14)**

- Articles are **folded by site**; tap a site name to open it.
- **Refresh** on the list screen, and Articles on the subscriptions screen, poll the feeds before rebuilding the list. List on a notification and `rss.sh view` from a terminal open what is already collected.
- **Delete** on an article removes just that article from the list. "Delete all articles of this site", at the top of an opened site, removes that site's articles after a confirmation. Subscriptions stay, and a poll does not bring the removed articles back.
- **Settings**, under the heading, switches four things.
  - **Thumbnail images**: a small image left of each article — the one the feed names, else the article page's main image. The newest 60 articles are covered, and each poll fetches the article page and the image. Needs Pillow for Python (Alpine: `apk add py3-pillow` / Debian: `apt-get install -y python3-pil` / Arch: `pacman -S python-pillow`).
  - **Keep past articles**: keeps the title, URL, arrival time and thumbnail of every collected article by month (the list holds the newest 500; this is never trimmed). Turning it on also takes in what is on the list.
  - **Notify new articles (scheduled poll)**: notifies new articles from the scheduled poll in Automation and from `rss.sh` typed in a terminal. On by default (1.0.21).
  - **Notify new articles (fetched from the list)**: also notifies when Refresh or Articles on the list finds new articles. They already appear in the list on screen, so this is off by default (1.0.21).
  - From a terminal, `sh ~/.z2term/macros/rss.sh notify off` (scheduled poll) and `sh ~/.z2term/macros/rss.sh notify-view on` (from the list) switch them too.
- **Archive** reads what was kept, one month and 50 per page. Search looks through every month's titles and URLs (space-separated words must all appear). "Delete this month" removes that month after a confirmation.

**Updating an older macro**: run `z2-macro install rss.sh`. If you had edited it, a backup is kept in `~/.z2term/macros/.backup/`, so bring back the edits you need from there (1.2.175). Edit the notification rule separately.

**Give important items their own notification** (optional, 0.8.334)

Put one feed or word per line in `~/.z2term/rss/important.txt` (part of a URL or title also works). Each matching article gets its own notification.

```sh
echo 'example.org' >> ~/.z2term/rss/important.txt
```

The summary body carries up to three items. Separate notifications are capped at **five per poll**, so a broad match cannot flood the notification shade.

| File | Contents |
|---|---|
| `~/.z2term/rss/feeds.txt` | Feed URLs |
| `~/.z2term/rss/latest.txt` | Title and URL, newest first |
| `~/.z2term/rss/articles.tsv` | Arrival time, URL and title for the list |
| `~/.z2term/rss/latest.html` | The list page opened inside the app |
| `~/.z2term/rss/settings.conf` | The choices under Settings (`thumbs=on\|off`, `archive=on\|off`) |
| `~/.z2term/rss/thumbs/` | Thumbnail images shown in the list |
| `~/.z2term/rss/archive/` | Kept articles (`YYYY-MM.tsv`) and their images (`thumbs/`) |
| `~/.z2term/rss/new.txt` | Only what the last poll added |
| `~/.z2term/rss/seen.txt` | Collected articles, used to detect new items |

One failed feed does not stop the others, and broken XML is skipped. `rss-open` remains available as a separate sample for opening the next article, recording opened articles in `opened.txt`; this guide does not use it.

### Hand something to another device as a QR code (0.8.308)

A sample for passing a long URL or a config **to another device without retyping it**: draw the code on screen and let the other device's camera read it.

```sh
z2-macro install qr                  # install it
# Since 0.8.630 qrencode is not needed (the app encodes it). Install it once per tab only
# where the app is out of reach, such as over ssh:
#   apk add libqrencode-tools      # Alpine (Arch: pacman -S qrencode / Ubuntu, Kali: apt install qrencode)

qr.sh "https://example.com"          # encode a string and draw it
qr.sh -f notes.txt                   # encode the contents of a file
z2-clip get | qr.sh                  # encode what you just copied
qr.sh -o ~/qr.png "text"             # save a PNG (nothing is drawn)
qr.sh -t "text"                      # print blocks instead of an image
qr.sh -h                             # the full help
```

- **The app does the encoding** (0.8.630). Inside a tab of z2term there is nothing to install. If `qrencode` is there it is used instead, so nothing changes for you. ⚠ Where the app is out of reach (over `ssh`), `qrencode` is still needed; only when neither is there does the script print the install command for that tab and stop.
- ⚠ **The image only shows inside a tab of this app.** On a terminal that cannot show images (over `ssh`, say) you get gibberish, so use `-t` there.
- ⚠ **To scan with a camera, prefer the image or the PNG.** Blocks (`-t`) can leave gaps between rows depending on the font: readable to you, not to the camera.
- Long input is **split into several codes at line breaks**, numbered `[1/3]`. Scan them in order.
- If it looks squashed, adjust the ratio: `Z2_QR_ASPECT=0.45 qr.sh "text"` (smaller = taller; default 0.5).

### Read Markdown (0.8.629)

A sample that lays out `README.md` or your own notes **so they can be read here, on the terminal**.
Nothing to install: `sh` and `awk` are enough.

```sh
z2-macro install md                  # install it

md.sh README.md                      # render it here, in this terminal
md.sh -v README.md                   # open it inside the app (z2-view)
md.sh README.md | less -R            # a long document, a screenful at a time (-R keeps colours)
cat notes.md | md.sh                 # read from standard input
md.sh -o page.html README.md         # write the HTML and stop (nothing opens)
md.sh -h                             # the full help
```

- Headings, paragraphs, lists (nested, numbered, `[ ]`/`[x]`), quotes, code, tables, rules, links, pictures and front matter (`---`) are handled.
- **Links can be tapped** (OSC 8). A terminal without it (over `ssh`, say) shows them as text.
- **Pictures appear in place** (`z2-img`). ⚠ Only inside a tab of this app; anywhere else you get the caption and the path.
- **Lines wrap to the width of the screen** and never start with a closing punctuation mark. Pick the width with `-w 60`.
- **A table too wide for the screen breaks into "heading: value" lines**, so it still reads on a phone.
- **`*emphasis*` is underlined.** This terminal does not draw italics, so otherwise it would look like plain text (`man` does the same).
- `-v` embeds pictures that are on this device into the page (1.5 MB each at most). ⚠ The reading screen fetches nothing from the network, so `http(s)` pictures stay as their caption.
- ⚠ **Setext headings (`===` / `---`) and reference links (`[text][1]`) come out as they are written.**
- If you have rules and arrows set to full width (Settings → ambiguous width), run `Z2_MD_AMBIWIDTH=2 md.sh README.md` so the table columns line up.

### Automation hub (`z2-when`)

Auto-run a command **when you start charging / the battery drops / a set time arrives**. No need to `tail` events yourself — you just **declare** the rule and it runs, even with the app closed and across reboots.
**However, every trigger except time, SMS and notifications (charging, battery, Wi‑Fi, sensors, new files, device events) only works while "detection" is on** (Settings › permissions and notifications): Android does not deliver those events to an app that isn't resident. SMS needs the receive-SMS permission, and `notify:` needs notification access.

**Rules may start servers too** (e.g. `z2-when wifi:connect run 'sshd --lan'`). A server started that way **keeps running** after the rule itself finishes (fixed in 0.8.253 — before that it was taken down the instant the run ended, so the log said "listening" while nothing answered). ⚠ It only survives **while the app is alive**; register anything that must stay up permanently as a **resident server**.

**You can also build them on screen** (0.8.272). In 📜 → the "Automation" tab, **+ New** lets you pick a trigger from a list and type the command. Tap **✎** on an existing rule to see the full command and its filters (`if` / `cooldown` / `between` / `days`) and edit them. When the command points at a single script, **its contents are shown too** (edit the script itself in the terminal). Rules created with `z2-when` in the terminal can be edited the same way — both read the same files (`~/.z2term/when/*.rule`).

<img src="../images/shot-automation.png" width="280" alt="The Automation tab in the command list, showing z2-when rules with on/off switches">

**Triggers are picked by what happened (1.0.54).** Tap the trigger box and the kinds appear in five rows: **Time, Power, Connections, Apps & notifications, Device**. Pick a kind and its choices are listed **as sentences**, one per line ("Battery level drops below the value (percent)"), with the form (`battery:below=20`) in small type underneath. Choosing one folds the list away and leaves just that sentence and form (tap to reopen). Choices that take a number get **a field for just the value**, so you never hunt for the digits inside the form. The `Event` choices come from the same list as `z2-when events`, so you do not need to remember names. **When the trigger cannot run with the current settings** (detection off, a permission missing, Accessibility off), the reason and a fix button ("Turn detection ON", "Request permission", "Open settings") appear right below it. The "Form" box at the bottom is the same single line as `z2-when` in the terminal, so forms not in the list can be typed there directly.

**Conditions are built by picking, not typing (0.8.373).** Under "When to run it", choose **all of them / any one of them** and add rows with **+ Add a condition**. The item (`connected to Wi-Fi` / `battery level (%)` / `Wi-Fi network name`, …) comes from a dropdown, so a typo can no longer leave you with a rule that never fires. Boolean items take "yes / no", name items "is / is not", number items "more than / less than" plus a value. **Every row shows its current value** (0.8.374). ⚠ **`volume` is not a percentage** — it is the device's own step count (0-15 on many phones), and without this you can write `volume > 77`, a condition that can **never** hold (hit on a real device). With `now: 0 / 15` on the row, picking a threshold is obvious. `battery level` shows `now: 74`, `Wi-Fi network name` shows what you are on right now (`now: (none)` when off). It is read once when the editor opens — no polling, no extra traffic. Right below, **"When it does not match"** takes a command to run instead (empty = do nothing). ⚠ **A condition written in the terminal that the screen cannot represent** (`screen=on`, or a rule carrying both `if` and `if_any`) is **shown as text** — the screen must never reinterpret and rewrite what you wrote.

**What you built, also as a terminal command (0.8.375).** At the bottom of the editor, **"The same rule as a terminal command"** shows the `z2-when` line for exactly what is in the form, rewritten as you pick things. Tap it to copy: pasting it in the terminal makes the same rule again (handy for putting the same automation on a second device). ⚠ It is **shown, not edited** — changing that line changes nothing — and it stays hidden until the trigger and the command are filled in.

**Rules can be named** (0.8.303). "Name" is the first field of the form. Give a rule a name and it becomes the heading in the list (the trigger stays underneath in small type), and recent fires use it too — so several rules on the same trigger, say `event:screen_on`, are no longer indistinguishable. **Leave it empty and the trigger is the heading, as before.** The name is display only; it changes nothing about when a rule runs. From the terminal, put it right after the trigger and before `run`: `z2-when time:daily=07:00 name='Morning report' run ~/.z2term/macros/report.sh` (quote it if it contains spaces).

⚠ **A command is always one line.** A rule file holds one item per line, so **a newline throws away everything after it** — a command pasted across two lines gets cut short and the rule stops working. Since 0.8.272 both the screen and `z2-when` **fold newlines into spaces**, so this no longer bites, but for anything long it is safer to **put it in a script file and register that path**.

How to register (just line up a trigger and a command):

```sh
z2-when charge:start        run ~/.z2term/macros/backup.sh   # back up when charging starts
z2-when battery:below=20    run "z2-notify -h 'Battery under 20%'"
z2-when time:daily=03:00    run ~/.z2term/macros/nightly.sh  # every day at 03:00
z2-when time:cron='0 9 * * 1-5' run ~/.z2term/macros/weekday.sh  # weekdays at 09:00
z2-when wifi:ssid=home       run ~/.z2term/macros/expose-lan.sh # when joining home Wi‑Fi
z2-when sms:otp              run 'echo "$Z2_WHEN_OTP" | z2-clip'  # copy an incoming OTP to the clipboard
z2-when sensor:shake         run ~/.z2term/macros/panic.sh        # when you shake the device
z2-when event:headset_plugged run ~/.z2term/macros/play.sh        # when wired earphones go in
z2-when 'event:ringer_*'      run 'z2-toast "$Z2_WHEN_EVENT"'     # on any ringer-mode change
```

- **Trigger types**
  - `charge:start` / `charge:stop` — charging started / stopped. **Only works while "detection" is on** (Settings › permissions and notifications)
  - `battery:below=N` / `battery:above=N` — the moment the level **crosses** N% (e.g. drops under 20). Also **only works while "detection" is on**
  - `time:daily=HH:MM` (every day) / `time:at=HH:MM` (once at the next HH:MM, then auto-disabled) / `time:every=30m`·`2h` (fixed interval, min 1 minute)
  - `time:cron='min hour dom month dow'` — a cron expression for finer control (e.g. `'0 3 * * *'` daily at 03:00 / `'*/15 * * * *'` every 15 min / `'0 9 * * 1-5'` weekdays at 09:00). Day-of-week is 0–7 (0 and 7 are Sunday). **Always quote it** since it contains spaces.
  - `wifi:connect` / `wifi:disconnect` / `wifi:ssid=<name>` — when Wi‑Fi connects / disconnects / joins a given network. **These Wi‑Fi triggers only work while "detection" is on** (Settings › permissions and notifications). Using the network name (SSID) also needs location permission. Inside the command, `Z2_WHEN_SSID` holds the connected network's name.
  - `net:online` / `net:offline` — when **a connection that works appears or goes away** (added in 0.8.264). `net:wifi` / `net:mobile` / `net:ethernet` fire when **the link in use switches to that one**. Unlike the Wi‑Fi triggers these **count mobile data** — "Wi‑Fi went away" alone doesn't tell you whether mobile picked it up or you're out of range. "Send everything once we're back online" and "stop when there's no service" go here. **Only works while "detection" is on.** Inside the command you get `Z2_WHEN_NET` (the link now) and `Z2_WHEN_NET_PREV` (the one before). ⚠ Going from Wi‑Fi to mobile doesn't change the fact that you're online, so `net:online` **does not fire there** (it looks only at what changed). ⚠ It waits until traffic really gets through, so it fires **a few seconds after the Wi‑Fi icon appears** (a connection you can't actually use isn't called "online").
  - `share:any` / `share:text` / `share:file` / `share:contains=<part>` / `share:ext=<ext>` — when **something is shared to z2term from another app** (added in 0.8.266). E.g. share a URL from the browser and have it downloaded in the background, or `z2-when share:ext=pdf run ~/.z2term/macros/pdf.sh`. **Works even with "detection" off.** Inside the command you get `Z2_WHEN_SHARE` (the text, or the path the file was taken into) and `Z2_WHEN_SHARE_KIND` (`text` or `file`). ⚠ **For a file, `Z2_WHEN_SHARE` is not a path but a string meant to be pasted into a shell** (`~` is left unexpanded, names with spaces come quoted, and several files are separated by spaces). `[ -f "$Z2_WHEN_SHARE" ]` is always false. `docs/en/MACRO-GUIDE.md` has a ready-made splitter under "⚠ The shape of what `share:` hands you". ⚠ What was shared **still goes on the input line as before** (writing a rule does not change that). ⚠ Sharing **opens z2term** — the share sheet targets a screen, so Android works that way.
  - `boot` — when **the device starts up** (added in 0.8.264; no `:`). E.g. `z2-when boot run 'sshd --lan'`. Like time and SMS, it **works even with "detection" off**. ⚠ It waits for start-up to complete after the first unlock (before that the app's files can't be read yet).
  - `sms:any` / `sms:from=<substr>` / `sms:contains=<substr>` / `sms:otp` — when an SMS arrives (any / sender matches / body contains / body has an OTP-looking code). **Needs SMS receive permission** (grant it via Settings › "SMS detection"). Inside the command you get `Z2_WHEN_SMS_FROM` / `Z2_WHEN_SMS_BODY`, and for `sms:otp` the extracted code in `Z2_WHEN_OTP`. Reading SMS directly avoids Android 15's OTP redaction.
  - `sensor:shake` / `sensor:light>N` / `sensor:light<N` / `sensor:proximity=near` / `sensor:proximity=far` — when you shake the device / ambient light (lux) crosses N up or down / the proximity sensor goes near or far. **These sensor triggers only work while "detection" is on**. Sensors cost battery, so only the sensors your rules use are turned on (none run if you don't use them). `shake` only reacts to a **firm shake** (deliberately set high so that walking around doesn't trigger it), and at most once every 3 seconds. Inside the command, `Z2_WHEN_SENSOR` names the sensor and `Z2_WHEN_LUX` holds the light level (for light).
  - `notify:any` / `notify:otp` / `notify:pkg=<part>` / `notify:title=<part>` / `notify:contains=<part>` — **when a notification arrives** (added in 0.8.236). Handy for confirmation codes that don't come by SMS (email, authenticator apps), e.g. `z2-when notify:otp run 'z2-notify -h -c "$Z2_WHEN_OTP" "One-time code" "$Z2_WHEN_OTP"'` (you take it from the notification's "Copy" button — it runs in the background, so `z2-clip set` would not land). The command gets `Z2_WHEN_NOTI_PKG` / `_APP` / `_TITLE` / `_TEXT`. Needs **notification access** (Settings > Permissions and notifications > Permissions > Read notifications), and works even with notification logging turned off. ⚠ Things like phone numbers can arrive **wrapped in characters that never appear on screen** (Android adds them to pin down the reading order). z2term **strips them before handing the text over** (0.8.356), so a macro that recognises `$Z2_WHEN_NOTI_TITLE` by its shape as a number just works. ⚠ **Before 0.8.356 incoming numbers hit exactly this and were never caught** (the bundled `unknown-call.sh` read them as names; you do not need to reinstall the macro).
  - `battery:temp>N` / `battery:temp<N` — **when the battery temperature crosses N °C upward / downward** (added in 1.0.54). Stop heavy work when the phone gets hot, resume when it cools. Needs **"detection" on**. The command gets `Z2_WHEN_TEMP` (°C).
  - `bt:connect` / `bt:disconnect` / `bt:connect=<name>` / `bt:disconnect=<name>` — **when a Bluetooth device connects / disconnects** (added in 1.0.54). Unlike `event:bt_audio_connected`, this **also sees devices that play no sound (watch, keyboard, car) and tells them apart**. Part of the name is enough (case-insensitive), or give the `AA:BB:…` address. Needs **"detection" on** and, on Android 12+, **Settings › Permissions & notifications › Nearby devices** (without it the system does not deliver the event at all). The command gets `Z2_WHEN_BT_NAME` and `Z2_WHEN_BT_ADDR`.
  - `app:open=<app>` / `app:close=<app>` — **when that app comes to the front / when you leave it** (added in 1.0.54). `<app>` is part of the package name or the app name (e.g. `app:open=com.android.settings`). Works while **z2term is turned on in Accessibility**, regardless of "detection". It only listens for window changes — no polling, no battery cost. Pulling down the notification shade or opening the keyboard does not count as leaving. The command gets `Z2_WHEN_APP_PKG` (the app now in front) and `Z2_WHEN_APP_PREV` (the one before). ⚠ In split screen it fires each time the front moves to the half you touch.
  - `steps:reach=N` — **when today's step count reaches N** (added in 1.0.54). It reads the phone's own step-counter sensor; no other app or Google service is involved. Needs **"detection" on** and **Settings › Permissions & notifications › Physical activity**. Steps are counted while detection runs and restart from 0 when the date changes (a reboot keeps the day's count). The command gets `Z2_WHEN_STEPS` (today's steps). The rule editor also shows today's count so far.
  - `file:new=<dir>` / `file:new=<dir>,ext=<ext>` — **when a new file lands in that folder** (added in 0.8.235; e.g. `z2-when file:new=/sdcard/Pictures/Screenshots run ~/.z2term/macros/shot.sh`). The command gets `Z2_WHEN_FILE` (full path) and `Z2_WHEN_DIR`. It fires **after the write finishes**, so it never grabs a half-copied file. Needs **"detection" on**.
    The same form also gives **`file:changed=<dir>` (a file already there was rewritten)** and **`file:deleted=<dir>` (it was deleted or moved away)** (1.0.54; `,ext=` works too). `Z2_WHEN_FILE_ACTION` says which (`new` / `changed` / `deleted`). ⚠ Since 1.0.54, **overwriting an existing file fires `file:changed`, not `file:new`** (before, an overwrite also ran `file:new`). Add a `file:changed` rule if you want overwrites too.
  - `event:<name>` — **any device event, by name** (added in 0.8.226). Run **`z2-when events`** to list the names (~40: `screen_on`, `unlocked`, `headset_plugged`, `bt_audio_connected`, `ringer_silent`, `airplane_on`, `alarm`, `notify_action`, …). 1.0.54 adds **`powersave_on` / `powersave_off` (battery saver), `dnd_on` / `dnd_off` (Do Not Disturb), `app_installed` / `app_removed` / `app_updated` (`Z2_WHEN_PKG` holds the package), `timezone_changed` (`Z2_WHEN_TZ`), `usb_attached` / `usb_detached` (`Z2_WHEN_USB` holds the device name) and `bt_connected` / `bt_disconnected`**. ⚠ Install / uninstall only shows apps that appear on the home screen (an Android rule). A trailing `*` makes it a prefix match (`event:ringer_*`), and `event:*` matches everything. Inside the command, `Z2_WHEN_EVENT` holds the event name.
    **The same rule will not fire twice within 10 seconds** (some events, like `screen_on`, happen often).
    Passive events (screen, charging, Wi‑Fi, …) need **"detection" on**, but `alarm` (set with `z2-alarm`) and `notify_action` (a notification button) **work with detection off**.
- **Typos are caught right away** (0.8.265): misspell a trigger — `z2-when net:onlien …` — and it **errors out instead of registering**. If it registered you would get a rule that sits in the list and never runs, with nothing to explain why.
- **Narrow a rule down with filters** (0.8.263): put them **right after the trigger** (before `run`) and they work the same way for **every** kind of trigger. They combine.
  - `if=<cond>` … only run when the **device is in that state**. Commas mean "and", a leading `!` negates. The conditions are exactly what `z2-state` shows (`wifi` `charging` `screen` `locked` `headset` `bt_audio` `airplane` `idle` / `ssid=` `ringer=` `plug=` / `level<30` `temp>40` `volume>0`). E.g. `if=wifi,!screen` (on Wi‑Fi with the screen off) / `if=ssid=Home` (only on your home network) / `if=level<30`.
  - `if_any=<cond>` … run when **any one of them** holds (0.8.372). The comma means "or"; the conditions themselves are the same as `if=`. Written together with `if=`, it reads "**all of `if`, and any one of `if_any`**". E.g. `if=charging if_any=wifi,ssid=Home` (charging, and on Wi-Fi or at home).
  - `else=<cmd>` … run this **instead** when the condition did not hold (0.8.372). E.g. `else='z2-notify "skipped: no Wi-Fi"'`. ⚠ **Only `if` / `if_any` reach it.** A run skipped by `between` (window), `days` or `cooldown` runs **nothing at all** — a rule you switched off for the night must not send you a notification at 3am.
  - `answer='<prompt>=><reply>'` … what to reply when the command **asks something** on the terminal (1.0.12). A run without a screen has nobody to answer, so a command asking `[y/N]` used to stop there. When **the last line of the output ends with that text**, the reply and Enter are sent. Repeatable (e.g. `answer='[y/N]=>y'`); the same question is answered every time it comes back.
  - `secret='<prompt>'` … a **hidden reply, such as a password** (1.0.12). Its content is not written in the command: enter it in the app's rule editor ("What to reply when the command asks" → "Hide the input"). It is **kept encrypted inside the app** and never reaches the rule file, the run log or a backup. It is sent only while the terminal hides typed characters, and once per run (asked again, the run is stopped, since the content was not accepted). After copying a rule to another device, enter it again there.
  - `cooldown=<duration>` … **do not run again for that long** (`30s` / `10m` / `2h`; a bare number means minutes). Useful for triggers that come in bursts, like `sensor:shake`.
  - `between=HH:MM-HH:MM` … only **inside that window**. It may **wrap past midnight** (`22:00-07:00`); the start time is included, the end time is not.
  - `days=mon-fri` … only on **those days**. Lists work (`sat,sun`) and so do cron-style numbers (`1-5`, where 0 and 7 are Sunday).

  ```sh
  # Back up when charging starts on the home network — at most once an hour
  z2-when charge:start if=ssid=Home cooldown=1h run ~/.z2term/macros/backup.sh
  # Weeknights only, and only while the screen is off
  z2-when time:every=30m if=!screen between=22:00-07:00 days=mon-fri run ~/.z2term/macros/nightly.sh
  # 7am daily: sync on Wi-Fi or at home, otherwise just say so
  z2-when time:daily=07:00 if_any=wifi,ssid=Home else='z2-notify "skipped"' run ~/.z2term/macros/sync.sh
  ```

  **Skipped runs are recorded too** — `z2-when fired` and the app's recent-fires list show `skip:if` / `skip:cooldown` / `skip:between` / `skip:days` (and `skip:if→else` when the stand-in ran instead), so instead of "it didn't run" you get **why** it didn't run. The **▶ (run once) button ignores filters** — it is there to try the rule out.
- **See and stop them from the app** (0.8.227): 📜 → the **Automation** tab lists your rules. Each row has an on/off switch, **▶ to run it once without waiting for the trigger**, **▤ for its run log**, and ✎ to edit. To delete, press **Edit** in the header and use ✕ (1.1.118: no confirmation; Undo brings it back and Done deletes it). The **Pause automatic runs** switch at the top stops **every** rule from firing (nothing is deleted, and ▶ still works). Below the list, **recent fires** show what ran — and what was held back (`paused`), so a rule that seems dead is easy to explain. While **Edit** is on, **drag a row** to reorder the list (0.8.249; the order is remembered and is **display order only** — it changes neither when rules run nor what triggers them). To put away a rule you are not using, press **Archive** while editing (1.2.183); it goes under "Archive (count)" at the bottom. **An archived rule is off, and Restore returns it to the on/off state it had.** Inside the archive ▶ still tries a rule, and turning its switch on puts it back in the list, running.
  The same things work from the terminal: `z2-when pause` / `z2-when resume` / `z2-when fired`.
- **List / remove / toggle**: `z2-when list` / `z2-when events` (names usable with `event:`) / `z2-when remove <id>` (`all` for everything) / `z2-when on <id>` `z2-when off <id>` / `z2-when log <id>` (see the run log)
- Inside the command you can use `Z2_WHEN_TRIGGER` (which trigger fired), `Z2_WHEN_LEVEL` (battery level then), `Z2_WHEN_SSID` (the network for a wifi trigger), `Z2_WHEN_NET` / `Z2_WHEN_NET_PREV` (the link now / before, for a net trigger), `Z2_WHEN_SHARE` / `Z2_WHEN_SHARE_KIND` (for a share trigger), `Z2_WHEN_SMS_FROM` / `Z2_WHEN_SMS_BODY` / `Z2_WHEN_OTP` (for sms triggers), `Z2_WHEN_SENSOR` / `Z2_WHEN_LUX` (for sensor triggers), and `Z2_WHEN_EVENT` (for event triggers; `alarm` and `notify_action` also set `Z2_WHEN_EVENT_NAME` / `Z2_WHEN_ACTION`) as env vars.
- Rules live as text under `~/.z2term/when/`, so you can **sync/back them up with git**.
- Time triggers use a battery-friendly mechanism (Doze-through AlarmManager), so **firing can be a few minutes off**. The `wifi` / `sms` / `sensor` / `cron` triggers are all available.

### Graphical (GUI) apps

Local GUI tabs read changed areas directly from Xvfb (experimental from 1.1.96, the default from 1.1.107). Turn off **Settings → GUI → Direct local GUI display** to use the conventional VNC display. See [Display placement and Android input/output](WORKSPACE.md) for setup and resolution details.

| Command | What it does |
|---|---|
| `z2gui start [WxH]` / `stop` / `status` | Start / stop / status of the Linux desktop (e.g. `z2gui start 1280x720`) |
| `z2gui selftest` | Check that the GUI connects (1.2.119). It starts a temporary screen and connects the same way a GUI tab does. It also runs automatically when a Linux package update changes the X server or other GUI parts, and notifies you with the reason if it fails |
| `z2run <GUI app>` | Launch a GUI app and open the GUI tab with it |
| `z2menu list` | List the GUI applications actually installed (name, command, description) |

> **The system monitor in the README screenshot is an example script, not part of the app:** [examples/z2mon.py](../../examples/z2mon.py). Install Python with Pillow and Tk (Arch: `pacman -S python python-pillow tk` / Debian, Ubuntu: `apt install python3 python3-pil python3-tk` / Alpine: `apk add python3 py3-pillow python3-tkinter`), then run `z2run python3 z2mon.py`. Android does not let apps see the whole phone's CPU use, so its CPU LOAD counts only the processes in this Linux environment.

> **The GUI tab never opens by itself (0.8.254).** There used to be a hook that opened it as soon as you ran something that looked like a GUI app, but **a text editor that merely talks to X for clipboard support tripped it too**, so it was removed. The GUI opens only when **you open the GUI tab yourself** or **you type `z2run`**.

> **Long-press an empty part of the desktop and a menu appears (0.8.498).** "Applications" lists **only what is actually installed**, so every entry really starts something, and "Windows" brings an open window back to the front. ⚠ Up to 0.8.497 that menu — along with moving windows, resizing them and Alt+Tab — **did not work at all**, because z2term was replacing openbox's whole configuration.
>
> ⭐ **KDE applications not remembering their settings is fixed** (found in 0.8.498, solved in 0.8.500). Inside an Android app the mechanism Qt (which KDE is built on) uses to save files did not work, so **not one byte of settings or cache survived** — the same reason a double-tap on a file picked no application. 0.8.500 steers Qt away from that mechanism, so settings persist and double-tap associations resolve. ⚠ This applies when the execution engine is z2root.

> **Press ☰ for a list of the applications you have** (0.8.499). Tap ☰ in the GUI toolbar and the GUI applications **actually installed** in that OS are listed; pick one and it starts (bringing the GUI up with it if it is not running yet). When there are many, the field at the top filters them. ⚠ Only entries that **really start something** are listed — applications you do not have never appear. ⭐ **The list is read once per app launch** (0.8.509); after that it opens instantly from what was remembered. **When you have just installed something, press ⟳ Refresh at the top right** to read it again. You can hide the button under ⚙ Settings › Display › Toolbar.
>
> ⭐ **The list coming up empty is fixed in 0.8.502.** The applications were always there; the app was dropping the list on the way in.

### Connecting
| Command | What it does |
|---|---|
| `z2-noti list` | **List the notifications on screen right now** (app, title, body). Read-only — it cannot press or dismiss them |
| `z2-noti trace start [package]` / `z2-noti trace dump` / `z2-noti trace stop` | **Temporary diagnostics for missing notification text (0.8.588)**. Enable capture, start, reproduce, then dump/stop. Records field types and UTF-16 lengths in memory for five minutes, keeping at most 128 events; returns JSON without text values or automatic file writes. Start clears results; process exit loses them. Missing source content cannot be reconstructed. Build and test-code compilation verified; device tests not run |
| `z2compat` | Linux diagnostics, foreground services and packages. See chapter 6. |
| `z2doctor` | **Self-check for when something doesn't work.** Lists version, permissions, detection and automation state; every `NG` line tells you what to do. It also shows **how things ended last time** (why they went away, 0.8.376), newest first: `app:` is the app itself, `tab:` is a terminal tab killed from outside (0.8.378), with the free memory at that moment (full history in `~/.z2term/exits.jsonl`). `z2doctor --clip` copies a report (SSIDs and IPs are left out) |
| `z2adb …` | `adb` to this phone itself (no PC) → see **§7.5** |
| `sshd` | Start an SSH server → see **§7** (defaults to "this device only" + key auth only) |

### Security (vulnerability testing)
| Command | What it does |
|---|---|
| `z2scan self [--save]` | Self-check this device/localhost (open ports, sshd config, SSH key perms, world-writable/SUID, PATH). No external tools. **`--save` also records the result as the baseline** |
| `z2scan diff [--quiet]` | Re-run the self-check and print **only what changed** since the baseline: `+` is new, `-` is gone. **Exit code 1 only when something is new** (things going away exit 0 — no need to be told). `--quiet` prints nothing at all when nothing changed |
| `z2scan baseline [clear]` | Show the saved baseline (`clear` deletes it) |
| `z2scan setup` | Install scanners (`nmap`/`lynis`) from your distro's official packages |
| `z2scan net [--allow-remote] [target]` | `nmap` TCP scan. Target defaults to `127.0.0.1`. A non-local target requires `--allow-remote` + a warning |
| `z2scan host` | Host audit via `lynis` (falls back to `self` if absent) |
| `z2scan cve` | Known-CVE scan of the rootfs via `trivy`/`grype` if present |

> Note: results stay local (nothing is sent out). **Only scan systems you are explicitly authorized to test.**

**Daily watch (tell me only what changed)**

Nobody reads a full report every day, so record "the way it is now" as the baseline and get told **only on days when something is new**.

```sh
z2scan self --save                      # once: make the current state the baseline
z2-when time:daily=03:00 run 'out=$(z2scan diff --quiet); [ -n "$out" ] && z2-notify -h "z2scan: something changed" "$out"'
```

`--quiet` prints nothing on a quiet day, so the notification only fires when `$out` has content.
If the change was you (you opened that port on purpose), re-record with `z2scan self --save`.

> The baseline is plain text at `~/.z2term/scan/baseline.txt` — the `[WARN]` / `[INFO]` lines of the report, so you can read it directly and keep it in git. Changing the app's language changes the strings themselves, so the baseline has to be re-recorded (you get a warning when that happens).

### Help
| Command | What it does |
|---|---|
| `z2help` | Prints this `z2*` quick reference in the terminal (with the app version at the top) |
| `z2term` | For now an alias of `z2help` (a reserved command that prints the same list). The name is reserved so `z2term` can be repurposed later |
| `<command> --help` | **The long explanation for that command** (e.g. `z2-tile --help`, `z2-icon --help`). Available on every `z2-*` since 0.8.331. Subcommand-style ones (`z2-tile` / `z2-icon` / `z2-when` / `z2-session` …) also answer to `-h` and `help`. ⚠ The ones that take a sentence (`z2-notify` / `z2-toast` / `z2-share` / `z2-open` / `z2-say` / `z2-ask`) take **`--help` only** — `z2-toast help` has to keep showing "help". `-h` on `z2-notify` still means "banner" |

> Note: the execution engine (z2k / z2root / chroot) is shown on the `engine:` line of `z2version`.

---

## 12. Friendly glossary

| Term | Meaning |
|---|---|
| Terminal | A screen where you operate a computer by typing text commands |
| Linux distro | A flavor of Linux (Alpine / Ubuntu, etc.) |
| Shell | The program that accepts commands (zsh / bash) |
| Package | Software you add on (git / vim, etc.) |
| SSH | A mechanism for connecting securely to another computer |
| Flick | An input gesture that "swipes" a key up/down/left/right |
| Home (~) | Your working folder |

---

If you have trouble or "I wish it worked like this" feedback, please tell the developer.
If you want to know the deeper internals, see `docs/en/DESIGN-SPEC.md`.

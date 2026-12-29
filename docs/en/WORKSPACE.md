# Display placement and Android input/output

1.2.16 (versionCode 1189). The app supplies session presentation, input routing, document selection and selected-text exchange. Users keep transformations and other task-specific behavior in commands/macros. No new Android library or third-party code is bundled.

## Split sessions (tab groups)

Tabs you want side by side go into a **group** (1.0.146). A group of two or more tabs takes one entry in the tab bar (with a count, such as `Work ·3`); tapping it stacks its tabs top to bottom (or side by side). A one-tab group is shown as a group too, so its pane title can be ticked for broadcast (1.0.159).

**Making groups**

- Groups are arranged in the **group editor** (the single place since 1.0.162). Open it with **long-press GUI (🖥) → Edit groups…**, the **📡 that slides out of + / 🖥**, or "Edit groups…" in a pane title's long-press menu. It is the same screen whichever way you open it.
- The editor lists every group on the left and the tabs in no group on the right. Tap a tab on the right to put it in the group framed in green; tap a tab in a group to send it back. Long-press a tab in a group and drag to reorder it, or let go without moving to rename it. Long-press a group's name to rename or delete it. "Top / bottom" and "Left / right" under the name choose how its tabs are arranged (1.0.160; top / bottom at first). A tab made with "+ New tab" starts at once (long-press to pick an OS).
- **Long-press the GUI (🖥) button next to +**, choose **Top / bottom** or **Left / right** and a tab: it joins the current tab's group (or the two become a new group).

**Using the panes**

1. Tap a pane to focus it; the first tap only changes focus. A terminal pane that is not focused still scrolls its scrollback when dragged up or down (a flick carries on); focus does not move and nothing is sent to the terminal. A full-screen program's screen has no scrollback, so it does not move (1.0.22). The green border identifies the input target.
2. Drag a divider to resize. Only the two panes beside it change, and neither shrinks out of sight.
3. **Long-press a pane title and drag** it onto another pane to move that tab (1.0.177). **Let go near an edge (the outer quarter) to put it on that side**; let go in the middle to swap the two. Rows and columns can be mixed, for example two side by side on top and one below. Before you let go, the place it will take is shaded green. Each divider can still be dragged. **Tabs in the tab bar can be dragged onto a pane the same way** — the tab joins the group on screen on that side (on a single tab not in a group, the two become a new group). Choosing "Vertical" / "Horizontal" again in the editor puts them back in one row or column. **Let go without moving** for a menu: rename, leave the group, close tab, edit groups.
4. The **expand button** at the right end of a title, or a **double-tap on the title**, shows only that pane. Press it again to return to the group.
5. The toolbar **⚪** starts or stops the log for the whole group at once (1.0.155). A **⚪ / 🔴** is always shown left of the expand button (1.2.99); pressing it acts on that pane alone: it starts recording if the pane is not recording, pauses while recording (🔴 → ⚪) and resumes while paused. Resuming from pause writes on to the same file. The file is created when there is first something to write.
6. Long-press a group's entry and let go to rename or ungroup it (the direction is chosen in the editor). A tab's long-press menu only renames it (1.0.162). **Long-press GUI → One pane** also ungroups the current tab's group.

How many tabs one group holds is set in **⚙ Settings → Tabs per group**: 4 by default, up to as many as fit with each pane keeping at least 4 rows with the keyboard open (at most 8).

A short press still opens GUI. **Settings → Tips** also explains the gestures. Grouped panes omit the GUI-specific outer frame and padding and keep their dimensions when focus changes between GUI and terminal. Keyboard visibility is shared. The built-in keyboard's conversion candidates appear at the bottom of the whole stack, just above the keyboard, whichever pane has focus (1.0.20).

When group names are long, **pinch with two fingers** on the tab bar to widen or narrow every tab and group at once (1.0.148).

Selecting a tab that is in no group shows that tab alone; the group stays, and selecting its entry returns to the pane last focused. Closing a grouped tab leaves the rest stacked. **Double-tap** a group in the tab bar to close the whole group, all its tabs (1.0.163; you are asked first if any of them is busy). Placement does not terminate sessions, and groups are retained for the current app process only.

## Typing into several tabs at once (broadcast)

Sends the same input to every ticked tab **across groups** (1.0.147; across groups since 1.0.156). Groups only split tabs that do not fit on one screen, so ticked tabs receive whichever group they are in. Tabs in no group never receive.

1. **Slide left starting on + / 🖥** at the right end of the tab bar. The 📡 hidden to their right slides in with your finger (1.0.151; it hides when pressed or after 4 seconds).
2. 📡 opens the group editor. Arrange the groups (to only arrange them, just close it) and press **📡 Start broadcast**. The editor opened from long-press GUI → "Edit groups…" is the same (1.0.162). The terminal tabs of every group are ticked.
3. A **📡 OFF / 📡 ON ·3** switch stays in the tab bar: tap it for ON / OFF. It always starts OFF, so you can check the highlighted panes before sending.
4. Use the tick box at the left of each pane title to choose which tabs receive.

**Who receives**

- ON, typing **in a ticked tab** → every ticked tab, in every group
- Typing **in an unticked tab** → that tab alone
- OFF → the tab you type in alone

When more than one tab receives, the receiving panes are framed in the warning colour (the theme's yellow).

**Sent / not sent**

- Sent: text and keys from the built-in keyboard, toolbar keys, pasting (also from the clipboard history), snippets, voice input, input from the Android keyboard and a physical keyboard
- Sent: what you type from a `z2-session attach` client (a PC, for example; 1.0.161)
- Not sent: text still being converted (committed text is sent), scrolling, taps and mouse, the search box, `z2-session send` / `key`, automation rules
- Cursor keys and pastes are rebuilt for each receiving tab's own state, so a tab running a full-screen program and a shell tab get the same key.
- Tabs that have not started and GUI tabs receive nothing.
- The confirmation for multi-line pastes shows how many tabs receive it.

To stop, slide left on + / 🖥 again and press **📡 Stop**, or use **long-press GUI → 📡 Stop** (1.0.162, so it can be stopped without knowing about the slide).

**From a command** (1.0.149): `z2-session group new work 1 2 3` makes a group and `z2-session group send work 'uptime' --enter` types the same command into every terminal tab of it and runs it. This goes to the named group regardless of the on-screen ON/OFF and ticks. See `z2-session --help`.

## External display

Connect a screen that Android exposes as an independent presentation display. Select its name under **Long-press GUI** for the tab you want to move. Devices offering mirroring alone cannot provide this feature.

Keep that tab active on the phone to use its keyboard; for GUI tabs, the phone surface becomes a relative touchpad. Switch to another tab to work in a separate session on the phone. **Return to phone**, or disconnecting the display, restores the phone presentation without ending the session.

Only one display controls a session's dimensions. Remote VNC keeps the server's real desktop size; local VNC and RDP use their existing resizing support. External presentation closes while the app is in the background and returns with the app. Locked sessions are hidden on both displays.

## Use a terminal tab as a pop-up (1.1.62)

**Long-press a tab and let go without moving**, then choose **Pop up** to float that terminal tab in a small window over other apps. It stays while you use another app with z2term closed, and you can type in it. You can open as many as you like.

- **Move** it by dragging the top bar (the tab name). **Resize** it by dragging any of the four corners (there is no mark; the opposite corner stays put; a corner is taken only once your finger moves, so a plain tap on a button or extra key in a corner still works). Position and size are remembered per tab (while z2term is running). It can be pushed **past the left, right and bottom edges of the screen** (1.2.24, to tuck it to one side); a strip of 64 dp stays on screen, clear of the navigation bar (1.2.32), so you can drag it back. It cannot go past the top edge, because that would hide the bar you move it by.
- **Type**: tap the terminal in the window to bring up the keyboard. Tap outside the window or press Back to close the keyboard and go back to the app underneath. The extra keys follow the extra-keys settings in ⚙ Settings (whether to show them, and their layout) and sit at the bottom of the window. The window does not move when the keyboard opens; if the keyboard covers it, drag the top bar to move it.
- **A whole group (1.1.68)**: long-press the group in the tab bar, let go without moving and choose "Pop up" to put the group in a window as a group. The panes keep the group's split and ratios; drag a divider between panes to change them (this changes the group itself, so it stays that way back in the tab). You type in the pane you touched (framed in green), regardless of the tab selected in z2term. Rearranging panes, broadcast ticks and per-pane logs stay in z2term's screen. Groups with a GUI tab cannot be popped up. Pane titles inside a group have no "Pop up" entry.
- **Scroll** by dragging the terminal or grabbing the scrollbar on the right edge of the window (as in a tab).
- **With several open**: only the window you touched last receives typing. Touching another window moves typing there and keeps the keyboard open; if they overlap, the touched one comes to the front.
- **— (minimize)** turns it into a slim bar with the tab name only. Tap it to restore it; drag it to move it.
- **↩ (back to tab)** closes the window and opens z2term on that tab.
- The original tab stays in the tab bar and shows "Shown in a pop-up window." with "Back to tab". The shell keeps running in the tab; only where it is shown moves (it is never shown in both places at once, because a shell has only one set of columns and rows). "Back to tab" in the same menu also brings it back. Closing the tab closes its window.
- It needs permission to display over other apps (the same one the edge panel uses); without it, the permission screen opens. Nothing is shown while the app lock is on. GUI tabs cannot pop up.
- ⚠ Action macros and AI operation cannot press what is under the window. Do not leave the window over a place they need to press.

## Direct local GUI display

On by default from 1.1.107 (1.1.96–1.1.106 had it as an experimental option, off by default; if you turned it off yourself then, it stays off). Turn off **Settings → GUI → Direct local GUI display** to use the conventional VNC display. Running tabs keep their original backend. Existing terminal shells also keep their original backend preference, so open a new terminal after changing this option when launching GUI commands from a terminal.

The existing Linux package installation path supplies Xvfb (`xorg-server-xvfb` on Arch, `xvfb` on Alpine/Debian families). From 1.1.97 x11vnc is not used. First use follows the existing download confirmation setting. These packages are not bundled into the APK.

The app reads Xvfb's XWD framebuffer and draws it on Android. It sends keys, pointer input and text clipboard to Xvfb over X11 itself. The clipboard covers both PRIMARY and CLIPBOARD and keeps answering while reads are suspended.

Characters that are not on the keyboard layout (text committed by an IME, for example) are typed through spare keycodes that are remapped for the moment. A keycode is remapped only 0.15 seconds after its last use, so long text with more than 15 such distinct characters pauses briefly after every 15. X server key repeat is turned off while the tab is open; Android repeats held keys, and closing the tab restores the setting.

Resolution is set by "GUI screen size" in Settings (1280×720 by default; you can also enter a width and height), divided by GUI magnification. With "Fit to phone", it is set from the starting viewport and GUI magnification, limited to 4096 per side and 8,388,608 pixels. Rotation and pane resizing scale the image without changing the desktop resolution. When visible, the app uses X11 change notifications to copy the affected area into a Bitmap, up to 60 updates per second. When notifications are unavailable, it reads the framebuffer up to 30 times per second. Hidden or stopped views suspend reads. Conventional GUI display and remote VNC/RDP sessions are also available.

## Android document selection from a command

```sh
file=$(z2-file pick 'text/*') || exit
cat "$file"
z2-file save "$HOME/result.txt" text/plain
z2-file --help
```

The default MIME type is `*/*` for `pick` and `application/octet-stream` for `save`. Picked files are copied under `$HOME/z2term-inbox/`, independent of the original. Remove imported copies when no longer needed. Cloud documents are available when their provider is registered with Android.

Document URIs are never presented as Linux file paths. `save` creates a new document through the system picker; Android handles filename collisions. Maximum 512 MiB, five minutes including selection and transfer, one outstanding picker. Cancellation and failure exit nonzero. The Android shell works without Linux installed. Run from the foreground terminal; Android's background activity restrictions still apply.

## Process selected text in another app

Register a command in **Command list → Snippets** and enable **Offer for selected text**. For example, `tr '[:lower:]' '[:upper:]'` uppercases letters. User macros and existing input forms are supported.

Select text in another app, choose **Process with z2term** in its selection menu, select your command, review the output, then choose **Replace selection**. The source app must support Android `ACTION_PROCESS_TEXT`. Read-only sources offer preview/copy but no replacement button.

The original text is supplied on **stdin**, never evaluated as shell code. **stdout** is the result, preserving trailing newlines and empty output. The limit is 60 seconds and 64 KiB each for input/output; NUL input is rejected. Forms use existing safe argument expansion. Failure/cancellation never replaces the original. Opening the activity executes nothing. Commands control their own network access and storage behavior.

## Validation scope

Desktop release/instrumentation APK builds and 73 related unit tests passed; lintDebug reported zero errors.

Desktop tests cover placement, binary transfer/cancellation/limits, CLI quoting and cleanup, literal selected text and empty output, XWD headers, and RFB input without image requests. A temporary real Xvfb/x11vnc desktop verified pixel colors, pointer movement, and absence of framebuffer requests.

The release APK was installed over the existing app with data retained. Startup and the selected-text processing screen were verified on Android. Six instrumentation tests passed in the separate debug package, covering document import, cancellation cleanup, snippet compatibility and existing sharing behavior.

In 0.8.643-alpha, 14 related instrumentation tests passed in the separate debug package. An in-memory GUI transport verified pane bounds on every drawn frame during focus changes across 12 orientation, split and keyboard combinations. Keyboard visibility retention and a touch long-press opening the layout dialog also passed.

Split operation with real desktop servers, physical external display connection/removal, complete document picker flows, replacement in another app, and Xvfb startup/performance on Android remain unverified.

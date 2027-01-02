# Changelog

Changes in each version, newest first.

**1.2.225 (versionCode 1398)** Long presses in key layouts now suit more kinds of layouts.

- Only the key you hold changes to its long-press characters. Turn on "Show long-press characters on all keys while holding" in the editor to change every key in that layout.
- A long press assigned to a key such as ESC, or to an app action, now shows what it will do.
- Set how long a hold takes with "Hold / repeat delay" in the editor. You can change several keys at once.
- Fixed flicks held in place not working on keys with "Commit on release" off, such as ⌫ and ESC.

**1.2.224 (versionCode 1397)** Moving your finger to another direction after a long press took effect dropped it back to the normal state. It now stays a long press until you lift your finger, and the character follows the direction.

**1.2.223 (versionCode 1396)** In key layouts with long presses, the keys show their long-press characters while a hold is active, and change back when you lift your finger.

You can also keep them shown. Assign the `hold_labels` action to any key in the key layout editor, and that key switches the display. Only the display changes; typing works the same.

**1.2.222 (versionCode 1395)** The key layout editor can assign more to one key: diagonal flicks in four directions, a long press, and a flick held in place. One key can hold up to 18 characters.

While you hold, the character shown changes, and it is entered when you lift your finger. This only works on keys that have such an assignment. Keys that already had `long` assigned did nothing outside the special key bar before; they work from this version on, and no longer repeat while held.

**1.2.221 (versionCode 1394)** A duplicated keyboard no longer looks different from the original. On the kana and number faces, key widths and heights, letter sizes, flick hint colors, the switch key color and the paste/emoji screen now match. On the letter and romaji faces, the bottom-row key widths now match.

Built-in faces changed with Edit match in the same way. Faces duplicated or edited in an earlier version have their key widths and letter sizes saved, so part of the old look stays. Duplicate the original face again, or use "Restore the built-in default" on an edited built-in face (neither keeps your own changes).

**1.2.220 (versionCode 1393)** GUI magnification now also works with the wide and custom GUI screen sizes. The slider is always shown right below "GUI screen size", along with the resulting size. It starts at 1.0×.

**1.2.219 (versionCode 1392)** The GUI screen size can also be entered as a width and height: 320 to 4096 each, up to 8,388,608 pixels in total.

**1.2.218 (versionCode 1391)** You can now choose the GUI screen size. In Settings, "GUI → GUI screen size" offers 1280×720, 1600×900, 1920×1080 and "Fit to phone".

The default is now the wide 1280×720. Choose "Fit to phone" to fill the visible area as before. The change applies to newly opened GUI tabs. With "Direct local GUI display" off (VNC), and for remote screens, nothing changes.

**1.2.217 (versionCode 1390)** The GUI screen updated only about once a second and felt very slow. This is fixed.

Since 1.2.117, redrawing just the changed part right away had not been working. Only the direct display (the default) was affected.

On an OS with X server 26 (such as Arch), apps made full screen inside the GUI did not fit the screen. This is fixed too.

**1.2.216 (versionCode 1389)** On Android installed on a PC (the experimental Intel/AMD build), Docker containers could not reach each other by name. This is fixed.

On every device, commands started at the same time from several network namespaces could run in the wrong namespace. This is fixed.

**1.2.215 (versionCode 1388)** On Android installed on a PC (the experimental Intel/AMD build), Podman (crun) containers never started and hung. This is fixed.

On every device, when crun fails to start a container, it now ends with an error instead of hanging.

**1.2.214 (versionCode 1387)** On z2k, programs waiting for a result with C++ `std::future` could occasionally wait forever. This is fixed.

When the result arrived just as the wait began, z2k erased the mark saying it was ready. This was the other reason gdb could occasionally hang.

**1.2.213 (versionCode 1386)** In Usage history, the details of an opened row are now framed, so you can see where that hour ends.

**1.2.212 (versionCode 1385)** On z2k, starting a program from gdb could occasionally hang. This is fixed.

It was more likely when the phone was busy.

**1.2.211 (versionCode 1384)** Usage history is easier to read.

- You can compare what used the CPU by percentage and bar length. A closed row also names the main users.
- Lines that were split, such as "sh" and "Finished commands started by sh", are now one. The part from commands run there is shown below it as "of which: commands run from here".
- Times read "13 min 30 sec" instead of "0:13:30", and the list is grouped by date.
- "Packets sent" is gone. Traffic is shown as an amount (MB).

`z2-usage` groups the same way, and its `tx` column (packets) is now `net` (traffic). Existing records still work.

**1.2.210 (versionCode 1383)** Japanese typed on an external keyboard now converts the way it does on a PC. Press Space and the text converts right where you are typing.

- The whole sentence is converted segment by segment, and the focused segment is highlighted.
- Space, Tab or ↓ picks the next candidate, ↑ or Shift+Tab the previous one, and ← → moves between segments. Shift+← → changes where a segment ends.
- Enter commits the whole sentence. Typing the next character also commits it and carries on. Esc or Backspace goes back to hiragana.
- F6 turns the segment into hiragana and F7 into katakana.
- Romaji that has not become kana yet is now shown inline too.

Conversion on the on-screen keyboard is unchanged.

**1.2.209 (versionCode 1382)** While typing Japanese on an external keyboard, Tab and the numeric keypad's Enter no longer put a blank-looking character into the text being composed. During conversion Tab moves to the next candidate and keypad Enter commits. When nothing is being composed, both go straight to the app.

**1.2.208 (versionCode 1381)** With the z2k engine, creating a child process and waiting for it to end (fork) is about 20% faster. A needless check when a child ends, and needless setup for children that end right away, are gone.

**1.2.207 (versionCode 1380)** On some Android versions no container (Podman, crun) would start, with "Failed to re-execute libcrun via memory file descriptor". This is fixed. It happened on an Android 15 virtual device. In the experimental Intel/AMD build, `useradd` inside a container no longer fails with "lock file already used".

With an external keyboard, keys could go nowhere right after switching between a terminal tab and a GUI tab, and Enter could switch tabs. In the GUI, touching the screen did not help. This is fixed.

**1.2.206 (versionCode 1379)** You can now build a version from source for Android on Intel and AMD processors, such as Android installed on a PC or a virtual device (experimental). Build it with `./gradlew assembleRelease -Pz2.abi=x86_64`. It uses only the z2k engine. The APK we distribute is still for arm64 phones and works as before.

**1.2.205 (versionCode 1378)** When the bundled Painter is opened in an ordinary phone browser, the row of colours at the bottom no longer goes off the screen.

**1.2.204 (versionCode 1377)** The Painter guide now mentions that a copy of its HTML also works in an ordinary browser on a PC or phone.

**1.2.203 (versionCode 1376)** The bundled Painter now works like the other sample macros. A copy installed with `z2-macro install painter` does not change when the app is updated. A notification tells you when there is a new version, and `z2-macro update` brings it in. If you installed it earlier, run `z2-macro update` once. Your works are kept. `painter.sh page` prints the file to use on a PC.

**1.2.202 (versionCode 1375)** In the bundled Painter, Save can now export the work to a file (`.z2paint`) too. It has two parts: "Save as an image" and "Save a file you can go on drawing". "Export to a file" under Works is still there.

**1.2.201 (versionCode 1374)** With "Prioritize SSH response with screen off" on, an SSH connection left open kept sending to the Wi-Fi router for as long as the screen was off and drained the battery. Sending now stops after 2 minutes without activity and resumes on the next activity. The connection stays open. The first few seconds after resuming may respond slowly.

**1.2.200 (versionCode 1373)** You can now look back at battery and CPU use by hour or by day, with "View usage history" in Settings › Battery and network or with `z2-usage`. It shows the battery drain, the CPU time z2term used, how long the CPU was kept awake, the traffic, and which processes used the CPU. Recording starts once this version is installed and keeps 90 days. The battery drain is for the whole phone.

**1.2.199 (versionCode 1372)** In the bundled Painter, the bar with Fold and Close now stays at the top when the menu is scrolled.

**1.2.198 (versionCode 1371)** In the bundled Painter, a stroke that goes onto the next tile now shows there while you draw, not only after you let go. This works for Pen, Erase, Line, Rect and Oval.

**1.2.197 (versionCode 1370)** Flicking ⌫ left (delete a word) or right (delete to the start of the line) on the built-in keyboard could freeze and delete nothing. This happened in text boxes of pages shown inside z2term itself, such as Painter.

**1.2.196 (versionCode 1369)** Pen and Erase in the bundled Painter have a "Blur" setting that makes their edges soft. With a stylus that reports pressure, pressing harder makes the line thicker. "Pressure" under Canvas in the menu sets how much (it appears once a stylus is used). Lines drawn with a finger or a mouse do not change.

**1.2.195 (versionCode 1368)** Fill in the bundled Painter no longer leaks through small breaks in a line. "Gap" sets how wide a break still counts as closed (6 px at first, 0 for the old behavior). The thin light rim left along the lines is filled too.

**1.2.194 (versionCode 1367)** The bundled Painter has tracing images and image layers. "Add a tracing image" under Canvas in the menu lays a picture faintly over your work to draw after. It is never part of the saved picture. Picking a color where nothing is drawn yet takes the color of the tracing image. "Add image" under Layers puts a picture on a new layer.

**1.2.193 (versionCode 1366)** Fill works again in the bundled Painter (it had stopped working in 1.2.192).

**1.2.192 (versionCode 1365)** When a picture in the bundled Painter is split into tiles, the tiles next to the one being drawn now show faintly around it. A line can start on them, to go on from what is there, and a color can be picked from them. Change how strong they are with "Next tiles" under Canvas in the menu; 0 hides them.

**1.2.191 (versionCode 1364)** The bundled Painter has a layout of its own in a browser on a PC. Tools stay on the left, and colours, sizes and the menu (layers and so on) on the right, clear of the picture. It looks the same as before on the phone.

**1.2.190 (versionCode 1363)** In the bundled Painter, "Fold" in the menu now hides everything but the title row; the contents used to stay.

**1.2.189 (versionCode 1362)** In the bundled Painter, zooming in and back out no longer leaves the picture off centre. Keyboard shortcuts work too (Ctrl+Z to undo, Ctrl+Shift+Z or Ctrl+Y to redo, P for the pen, E to erase and more). On a PC, dragging with the space bar held also moves the view.

**1.2.188 (versionCode 1361)** The bundled Painter can export a work with its layers to a file (`.z2paint`) and import it: "Export to a file" and "Import from a file" in the list of works. An imported work takes a free number and existing works stay as they are. Copy the Painter file to a PC and it also works there in a browser alone. The phone and the PC open the same work files, so you can carry on drawing on either (see "Using Painter on a PC" in the macro guide). Interactive HTML gained commands that read a file of up to 256 MiB in chunks.

**1.2.187 (versionCode 1360)** In the bundled Painter you can now replace the colors in the row of pen colors with your own. Press the color button to the left of the width slider, choose a color, press "Put in the color row", then tap the color to replace. The row is shared by all works and is still there the next time you open Painter. "Reset the color row" brings back the original colors. Black was added to the original row.

**1.2.186 (versionCode 1359)** Pressing New in the Routines list of action macros now starts a routine. Returning from the macro editor no longer switches from Routines to Macros or closes an open archive.

**1.2.185 (versionCode 1358)** The action macro list is now built from the same parts as automation rules and connections. Press Edit and each row shows Archive, ≡ and ✕. Dragging by ≡ moves as in the other tabs, and a macro taken off with ✕ can be brought back with Undo until you press Done. The usual rows no longer show ✕. A "Macros | Routines" switch at the top puts call-only routines in their own list. The ▸ beside macros and the "Unused routines" heading are gone, and each routine is listed once. Only the archive folds. Macros and `call` work as before.

**1.2.184 (versionCode 1357)** The action macro list in the command sheet now scrolls the same way as the Automation rules and AI tabs next to it. Stopping or reversing a moving list, and pulling down at the top to close, behave as in the other tabs (1.2.183 had made it hard to pull closed). While you reorder, swiping down does not close the sheet and Back works as Done, like Edit in the other tabs.

**1.2.183 (versionCode 1356)** Connections (SSH and others) and automation rules also have an Archive. Press Edit, then Archive to put one away or Restore to bring it back. An archived rule is off, and Restore returns it to the on/off state it had. Archived connections can still be opened, and resident tunnels keep running. Up to 256 action macros can be saved, instead of 64. In the action macro list, touching the list while it was still moving, to stop it or scroll back, could pull the whole sheet down instead of scrolling. Fixed.

**1.2.182 (versionCode 1355)** The action macro list has an Archive for macros you rarely use. Press Reorder, then Archive to put one away or Restore to bring it back. Tap the archive to open or close it; the macros inside still run. The bar that picks and runs a macro works the same way. Tiles, panels and calls from other macros keep working for archived macros. To reorder, grab ≡ and drag, as in the other command-sheet tabs, instead of pressing ↑ ↓.

**1.2.181 (versionCode 1354)** The guide list now describes Painter as "sample macro: draw pictures with your finger", so it is clear that it is a bundled sample. It works as before.

**1.2.180 (versionCode 1353)** When the app language differs from the phone's, the screen macro bar ("step 1/16" and so on), quick-settings tiles and ongoing notifications appeared in the phone's language. They now use the language chosen in the app.

**1.2.179 (versionCode 1352)** Running a screen macro with many steps no longer pushes earlier runs out of the history. The start and end of the latest 64 runs are now kept apart from the step and branch records. The editor's history lists each finished run once, and shows branch results only for the latest run.

**1.2.178 (versionCode 1351)** The bundled Painter now returns to its screen when it is already open, instead of adding a task each time. Deleting the work that is open no longer makes a blank one: the screen says "No work is open" until you start a new one or open one from the list (the same when there are no works at all). Layers now sit in a tab of the menu like the other settings, so you can move straight to another tab. Painter commands gained `{"kind":"open","work":2}`, which opens a work by its number, and `status` also returns the number of the open one as `work` (0 when none is). For interactive HTML, `z2-view --show ID` brings an open page back to the front. The history of screen macros now keeps the time from start to finish: the editor's history shows "Time taken", and the JSON of `z2-action history` and others has `elapsed_ms` in milliseconds. Time spent paused is included.

**1.2.177 (versionCode 1350)** Screen macros can now trace at 16×. Choose it in the editor, on the picker bar or on the stop bar, or write `dragspeed 16`. It beats 8× on long straight lines. Points are never packed closer together, so that shapes hold, and curves and tight back-and-forth run at about the same speed as 8×.

**1.2.176 (versionCode 1349)** Replacing the same macro several times within one second could delete its newest backup. Fixed. Backup names now end with a number after the date and time (e.g. `rss.sh.20261224-212510-001`).

**1.2.175 (versionCode 1348)** `z2-macro install <name>` and `z2-macro update` now bring installed macros up to the bundled ones. Copies you edited (`edited` / `differs`) are first backed up to `~/.z2term/macros/.backup/<name>.<date-time>`, then replaced, and the backup's location is printed. The newest 5 backups per macro are kept. `-f` is no longer needed (it still works the same way). Save a macro you change under another name and it is never replaced; `z2-macro hold <name>` keeps one under the same name untouched. Replacing a macro that is running does not break it; it gets the new content from its next start. An app update alone does not change your macros.

**1.2.174 (versionCode 1347)** You can now choose the keyboard font. "Keyboard font" under ⚙ Settings › Keyboard takes a bundled font or a font file you import (.ttf / .otf / .ttc), separately from the terminal font. It applies to every face of the in-app keyboard and the system keyboard, and to the special key bar. It starts at "System Monospace" (the phone's own font), which looks as before. On some phones, changing the system font also changes the key labels; pick another font here to keep them fixed.

**1.2.173 (versionCode 1346)** The bundled Painter can steady your lines and add text. Set the strength of Steady under Menu › Canvas (it starts at 0, which draws as before). For text, choose the Text tool and tap the picture. Pick the size, sans or serif, and bold; until you press Apply you can still move it with your finger, scale it and turn it. The zoom stays as it was when the keyboard appears for typing.

**1.2.172 (versionCode 1345)** Interactive HTML (Painter and others) now receives every position a finger passes within a screen frame, so lines drawn quickly are smooth instead of angular. As before, a page cannot leave data on the device.

**1.2.171 (versionCode 1344)** In the bar for choosing and running an action macro, the ▾ that opens the list now comes before the name, and long names are shown in full (the bar widens up to the width of the screen).

**1.2.170 (versionCode 1343)** In the bar for choosing and running an action macro, a long name no longer hides the ▾ that opens the list. Long names are now shortened in the middle, so the ▾ and the end of the name are always visible.

**1.2.169 (versionCode 1342)** The bundled Painter now has an English screen. It is Japanese when the app is in Japanese and English in every other language. Existing works open as before.

**1.2.168 (versionCode 1341)** Settings › Maintenance › Show a guide now has `painter` (draw pictures with your finger). A card opens the bundled Painter without installing anything. Another puts a ≡ button on the screen to open it at any time, and cleanup removes what was added.

**1.2.167 (versionCode 1340)** The bundled Painter can apply transform, colour and filters to several tiles at once. In the whole view (全体) they work on the whole picture, or only inside a selection, which may span tiles. One undo takes the change back everywhere. Selecting, moving, duplicating, flipping, mosaic, cropping and undo now also work in the whole view.

**1.2.166 (versionCode 1339)** The bundled Painter's settings became a menu (メニュー) with many more tools. Layers: 16 blend modes, clipping to the layer below, protecting transparent parts, locking, duplicating and renaming. Transform: scale, rotate, move and flip both ways. Colour: brightness, contrast, hue, saturation and more. Filters: blur, motion, sharpen, noise, mosaic, glow and line extraction. Canvas: rotate or mirror the view, change the size, crop to the selection. Save as PNG, JPEG or WebP at 25 to 200%. Transform, colour and filters show their result while you adjust them; 適用 (apply) keeps it. They work on the selection, or on the tile on screen when nothing is selected. Buttons beside the brush slider switch between width and opacity. Earlier drafts still open.

**1.2.165 (versionCode 1338)** The bundled Painter now keeps 30 works instead of 5. Earlier works stay as they are. The total size limit for drafts grows from 96 MiB to 512 MiB.

**1.2.164 (versionCode 1337)** The bundled Painter can fill the screen with the whole picture of a work split into tiles. The 全体 (whole) button switches to it; tap a tile to go back and draw there. Pinch to zoom and drag with one finger to move (this view is only for looking).

**1.2.163 (versionCode 1336)** The bundled Painter gains layers (up to 8, with visibility, order, opacity and merging), transparency, selections (box, freehand, or connected areas of a similar colour; invert, move, duplicate, flip), mosaic, stroke opacity and a fill tolerance. Hide the white paper to save a PNG with a transparent background. The selection, layer and settings menus float over the picture and can be moved or folded. Earlier drafts still open.

**1.2.162 (versionCode 1335)** Interactive HTML pages (such as Painter) now receive every finger position instead of one per frame, so fast strokes keep their corners. Sped-up drags in screen macros slow into each point and pause briefly on sharp corners.

**1.2.161 (versionCode 1334)** Opening the app after opening several interactive HTML pages (such as Painter) no longer adds app tasks with extra copies of the main screen.

**1.2.160 (versionCode 1333)** The bundled Painter gains a command for macros that sets the brush colour, width and tool, and its status now tells where the canvas is on screen, for screen macros that draw with the finger.

**1.2.159 (versionCode 1332)** The bundled Painter gains a command for macros that starts a new work (`{"kind":"new","width":1920,"height":1080}`), after saving the current one.

**1.2.158 (versionCode 1331)** The bundled Painter sample now draws one large picture tile by tile. Choose any picture size when creating it; it is split into screen-sized tiles (1080 × 1320 px). Pick the tile to draw with the tile button; strokes crossing an edge continue in the next tile. Save writes the whole picture as one PNG. Earlier drafts still open.

**1.2.157 (versionCode 1330)** Link handling in QR tools gains Choose app: pick an app from the list to open links of that scheme in it.

**1.2.156 (versionCode 1329)** `run-output` in screen macros can now produce up to 4096 steps instead of 64 (output is still limited to 64 KiB). Long outputs no longer need splitting into many runs, which paused at every switch. Hand-written macros keep the limit of 64.

**1.2.155 (versionCode 1328)** In screen macros, a line such as `dragspeed 4` changes the speed of Drag through points from there on (`dragspeed default` goes back). It works in `run-output` output too and is stronger than the multiplier changed on the stop bar.

**1.2.154 (versionCode 1327)** In screen macros, a macro called with `call` now uses its own drag speed (or its caller's when it has none). The multiplier changed on the stop bar replaces each macro's setting for that run only.

**1.2.153 (versionCode 1326)** In Painter, Save now shows tiles over the picture for the chosen scale; tap or drag across tiles to save that area as one PNG. The work button lists drafts as thumbnails. Drafts no longer save after every stroke; they save quietly once drawing pauses for 5 seconds (* marks unsaved changes).

**1.2.152 (versionCode 1325)** QR Open no longer carries a fixed list of currency and service names. Decide which link schemes open, and whether one goes to your own command instead of an app, under Link handling in QR tools or with `z2-qr link`. Forms without `//` that the list used to open, such as `geo:`, open once you register them. Either way it acts only when you press the button.

**1.2.151 (versionCode 1324)** A faster drag speed in screen macros now keeps the drawn shape. Points never come closer than one screen frame, speed comes from skipping points on nearly straight stretches, and the finger slows into each corner. Time with the finger held still, such as a long press, is not shortened.

**1.2.150 (versionCode 1323)** Closing an interactive HTML page (such as Painter) no longer leaves an unusable entry in Recents.

**1.2.149 (versionCode 1322)** Run the bundled Painter directly with `z2-macro run painter`. Confirm execution and use the work menu (作品) to start with a blank page or an image, or reopen a draft. Fixed blocked initial page loads in interactive HTML.

**1.2.148 (versionCode 1321)** Before playback, long-press ～ on the picker bar and tap the multiplier beside the jitter controls to save the drag speed for the selected macro.

**1.2.147 (versionCode 1320)** Interactive pages using chunked saves in `z2-view --interactive` can export files up to 256 MiB. Supported pages can keep five local drafts that survive cache clearing.

**1.2.146 (versionCode 1319)** Open trusted HTML with `z2-view --interactive`. Confirm before running scripts, use touch controls, exchange text with the terminal and choose files. JavaScript stays disabled in ordinary views.

**1.2.145 (versionCode 1318)** Choose 1×, 2×, 4× or 8× drag speed in a screen macro. Long-press ～ on the running bar to switch speeds during playback.

**1.2.144 (versionCode 1317)** The Tips in the settings are now sorted into six groups (toolbar, tabs, split and broadcast, built-in keyboard, action macros and edge panel, terminal and commands), with one "gesture → result" line each. Added double-tapping 🔅 (brightness), ⚪ (terminal log settings) and ⌨ (hide or show), and long-pressing "New tab" in the group editor.

**1.2.143 (versionCode 1316)** The Tips in the settings now cover long-pressing the action macro bar: the name opens the list and run history, and ～ opens the strength of human-like input. The tip about three-finger scrolling in the GUI is gone, since GUI finger gestures can now be changed in the settings.

**1.2.142 (versionCode 1315)** When an action macro stops partway, a notification now tells you why and where: a reason such as "Variable x has no value", the line it stopped at (`Line 8: tap px $x 10`) and the pass of the loop. It appears for failures, time-outs, and stops caused by the screen turning off, rotating and the like, but not when you stop the macro yourself. Tap it to open the run history. "Notify when a macro stops partway" in the screen actions tab turns it off. Common reasons in the run history are shown in the app language too.

**1.2.141 (versionCode 1314)** `var` conditions in action macros now also take `>=`, `<=` and `!=`. A calculation on the right side may be written with `calc` in front, as in `var foo>calc $bar - 40`; with `=`, that makes it a calculation even without a `$NAME`. `var x==5` used to compare with the text "=5" and never match, so it is now refused when you save.

**1.2.140 (versionCode 1313)** The right side of a condition in action macros can now be a calculation, as in `if var foo>$bar - 40` or `repeat until var foo>$hoge / 2`. It takes the same four operations and parentheses as `calc`. With `=`, only an expression that contains a `$NAME` is worked out; text such as `2026-12-22` is still compared as text.

**1.2.139 (versionCode 1312)** Added `calc NAME = EXPRESSION` to action macros. It works out addition, subtraction, multiplication, division and parentheses and stores the result in a variable. Expressions take numbers (decimals too) and `$NAME`. It counts in exact decimals (0.1 + 0.2 is 0.3), and division and the result are rounded to 6 decimal places. Division by 0 and the like stops the macro at that step.

**1.2.138 (versionCode 1311)** In action macros, a `drag` that draws a shape with many close points turned jagged with human-like input on. Each drag point was moved its own random way, so neighbouring points swung opposite ways. The offset now changes gradually along the way, and nearby points move the same way: the line stays smooth and drifts out and back a little, like a hand. Points far apart, such as the cells of a board, still move almost independently.

**1.2.137 (versionCode 1310)** Action macros can now take numbers such as tap positions, waits and repeat counts from variables. Write `$NAME`, as in `tap px $x 2227`, and the variable's value when the step runs goes there. Together with `add x -172` this taps a row of buttons one after another. Also added `repeat $COUNT`, `add NAME $OTHER` (adds another variable's value), the condition `var NAME<$OTHER` (compares two variables) and `type-var NAME` (types a variable's value into the input field). A name that was never set or a value that is not a number stops the macro at that step. `$` in `type` text and shell text stays as it is. Note that the condition `var NAME=$OTHER`, which used to compare with the text `$OTHER`, now compares with the other variable's value.

**1.2.136 (versionCode 1309)** "Display size" now also applies to the edge panel settings (the panel itself is still sized in its own settings). Also fixed controls that could not be tapped at a larger size. In a connection's "Services over this SSH", the fourth choice (VNC) was squeezed to nothing; the choices now wrap to the next line when they do not fit (the same for the other choices, such as the sign-in method). In the automation rules header, "+ New" was pushed off the screen; the count now sits under the title and the buttons take their room first. The tool tabs at the top and the "Rules / Screen actions / AI" tabs under Automation now give each tab room for its name first and share out the rest, so names no longer break mid-word or get cut with "…" as easily.

**1.2.135 (versionCode 1308)** Added "Display size" (Small, Medium, Large) right under Language in ⚙ Settings › Display. It makes the app screens' text, buttons and spacing smaller or larger together. Medium is the size used so far and the default. The terminal text and the keyboard stay as they are, since each has its own size setting. The edge panel, tab pop-ups and home-screen widgets do not change either.

**1.2.134 (versionCode 1307)** Fixed the tabs at the top of the edge panel settings (Layout, Panel, Gestures, Manage) breaking a long name in the middle of the word, such as Russian "Управление". The tabs are no longer four equal quarters; each gets room for its name.

**1.2.133 (versionCode 1306)** Fixed the edge panel's Layout page in languages with long button labels (such as Russian): the item names in the list disappeared and each item stretched to several screens tall. When the buttons do not fit beside the name, they now go on a line under it.

**1.2.132 (versionCode 1305)** Fixed `z2-rec` saving the video at half the screen size (such as 540×1200) on some phones. They state the sizes they support in landscape only, so a portrait screen was taken as unsupported and scaled down. It now tries the full size first and scales down only if the phone refuses.

**1.2.131 (versionCode 1304)** New `z2-rec` command records the screen. `z2-rec start` begins, and `z2-rec stop` saves an MP4 in `Movies/z2term` and prints its path. `-a internal` adds the phone's own sound, `-a mic` the microphone, and `-t SECONDS` stops by itself. `stop -o FILE` moves the video where you want it. Android asks for permission every time you start (an app cannot skip this). A notification stays up while recording, and you can stop from there too.

**1.2.127 (versionCode 1300)** With z2k, fixed the cause of containers (Docker and others) taking more than 10 seconds to start since runc 1.6.1. During setup the new runc applies `chroot` to a single thread. Once such a thread had existed, z2k asked the kernel which thread it was on for every entry of the mount list, each time it translated a path. It no longer asks when the answer is already known.

**1.2.126 (versionCode 1299)** With z2k, since 1.2.124 Podman and Docker commands sometimes crashed with “Segmentation fault” or a Go “fatal error”. The working memory z2k uses while handling a syscall on a program's behalf became too small after a change in 1.2.124, and it overwrote the program's memory next to it. That working memory is now used as it was in 1.2.123 and is twice as large, with a guard at its end so that running out can no longer damage other memory.

**1.2.125 (versionCode 1298)** With z2k, Podman containers on Arch (default runtime crun) still failed to start in 1.2.124, with errors such as “fchdir `proc/asound`: Permission denied”. crun 1.32 briefly enters the `/proc` places it makes read-only or hides inside the container, to check them. Android does not let apps enter them, but the real root can, so under z2k entering now succeeds and setup continues (reading inside is still refused as before).

**1.2.124 (versionCode 1297)** With z2k, Podman containers on Arch (default runtime crun) all failed with “mkdir `/dev`: No such file or directory”. During setup, crun 1.32 briefly enters another place with `chroot` and then returns. z2k's `chroot` dropped the mounts outside the new root (such as the container's contents), so they stayed hidden after returning. Like the real one, `chroot` now only hides what is outside, and everything is visible again after returning.

**1.2.123 (versionCode 1296)** With z2k, containers with a terminal (`docker run -t` / `-it`) failed with “reopen ptmx to get new pty pair: … Permission denied”. runc opens the terminal entry `/dev/pts/ptmx` as a path only and then reopens it for reading and writing. Android does not let apps read or write `/dev/pts/ptmx`, so the reopen now opens `/dev/ptmx`, which works the same.

**1.2.122 (versionCode 1295)** With z2k, Docker and other containers failed to start after runc moved to 1.6.1 (“error mounting "devpts" … chroot: permission denied”). The new runc reopens the mounted `/dev/pts` through `chroot`. z2k checked a `chroot` target by opening it for reading, which Android refuses for `/dev/pts`; it now checks only that the target is a directory you can enter, as the kernel does.

**1.2.121 (versionCode 1294)** The GUI check after an update could give wrong results when several OSes ran it at the same time, because the checks interfered with each other. Checks now run one at a time across all OSes.

**1.2.120 (versionCode 1293)** The GUI check after an update could wrongly report that the GUI does not connect when two OSes were updated one after another. Its temporary display number collided with the other OS; it now retries with the next number.

**1.2.119 (versionCode 1292)** When a Linux package update changes the X server or other GUI parts, z2term now checks in the background that the GUI still connects and notifies you with the reason if it does not, so you no longer find out only when a GUI tab fails. It works with pacman, apt and apk. Run `z2gui selftest` to check by hand.

**1.2.118 (versionCode 1291)** On Arch, installing the GUI stack, GUI audio, adb, the scanner tools or dropbear automatically now updates the whole OS as well. Before, only the installed packages became current, and they could break against older libraries (a partial upgrade, which Arch does not support). The X server and other installed parts are no longer reinstalled each time.

**1.2.117 (versionCode 1290)** GUI tabs could not connect to the X server and showed nothing. Arch moved to X server 26, which refuses clients whose byte order differs from the server's by default (the log said “X11 setup rejected”). The app now speaks the phone's byte order, and a refused connection logs the X server's reason.

**1.2.116 (versionCode 1289)** A resident server that keeps failing to start is no longer restarted every 3 seconds forever. The wait doubles from 3 seconds up to 5 minutes and resets once the server runs for a minute. If it never lasts a minute for an hour, z2term stops it and notifies you; resume it from the notification or its toggle. New `z2compat enable` reads the start command from a systemd service file (such as `/usr/lib/systemd/system/NAME.service`), registers it as a resident server and starts it. `z2compat enable NAME COMMAND...` takes the command directly, and `z2compat disable NAME` stops and removes it.

**1.2.115 (versionCode 1288)** Shells opened through the built-in SSH server now search `/usr/local/bin` before `/usr/bin`. Before, they skipped the `yay` launcher z2term installs and ran yay itself, so `yay -S` over SSH from a PC failed to fetch the PKGBUILD with “System has not been booted with systemd”. Tabs already worked.

**1.2.114 (versionCode 1287)** `yay` on Arch can now build AUR packages without the regular user alarm. It uses another regular user if one exists. Otherwise, the first run creates z2aur, an account without login used only for builds.

**1.2.113 (versionCode 1286)** AUR packages whose sources carry PGP signatures no longer fail signature checks when built with `yay` on Arch. Keys were imported for one user and checked as another. Builds now also use alarm's home directory instead of a temporary one.

**1.2.112 (versionCode 1285)** Installing AUR packages with `yay` on Arch no longer always fails with “Running makepkg as root is not allowed”. A bug in yay 13.1 dropped the request to build as the regular user alarm. A bare `yay` (full update) works the same way.

**1.2.111 (versionCode 1284)** z2k now hides startup messages when it launches Box64 automatically. Your log and banner settings still take precedence.

**1.2.110 (versionCode 1283)** z2k now prefers an installed copy of Box64 for x86_64 programs and uses QEMU when Box64 is absent.

**1.2.109 (versionCode 1282)** z2k now runs programs built for another CPU (such as x86_64) automatically through the user-mode QEMU installed in the Linux OS (`qemu-x86_64` and so on). Without QEMU the shell now gets "exec format error"; before, the start looked successful and then ended with z2k's "cannot load" message.

**1.2.108 (versionCode 1281)** Fixed z2k on Alpine reporting "Failed to set xattrs" when installing packages with file capabilities (such as gstreamer-ptp-helper), which made every later apk operation end in failure.

**1.2.107 (versionCode 1280)** Check Linux service and D-Bus availability, manage foreground commands and preview package installation across distros. Added experimental per-command ownership tracking in z2k.

**1.2.106 (versionCode 1279)** Fixed two causes of early exits in Electron apps on z2k involving read-only process information and PCI device detection.

**1.2.105 (versionCode 1278)** Arch can fetch AUR recipes without systemd. You can check for ARM64 or source alternatives before building.

**1.2.104 (versionCode 1277)** Reworded the "Prioritize SSH response with screen off" setting to state that battery use rises only while connected to the built-in SSH server and stays the same without a connection.

**1.2.103 (versionCode 1276)** SSH priority now sends frequent Wi-Fi router probes during screen-off connections to the built-in server to reduce input lag. This uses more battery. Use `z2-screen wake` to wake the display without unlocking.

**1.2.102 (versionCode 1275)** Reverted the 1.2.101 change that left the green freeform outline only on the strip at the top of the window. Instead, for windows with a shadow margin such as dialogs, the margin is measured and the outline is placed to match.

**1.2.101 (versionCode 1274)** Fixed the green freeform outline shifting up and to the left when a dialog (such as an account switcher) opens. The whole outline is now drawn on the caption bar Android places on top of the window, so menus and dialogs no longer move it.

**1.2.100 (versionCode 1273)** When a freeform window switches screens with a slide from the side, the green outline could stay shifted slightly to the left. The window to outline is now checked again after the animation ends.

**1.2.99 (versionCode 1272)** The log button (⚪ / 🔴) on each pane title in a group (left of the expand button) is now always shown; before, it appeared only after pressing the toolbar ⚪. Pressing it starts recording that tab alone, pressing again pauses, and pressing once more resumes into the same file. The toolbar ⚪ still starts or stops the whole group at once.

**1.2.98 (versionCode 1271)** Fixed the green freeform outline moving to a menu opened in the window (1.2.94 did not fix it). Android drops the main window from its list while a menu is open, so a smaller window inside the main one is now treated as a menu and the outline stays on the main window.

**1.2.97 (versionCode 1270)** Added Log list to the ⚪ double-tap sheet. It is a separate page listing the readable logs (`.txt` and so on) newest first, each with Open in terminal (a new tab shows the log without the timestamps at the start of each line), Copy path and Delete. Files being recorded cannot be deleted. The replay recording list also gained Copy path.

**1.2.96 (versionCode 1269)** The green freeform outline now reaches around the caption bar at the top of the window (the strip with the close button). Android draws that bar over the window, so it used to hide the top of the outline.

**1.2.95 (versionCode 1268)** To find out why the green outline does not reach the caption bar of freeform windows, the app log now records the windows on screen when an outline is attached. Nothing visible changes.

**1.2.94 (versionCode 1267)** Fixed the green freeform outline moving to an app's menu or other small window. When an app has several windows, the outline goes on the largest one. A window that cannot take the outline is no longer retried on every window change.

**1.2.93 (versionCode 1266)** Rounded the green outline so it follows the corners of freeform windows.

**1.2.92 (versionCode 1265)** Freeform outlines now use window-local measurements to account for scaled windows. Repeated updates during movement and resizing are grouped.

**1.2.91 (versionCode 1264)** Play in the ⚪ list now streams recordings directly to reduce overhead for frequent full-screen updates. New recordings preserve font size changes. Older recordings use the recorded grid to estimate the font size.

**1.2.90 (versionCode 1263)** Freeform window outlines are now on by default. If you turned them off, they stay off.

**1.2.89 (versionCode 1262)** Added options to prioritize SSH responsiveness with the screen off and outline freeform windows in green. Both default to off. Outlines require Android 14 or later and Accessibility.

**1.2.88 (versionCode 1261)** Recording exports (MP4 / GIF) no longer leave an "Open" notification when done; it stayed in the shade until tapped and got in the way. The progress notification goes away when the export finishes. Open the result from the list on the ⚪ double-tap sheet. A failure is still shown, but that notification goes away after 10 seconds. Nothing is left in the shade.

**1.2.87 (versionCode 1260)** The replay recording list on the ⚪ double-tap sheet now has Delete. Choose which of the recording (`.cast`) and the MP4 / GIF exported from it to delete. Files still being recorded or exported cannot be chosen. The text log (`.txt`) is kept. Buttons that do not fit wrap onto the next line.

**1.2.86 (versionCode 1259)** Recording exports (MP4 / GIF) fitted into a length no longer come out slightly shorter (4.97 s when fitting into 5 s, for example). The end is now counted from the time of the last event, not from the start of the last frame slot.

**1.2.85 (versionCode 1258)** Replay recordings (`.cast`) now include the screen as it was when recording started. Starting during a full-screen app made playback and exports begin with an empty screen and only a few changed characters. Dry runs do not count that starting screen as log content. The recording list on the ⚪ double-tap sheet also has Play, which opens a new tab and plays the recording there.

**1.2.84 (versionCode 1257)** GIF exports no longer come out slightly shorter than asked (4.93 s when fitting into 5 s, for example); the rounding of each frame's length was adding up.

**1.2.83 (versionCode 1256)** Recording exports (MP4 / GIF) no longer come out narrower than requested (576 for 640, 1216 for 1280). They are now exactly the requested width, with the largest text that fits.

**1.2.82 (versionCode 1255)** Recording exports (MP4 / GIF) can now be fitted into a given length. With `--fit 10`, or "Fit into" in the Export dialog on the ⚪ sheet, everything is sped up by one factor to exactly that length. Exports that are already shorter stay as they are. It works together with the range (start, end) and frame settings.

**1.2.81 (versionCode 1254)** With a group open in the command list, the group colour now goes on the command names instead of the commands (1.2.79 coloured the commands). Recording exports no longer come out slightly wider than requested (656 for 640, for example), and MP4 videos are no longer one second too long at the end.

**1.2.80 (versionCode 1253)** Fixed 1.2.75's "rows that keep moving are not logged" treating the top row of a log pane scrolling in the middle of the screen as moving, which dropped one real log line. Found by replaying a full-screen demo recording with the dry run.

**1.2.79 (versionCode 1252)** The command list now gives each group its own colour. Under "All" the group names use their group's colour, and with a group open its commands are shown in that colour. Eight colours are assigned in the order of the groups.

**1.2.78 (versionCode 1251)** Replay recordings can now also be exported as GIF, and the size, frame count and range can be chosen. Use `z2-session replay <file>.cast --gif`, or Export on a row of the list on the ⚪ double-tap sheet, which opens a small dialog for the format (MP4 / GIF), width, frames per second, and start and end (seconds). Changing the width keeps the aspect ratio; fewer frames make a smaller file. Defaults are 1280 wide at 30 frames per second for MP4 and 640 wide at 10 for GIF. Format, width and frames are remembered. On the command line: `--width`, `--fps`, `--from`, `--to`. GIF is also made inside z2term with no outside components.

**1.2.77 (versionCode 1250)** A replay recording (.cast) can now be turned into an MP4 video, with `z2-session replay <file>.cast --mp4` or MP4 in the "Make an MP4 from a replay recording" list on the ⚪ double-tap sheet. It uses the current tab's font and colors, fits 1280 wide, and cuts long pauses to 2 seconds. Conversion runs in the background with progress in a notification; when done, Open in the notification or the list plays it in a video app. The MP4 goes next to the log with the recording's name. Only Android's built-in video encoder is used, no outside components.

**1.2.76 (versionCode 1249)** A replay recording (.cast) can now be played in a tab as it was recorded (`z2-session replay <file>.cast`). `--speed 2` doubles the speed, `--speed 0.5` slows it down, and Ctrl+C stops (the screen is restored). Long pauses are cut to 2 seconds (`--max-wait` changes this). If the tab size differs from the recording, screens drawn by position may break, so it asks before playing. No outside components are used.

**1.2.75 (versionCode 1248)** Full-screen animation (rain drawn by coordinates, spinners and the like) no longer ends up in the terminal log (⚪). When the screen is written just before a full clear or when recording stops, rows that kept being rewritten in place are left out. Rows that scroll away and rows such as a clock that changes once a second stay. Before, recording a full-screen demo left 12 rows of rain from the moment before it switched. Checked by replaying the same recording with the 1.2.72 dry run.

**1.2.74 (versionCode 1247)** When the AI bar opens to show the confirmation choices (bar not folded, or "Open it for that moment"), the confirmation notification is now silent, with no sound or banner, since the bar and a banner both popped up in front of you. It stays in the shade, so you can still answer there. With the bar off or staying folded (mark only / nothing), it appears as a banner as before.

**1.2.73 (versionCode 1246)** Fixed confirmations and folding on the AI bar. Dismissing the confirmation notification no longer counts as Deny while the bar shows the same confirmation; it waits for your answer on the bar (pulling down the shade could deny it). A bar opened by an AI question can now be folded by tapping its text ("?" before the name while the question is pending; before, it stayed open and could not be folded).

**1.2.72 (versionCode 1245)** Output that the terminal log (⚪) records badly can now be replayed as many times as needed to check it (a log dry run). With "Also keep a replay recording" on in the ⚪ settings, the output is also written, with its timing and screen-size changes, to a `.cast` next to the log (asciicast v2, the format common for terminal recordings, so other players open it too; keys you type are not recorded). `z2-session log dryrun <file>.cast` replays it in a hidden screen and writes what the log would contain to `<file>.dryrun.txt`, showing the lines that changed when there is an earlier result. It is for checking what changes when the recording logic is fixed, with the same material.

**1.2.71 (versionCode 1244)** The AI bar can now be folded when it is in the way. Tap its text to fold it, and again to open it. A folded bar is the size it was up to 1.2.69 (AI operation, the app name, ‖ and ■) and stays folded for the next task. What happens when the AI asks a question, or a confirmation before send, delete and the like arrives, while it is folded is chosen on the AI screen: Open it for that moment (default), Stay folded and show a mark, or Stay folded and show nothing (confirm in the notification).

**1.2.70 (versionCode 1243)** While an AI operates other apps, you can now follow and answer it on the bar. The bar's second line shows what the AI is doing (for example "Tap 'Next' in Vivaldi") and a short line from the AI (`z2-ui tell`). When the AI asks a multiple-choice question such as "Which tab should I close?" (`z2-ui ask`), tap a choice under the bar; the AI waits until you answer. An answer that is not among the choices can be written with the notification's "Send instruction". The confirmation before send, delete and the like can also be answered with Allow / Deny under the bar, besides the notification. Also fixed: allowing a confirmation from the notification shade left the shade open, so the operation stopped and nothing was pressed.

**1.2.69 (versionCode 1242)** An AI can now run saved screen-action macros (`z2-ui run NAME`). It does not think between steps, so a known routine runs at phone speed. Before starting, the whole macro is checked: it does not run unless every app it touches is set to No approval, and if it presses buttons such as send, buy or delete, you are asked once first. For macros with steps that cannot be checked by button name, such as presses by coordinates, the AI operation screen lets you choose Ask every time, Run without asking or Do not run (Ask every time by default). The notification's Stop and the ■ on the bar stop the macro too.

**1.2.68 (versionCode 1241)** The confirmation before irreversible operations covers more cases. A bare confirmation button such as OK, Yes or Confirm, as in "Delete this message?" then OK, is now asked every time when its screen or dialog mentions send, buy, delete and the like. Taps by coordinates are checked by the name of the button or link at that point. Screens without elements, such as games, cannot be checked.

**1.2.67 (versionCode 1240)** AI app control now asks you through a notification every time before pressing a button named like send, post, buy, pay, order or delete, even for apps set to No approval and while "Allow for N min" is active. Sending a notification reply is asked the same way. A mistaken press there cannot be undone. Turn it off with "Always ask before buttons that cannot be undone" on the AI operation screen (on by default). Taps by coordinates have no button name and are not checked.

**1.2.66 (versionCode 1239)** AI app control makes mistaken presses noticeable. Operation replies now include what was actually pressed (the button's name and so on). The AI guide now tells the AI to address anything that cannot be undone, such as send, buy or delete, by name rather than by number, and to keep notes of what it learned in an app the first time. Also fixed: operating with an old number after the screen changed could return an internal error instead of "the screen changed; look again".

**1.2.65 (versionCode 1238)** AI app control is faster. An AI can now hand `seq` conditions such as "tap this if it is shown" (`if` / `unless`) and "repeat until this appears" (`--repeat` / `--until`), and the phone reacts in about 0.1 s instead of waiting seconds for the AI to think between steps. Watching for one second whether the screen changed after an element operation now happens only on request (`--watch`), so operations that change nothing no longer wait that second. `wait` and `wait-change` now check every 0.1 s instead of 0.25 s.

**1.2.64 (versionCode 1237)** ⚙ Settings has a new "Battery and network" group that gathers settings affecting the whole app. Low-power mode and the data limit moved here from Command list › Servers, and background process protection from "Permissions, lock and notifications". The 🔒 background keep-alive and 🔅 screen-on lock switches are always here too, whether or not their toolbar buttons are hidden. The display language (Language) moved from the end of "Keyboard, input" to the top of the "Display" group, and the "/ Language" marker now sits in "Display / Language". All values are kept.

**1.2.63 (versionCode 1236)** Words in a user dictionary can now be changed or deleted one at a time. In ⚙ Settings, press "Words" on a user dictionary to list its words; tap a word to fix its reading or spelling and save, or to delete just that word. Other words and other dictionaries stay as they are. Until now the only way to fix a registered word was to delete the whole dictionary. Words in imported dictionary files can be edited too.

**1.2.62 (versionCode 1235)** The built-in keyboard faces (kana, romaji, letters, simple letters, numbers) can now be edited in place, without duplicating them first. Press Edit in the face list under ⚙ Settings › Keyboard & input. An edited face is marked "(edited)", and "Restore the built-in default" in the editor brings back the layout that comes with the app. Duplicate is still there for keeping the same face twice.

**1.2.61 (versionCode 1234)** You can now tell when an AI has finished operating other apps. When done, the AI calls `z2-ui done` (MCP: `done`), which removes the bar and the ongoing notification at once and brings z2term back to the front (`--stay` keeps the current app). Until now they stayed for 2 minutes after the last move. Also fixed: pressing ■ on the bar after a task had finished made the first move of the next task fail as "ended". ■ now only applies to the current task.

**1.2.60 (versionCode 1233)** When recording (⚪) a screen that scrolls only its lower part (decorations above, a log pane below), a run of empty lines no longer appears where the pane starts scrolling.

**1.2.59 (versionCode 1232)** Text written on a line after erasing it could be treated as continuing onto the next line. When a line that had wrapped was erased and written again, copying, URL detection and the terminal recording (⚪) joined two lines into one. It showed up mostly on narrow screens where long lines wrap.

**1.2.58 (versionCode 1231)** The terminal recording (⚪) no longer repeats the same lines for apps that redraw the bottom of the screen or the whole screen. The readable form no longer rebuilds lines from the raw output; it writes each line once it scrolls off the screen, plus what is on screen when you stop. Indicators and input boxes that are being redrawn are not kept, and a screen that is cleared and printed again appears only once. In exchange, a line reaches the file only when it leaves the screen (or when you stop). With "Record full-screen views too" on, editors and similar screens are now written once, when you leave them. The raw log is unchanged.

**1.2.57 (versionCode 1230)** The terminal recording (⚪) can now be driven from a command: `z2-session log on [tab]` starts it, `z2-session log off [tab]` stops it, and `z2-session log status [tab]` prints the state and where the file is. The settings of the ⚪ double-tap sheet can be changed with options such as `--raw off` or `--timestamp on` (`z2-session log set` changes the settings only). Handy for macros that record automatically.

**1.2.56 (versionCode 1229)** Removed the freeform window frame added in 1.2.53. It is drawn separately from the window, so it always trailed behind when you moved or resized the window. The "Frame freeform windows" switch under ⚙ Settings › Edge panel is gone too. The frame around the icons of put-away apps stays as it was.

**1.2.55 (versionCode 1228)** The freeform window frame now keeps up much better when you move or resize the window; it used to trail by about a quarter of a second. The frame is drawn separately from the window, so it can still trail slightly when you move quickly.

**1.2.53 (versionCode 1226)** The window of an app opened in a freeform window now has a green outline, so it no longer blends into what is behind it. While you move the window, the frame follows a moment later. Only windows opened from the edge panel or with `z2-intent --window freeform` are framed. ⚙ Settings › Edge panel gains "Frame freeform windows" and "Frame the icons of put-away apps", so either frame can be turned off (both on by default). The window frame works even with "Float apps put away from a freeform window" turned off.

**1.2.52 (versionCode 1225)** Key labels can now be resized. "Key label size" (50–150%) under ⚙ Settings › Keyboard changes every key, and "Label size" (50–200%) under "Appearance and feel" in the key layout editor changes only the selected keys. On phones with a large display size, some labels wrapped onto two lines and were cut off. The size for every key applies to all faces of the in-app keyboard and the system keyboard.

**1.2.51 (versionCode 1224)** The keyboard size sliders from a triple-tap on ⌨ now always appear at the top of the screen. Before, narrowing the keyboard until it floated moved the sliders from the bottom to the top at that moment, and your finger lost them.

**1.2.50 (versionCode 1223)** The icon that floats when you put a freeform window away with "−" now sits in a frame with a green outline, so it no longer blends into the background.

**1.2.49 (versionCode 1222)** When a copied password or one-time code is cleared automatically, you can now tell that it was cleared. When a 🔒 copy is removed from the clipboard after 30 seconds, z2term says "Copied text cleared from the clipboard". `z2-clip set ""` now clears the clipboard instead of copying an empty text; that empty copy is why Android said "Copied" when the one-time code macros (`otp-clip` / `otp-sms`) cleared a code.

**1.2.48 (versionCode 1221)** Inside a container running under the z2k engine, the crash record (`Z2K_CRASHLOG`) and the trace (`Z2K_TRACE`) left nothing when they named a file that did not exist yet. This is fixed; you no longer need to create an empty file first (its folder must exist). Naming a file that came with the image used to write to the image itself instead of the container; this is fixed too.

**1.2.47 (versionCode 1220)** Added `z2-key lock`, which turns the screen off and locks the phone; `z2adb wifi on|off` / `z2adb usb on|off`, which switch Wireless debugging and USB debugging; and `z2-dev`, which switches developer options (keep the screen on while charging, animation speed, the child process limit, freeform windows). `z2-key lock` uses the accessibility service (z2term Android actions) and also works as `key lock` in action macros; running programs continue while the screen is off. Switching debugging and `z2-dev` need a permission given once through adb (run the command to see how).

**1.2.46 (versionCode 1219)** A virtual machine saved with `z2-vm suspend` stayed stopped after `z2-vm start`, although z2-vm said it had resumed. This is fixed. Trying to save one while a shared folder was mounted inside used to leave it stopped for up to 30 minutes; z2-vm now says why at once, explains how to unmount, and keeps it running. The handbook now explains which Debian cloud kernels support shared folders and the TPM.

**1.2.45 (versionCode 1218)** On devices with 16 KB pages (some devices with Android 15 or later), a small program built for 4 KB pages could crash right after starting under the z2k engine. This is fixed. Nothing changes on devices with 4 KB pages.

**1.2.44 (versionCode 1217)** If the number of rows shrank while a full-screen program (an editor, a pager, a terminal multiplexer and so on) was in use, z2term could crash when you quit or detached and the original screen came back. The cursor was being put back at its position from before the screen shrank. Even without a crash, the screen could stop scrolling afterwards, and lines of the original screen could vanish without reaching the scrollback. These are fixed too.

**1.2.43 (versionCode 1216)** A tab could show "process exited exitCode=-1" and stop displaying output while the program inside was still running. This is fixed. It happened with apps that clear the scrollback and reprint the screen, when the number of rows shrank (opening the keyboard, for example), grew again, and output continued. If any other error occurs while output is being applied to the screen, the tab now keeps reading and the error is recorded in `~/.z2term/terminal-errors.log` (text shown in the terminal is not written there).

**1.2.42 (versionCode 1215)** Areas with a coloured background showed a faint outline around every cell. This is fixed, including for selections, search highlights and the background of text being composed. The look of the text, the cell size and the number of columns and rows are unchanged.

**1.2.41 (versionCode 1214)** After z2term was opened in a freeform window and returned to full screen, the old window size and down-scale could stay behind. While they did, using two or more fingers in the GUI put the second and later fingers in the wrong place (on phones with scaled freeform windows), until z2term was restarted.

**1.2.40 (versionCode 1213)** The settings added in 1.2.13–1.2.16 (Japanese conversion dictionary, line width without wrapping, copying text broken to fit the screen, GUI scrolling) appeared in English in languages other than Japanese and English; they are now translated into the 12 other languages. Behaviour is the same as 1.2.39.

**1.2.39 (versionCode 1212)** In an OS installed with 1.2.35 or earlier, a regular user under root chroot could not start a shell or run commands. This is now corrected automatically: the first time you open that OS under chroot after updating, z2term opens up the overly strict permissions in `/usr`, `/etc` and so on, once. There is no need to reinstall the OS. Password and key files and the contents of home folders are not changed. A regular user can now also write to `/tmp`, and a new tab no longer occasionally opens under z2root when chroot is the selected engine.

**1.2.38 (versionCode 1211)** Files z2term writes into an OS (`/etc/bash.bashrc`, `/etc/zsh/zshrc`, the font settings and so on) were readable only by their owner, so a regular user under root chroot got errors. This is also corrected in an OS you already installed, the next time you open a terminal.

**1.2.37 (versionCode 1210)** z2term could occasionally crash while the edge panels were being taken down (when restoring a backup or turning the panels off, for example), because an edge handle can be drawn once more just after it is removed. A crash while restoring a backup also left the restore unfinished.

**1.2.36 (versionCode 1209)** The umask inside the terminal is now 0022, the usual Linux value. It used to inherit 0077 from the Android app, so every file and folder you created was private to its owner (600 / 700). Installing an OS now also applies the permissions its files were shipped with (`/usr/bin` and others used to end up as 700); write access for everyone is never given. Permissions of files in an OS you already installed are not changed. The new umask applies to newly opened tabs.

**1.2.35 (versionCode 1208)** When a backup includes SSH passwords and keys, the suggested file name is now `z2term-backup-secrets-<date>.zip`. It used to be the same as for a backup without them, so the two could not be told apart by name. Without them it is still `z2term-backup-<date>.zip`. You can change the name when saving, and a backup restores whatever it is called.

**1.2.34 (versionCode 1207)** When a program inside the z2k engine dies abnormally (SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGABRT), where it died (pc and callers, and which library each is in) is now recorded to `~/.z2term/z2k-crashes.log`. A debugger cannot run inside z2k, so the cause of such crashes could not be traced. Nothing is written otherwise, and programs run and end exactly as before.

**1.2.33 (versionCode 1206)** Removed two logs added for investigation: two-finger positions in GUI tabs (`~/.z2term/touch-probe.log`, 1.2.27) and freeform caption buttons (`~/.z2term/freeform-dock.log`, 1.2.21). Any leftover files can be deleted.

**1.2.32 (versionCode 1205)** A tab pop-up moved past the bottom edge could slip behind a 3-button navigation bar and could no longer be moved. The 64 dp kept on screen is now counted clear of the navigation bar (also when the bar is on the left or right).

**1.2.31 (versionCode 1204)** When restoring a backup without passwords, an SMB connection whose domain alone differed still kept the device's password. It is now kept only when the domain matches too.

**1.2.30 (versionCode 1203)** 1.2.29 kept the device's passwords when restoring a backup without passwords, but kept them even when the backup had a different host or user for that connection, which could send them to another server. They are now kept only where the host, port, user and so on all match (likewise for services and jump hosts). Anything that differs comes back empty; enter it again.

**1.2.29 (versionCode 1202)** Restoring a backup taken without passwords emptied the SSH passwords, keys and key passphrases, the VNC and service passwords and the jump-host secrets already on the device. These are now kept, and only the rest of each connection is restored. A backup taken with passwords still replaces them with its contents, as before.

**1.2.28 (versionCode 1201)** In the GUI touch settings, “Pinch in / out with two fingers” with no holding can now have its own action: zoom (the local view only) / Ctrl+wheel / scroll / nothing. The default is nothing, which keeps it part of “move two fingers” (zoom and pan) as before.

**1.2.27 (versionCode 1200)** To investigate z2term keys being pressed by two-finger use in GUI tabs, the coordinates of a second finger on the GUI and the position a key received at that time are recorded in `~/.z2term/touch-probe.log`. Behaviour is unchanged. This will be removed once the cause is found.

**1.2.26 (versionCode 1199)** A key on the z2term keyboard now only accepts a finger put down inside it.

**1.2.25 (versionCode 1198)** In GUI tabs, a long press or press-and-drag right after scrolling sometimes did not work. The scrolling that carries on after lifting stayed “gliding” for up to about 1.6 s after it looked stopped, and a finger put down in that time was taken as one that stops the scrolling. Touches are ordinary again as soon as the scrolling looks stopped.

**1.2.24 (versionCode 1197)** Tab pop-ups can now be pushed past the left, right and bottom edges of the screen. They used to be pushed back inside, which got in the way when tucking one aside. A 64 dp strip stays on screen so you can drag it back. They cannot go past the top edge, because that would hide the bar you move them by.

**1.2.23 (versionCode 1196)** z2term itself, opened in a freeform window from the edge panel and put away with −, now floats as an icon too. It used to be left out.

**1.2.22 (versionCode 1195)** An app opened in a freeform window now floats as an icon only when it is put away with the caption's − button. Until now it also floated whenever its window went away in a way that could not be told from −: going home, swiping it from recent apps, or the app closing or crashing on its own. With some devices' button names − cannot be recognised, and then nothing floats.

**1.2.21 (versionCode 1194)** A freeform window closed with its × button no longer floats as an icon. z2term tells × from − by the notice that a caption button was pressed. Button names differ between devices; when they cannot be told apart, the icon still appears as before. To match the names, the buttons pressed around a watched window's caption are written to `~/.z2term/freeform-dock.log`.

**1.2.20 (versionCode 1193)** A freeform window closed by dragging it to the trash no longer floats as an icon. If the window's top edge was at the bottom centre of the screen (where the trash appears) just before it went away, it is taken as closed. This is a guess from the window's position, so it can miss, and it does not work for apps whose window position cannot be read in scaled freeform.

**1.2.19 (versionCode 1192)** The icon of an app put away from a freeform window floated only for some apps. With the device's scaled freeform, some apps' windows look full screen, so they were taken for full-screen launches and no longer watched. The icon was also slow to appear: while an app kept the screen changing (a clock, a video), the check kept being postponed. It now appears about half a second after the window goes away.

**1.2.18 (versionCode 1191)** A floating icon of an app put away from a freeform window is now removed by dragging it to the ✕ that appears at the bottom, not by a long press. Pressing a moment before moving used to remove it when you only meant to move it. The ✕ appears once you start moving and turns red when your finger is over it. Holding before moving still just moves the icon.

**1.2.17 (versionCode 1190)** An app opened in a freeform window from the edge panel (or `z2-intent --window freeform`) now floats as its icon when you put it away with the window's − button. Tap the icon to bring the freeform window back, drag it to move it (the place is remembered per app), long-press it to remove it. z2term cannot tell − from ×, so the icon also appears after closing with × or going home. Needs the accessibility service. Turn it off with “Float apps put away from a freeform window” under Settings › Edge panel (on by default).

**1.2.16 (versionCode 1189)** Text from programs that insert their own line breaks to fit the screen width, such as AI chat tools, can now be copied as one line. Turn on “Copy text broken to fit the screen as one line” in Settings (off by default) to drop only the breaks that look like they were added that way and keep the others. Japanese text is joined directly and words get their space back. It is a guess from what the screen shows, so a real line break can occasionally be joined. The line width with wrapping off can now be chosen from 100 to 500 columns under “Line width without wrapping” (200 by default, as before).

**1.2.15 (versionCode 1188)** While GUI scrolling glided on after lifting the finger, touching the screen did not let you move the pointer. Now the touch stops the scrolling and the same finger moves the pointer. Lifting without moving still does not click.

**1.2.14 (versionCode 1187)** Scrolling with fingers in a GUI tab scrolled whatever was under the finger instead of under the pointer. When fingers move the pointer like a touchpad (relative), scrolling now goes to the pointer position; before, the pointer also jumped to the finger. Flick and release, and the scrolling now carries on at that speed, slowing down until it stops (Settings › GUI touch › “GUI keep scrolling after lifting the finger”, on by default). Touch the screen to stop it; that touch is not a click. Scrolling with several fingers no longer jumps a little each time one finger is lifted.

**1.2.13 (versionCode 1186)** A larger Japanese conversion dictionary can now be added later. Under Settings › Keyboard & input › Japanese input, “Improve Japanese conversion” downloads a dictionary of about 1.28 million words (the Mozc dictionary; about 20 MB, about 57 MB on the phone), and conversion then uses it. The app itself does not grow; only people who install it use the space. On the sample sentences, the top conversion (before learning and reordering) is right for 104 of 134 sentences instead of 57. Learned conversions and user dictionaries keep working. Deleting it returns to the built-in dictionary. The dictionary's licenses (BSD-3-Clause, NAIST) are listed under Settings › OSS licenses.

**1.2.12 (versionCode 1185)** The tab long-press pop-up is more compact: the `list:` number and a GUI tab's `DISPLAY:` share one line, and the gaps between lines are smaller.

**1.2.11 (versionCode 1184)** Long-pressing a tab now also shows its number in `z2-session list` (such as `list: 3`) in the pop-up, handy when you name the tab by number, as in `z2-session attach 3`.

**1.2.10 (versionCode 1183)** Long-pressing a tab now also shows the tab's id in the pop-up (usable as-is as a `z2-session` target). A GUI tab also shows its display number (such as `DISPLAY: :1`). While **Edit** is on in the command sheet, swiping down or tapping outside no longer closes the sheet (in the snippet, connection, resident server and automation rule lists). Back acts as **Done** meanwhile; only tapping the handle at the top closes the sheet.

**1.2.9 (versionCode 1182)** The history kept since 1.2.8 grew with every reprint, because the app's reprint of the recent conversation was appended in full each time. Fixed: the lines at the head of the reprint are looked up near the end of the kept history, and the overlapping part is removed from the kept side (the line at the top of the reprint saying the older part is available under another key is removed too). When rotating the screen changes the width, the wrapping changes and no match is found, so the overlap stays.

**1.2.8 (versionCode 1181)** Apps that clear the scrollback and reprint only the recent conversation when the terminal size changes (TUIs that draw below the prompt without the alt screen) cut the scrollback down to under 1000 lines every time you switched keyboard faces or rotated the screen. Fixed: a "clear the scrollback" request that arrives within 2 seconds of a size change is no longer obeyed, so the earlier history stays (the app's reprint appears again below it). When the size has not changed, for example when you type `clear` yourself, the scrollback is cleared as before. While such an app reprints, the screen is no longer redrawn midway; it switches to the finished screen in one go. Synchronized output (DECSET 2026) is supported, and for apps that do not use it the previous screen stays up after a scrollback clear until the output pauses (at most 1 second). Before, tens of thousands of reprinted lines could be seen streaming across an emptied screen.

**1.2.7 (versionCode 1180)** A dockerd run as a resident server could restart every few seconds forever. When the resident servers were started again, the previous dockerd kept running, and each new one failed because "the old one is still running". Stopping now also sends each server a stop request, and starting waits for any left-behind server from the last run to stop first. A left-behind dockerd also ignored "Stop"; it now stops. Stopping a resident server now also stops the other programs its command started (the parts of `cd dir && command` or `a & b`); before, only the outer shell stopped and the rest kept running, piling up with every restart.

**1.2.6 (versionCode 1179)** After switching tabs, dragging the scrollbar thumb moved only the thumb and not the content; the scrollbar kept the tab it first appeared with and scrolled that one. Fixed. While pinching to change the text size, the current font size now shows in the middle of the screen. The built-in keyboard's candidate bar is back to how it was up to 1.1.131 (space below the terminal only while predictive input is on and a Japanese face is open); 1.1.132–1.2.5 tried other ways to keep the line count when switching faces, but the system keyboard changes it anyway.

**1.2.5 (versionCode 1178)** The GUI touch defaults are back to the behaviour up to 1.1.113: moving two fingers zooms and pans, moving three fingers scrolls, and everything else (swipes, tap and hold, double-tap and hold) does nothing. The waits are back to 0.25 s too. 1.1.129–1.2.4 used the author's own assignments as the defaults, which changed things for anyone else; in 1.1.115–1.2.4, placing the second finger slowly also dragged instead of panning. To keep those assignments, pick them again in ⚙ Settings › GUI (anything you changed and saved yourself stays).

**1.2.4 (versionCode 1177)** While the candidate bar is shown and you are at the bottom, the shift now grows as output arrives so new lines do not go under the bar (it never shrinks, and it stops growing once you scroll by hand). A bar that appeared over an empty bottom used to keep a small shift, and later output went under the bar.

**1.2.3 (versionCode 1176)** The shift when the candidate bar appears is now decided at the moment the bar appears, and scrolling by hand while the bar is shown cancels it. It used to be re-measured all the time, so scrolling back by hand was undone and the shifted stretch could not be scrolled.

**1.2.2 (versionCode 1175)** When the candidate bar appears, the terminal now shifts far enough to show the lowest line with text (such as a status line below the input), not just the line being typed. Scrolling back until the line being typed is off screen still shifts nothing.

**1.2.1 (versionCode 1174)** The "engine" line of `z2version` showed the engine of the last tab opened rather than the current one, so a z2root tab could say z2k. Fixed.

**1.2.0 (versionCode 1173)** The default execution engine is now **z2k**. z2k handles system calls inside the process, so it is faster (`git status` 2.5×, `find` 2.2× and so on), and Podman and Docker run. ⚙ Settings › Linux › Execution engine now lists z2k before z2root. **If you picked z2root yourself, you stay on z2root** (only people who never chose an engine move to z2k). The trace log setting (the 7-tap developer setting) now also records to `z2k_trace.log` in z2k tabs; it used to work only for z2root. In apps that clear their history and reprint it on every redraw (TUIs that draw below the prompt without the alt screen), scrolling back while the app was busy moved only the scrollbar thumb, not the content; this is fixed. The engine and trace log descriptions in settings were rewritten in 14 languages, and the README gained an execution engine section with a speed comparison.

**1.1.134 (versionCode 1172)** The upward shift when the candidate bar appears now happens only when the line being typed would sit under the bar, and only by that much. 1.1.133 always shifted by the bar's height, so the top lines went under the tab bar even when the line being typed was near the top.

**1.1.133 (versionCode 1171)** The empty strip that 1.1.132 showed on letter and symbol faces is gone. The terminal no longer reserves space for the candidate bar; instead, while the bar is shown, the terminal view shifts up by the bar's height so the line being typed stays visible (the top few lines are out of view for that time). The line count stays the same, so switching faces does not make apps that redraw the whole screen lose their scrollback.

**1.1.132 (versionCode 1170)** With predictive input on, the built-in keyboard now keeps the candidate bar's space reserved on the letter and symbol faces too. It used to be reserved only on Japanese faces, so every face switch changed the terminal's line count and apps that redraw the whole screen lost their scrollback.

**1.1.131 (versionCode 1169)** The z2k engine can now also be built and run on its own on x86_64 (Intel and AMD) Linux (the app itself is still for arm64 phones). Behaviour on the phone is meant to stay the same. It has not been run on an x86_64 machine yet.

**1.1.130 (versionCode 1168)** Pressing the "↑ N lines" label shown at the top right while scrolled back no longer jumps to the top of the history (added in 1.1.118); the label is display-only again. The jump sometimes stopped around 1000 lines and misbehaved in other ways. Drag the scrollbar thumb to the top instead.

**1.1.129 (versionCode 1167)** New GUI touch defaults: move two fingers = scroll, move three fingers = nothing, two fingers right = `Alt+Left` (back), two fingers left = `Alt+Right` (forward), tap and hold + move two more fingers = zoom and pan. "GUI tap and hold: wait before the next finger" now defaults to 0.05 s and "GUI long press: wait before the ring appears" to 0.4 s. Settings you changed yourself are kept.

**1.1.128 (versionCode 1166)** GUI "tap and hold" and "double-tap and hold" gain tap and move with two more fingers and with three more fingers (nothing by default). Moves can zoom and pan or scroll. For example, assign "zoom and pan" to "tap and hold + move two more fingers" to zoom and pan the screen with two fingers while holding one.

**1.1.127 (versionCode 1165)** ⚙ Settings › GUI gains "GUI tap and hold: wait before the next finger" (default 0.25 s, 0.05–1 s). It used to share the long-press "before the ring appears" time, so making tap and hold react sooner also made the ring appear sooner. The shorter it is, the more often the first finger of a two-finger gesture is taken as tap and hold.

**1.1.126 (versionCode 1164)** In GUI tabs, pinching with "tap and hold" or "double-tap and hold" now uses two more fingers besides the one you hold (three in all). 1.1.125 measured the pinch between the held finger and one other, so it could not be told apart from a swipe (left drag by default) and became a swipe.

**1.1.125 (versionCode 1163)** ⚙ Settings › GUI touch controls are now picked as combinations: keep holding (none / tap and hold / double-tap and hold) → gesture → action. Both holds offer the same second-finger gestures: tap, tap twice, swipe, and pinch in / out (tap-and-hold gains tap and pinch, and double-tap-and-hold gains tap twice). The list shows only the gestures in use; tap a row to change it, or add a combination. Existing assignments and the defaults are unchanged.

**1.1.121 (versionCode 1159)** The "Start broadcasting ON" setting is gone. Broadcast always starts OFF; check the highlighted panes, then turn it on.

**1.1.119 (versionCode 1157)** GUI touch gains two- and three-finger swipes left and right and a four-finger tap. Assign a click or a key combination (for example `Alt+Tab` to switch windows or `Alt+Left` for the browser's Back); they do nothing by default. "GUI scroll speed" and "GUI reverse scroll direction" (on = the same direction as a mouse wheel) are new too. The defaults behave as before.

**1.1.118 (versionCode 1156)** ⚙ Settings now has its own "GUI" heading, separate from Linux environment, with the touch settings listed right there instead of on a separate screen. To keep the number of headings down, app lock moved to "Permissions, lock and notifications" and the QR tools entry to "Edge panels and QR". GUI touch gains tap, swipe and pinch in / out with another finger while you double-tap and keep holding (they do nothing by default); a pinch can zoom the screen, send Ctrl + wheel (zoom inside the app) or scroll. "Reset to defaults" now also resets timings, speed and acceleration, and asks first. In the command sheet (commands, connections, servers, automation rules) the "Reorder" button is now "Edit": while it is on you can drag a row by the ≡ just left of its ✕, and ✕ takes it off the list without asking (Undo brings it back; Done deletes it). Command shelves (groups) can be reordered too. The normal lists no longer show ✕. ✕ in the AI tab's app list now asks before removing. While scrolled back in the terminal, tapping the "↑ N lines" label at the top right jumps to the top of the history.

**1.1.117 (versionCode 1155)** ⚙ Settings › GUI › GUI touch controls gains "GUI double-tap interval" (default 0.3 s) and "GUI counts as a tap within" (two- and three-finger taps and taps while holding one finger; default 0.4 s). A shorter interval delivers a tap's left click sooner; a longer one catches slower double taps. The defaults are unchanged.

**1.1.116 (versionCode 1154)** You can now choose what each GUI touch does. In ⚙ Settings › GUI › "GUI touch controls…", assign left/right/middle click, double click or a key combination (such as `Ctrl+C`) to tap, double tap, long press, two- and three-finger taps and more, and drag, scroll or zoom-and-pan to double tap then move and two- or three-finger moves. The defaults behave as before. The long-press time and pointer speed settings moved to this screen. It applies to every GUI tab: local GUI, VNC, RDP and virtual machines.

**1.1.115 (versionCode 1153)** More ways to work the GUI pointer. Rest one finger for a moment, then place a second: **swipe with the second finger to drag** (held until you lift the resting finger), or **tap twice with it to right-click**. Two fingers placed almost together still zoom as before. ⚙ Settings › GUI also gains "GUI pointer speed" and "GUI pointer acceleration" (the defaults behave as before).

**1.1.114 (versionCode 1152)** In a GUI, resting your finger to decide where to move the pointer could pop up the right-click menu by itself. When the long-press ring closes, the right click is now sent **when you lift your finger**; moving after the ring has closed cancels it and keeps moving the pointer. The hold timing can now be changed in ⚙ Settings › GUI with "GUI long press: wait before the ring appears" and "GUI long press: ring fill time" (both default to 0.25 s, the same as before).

**1.1.113 (versionCode 1151)** Long-pressing a GUI tab now shows which OS the GUI runs (for example "GUI (Alpine Linux)"). Since 1.1.111 a GUI can open in any OS, and the tab name alone did not tell them apart.

**1.1.112 (versionCode 1150)** From 1.1.108 the GUI in a GUI tab was 2 dp smaller on each side (about 10 pixels less resolution each way); it is back to its former size. Too much space was reserved for the green frame. The frame now surrounds the GUI directly.

**1.1.111 (versionCode 1149)** The OS choice that opens when you long-press the tab **+** now has a "CLI / GUI" switch. Choose GUI, then tap an OS to open a GUI tab in that OS. Until now a GUI tab could only open in the current terminal tab's OS or the OS chosen in Settings. The OS chosen in Settings does not change.

**1.1.110 (versionCode 1148)** With the z2k engine, `docker build` stopped with "failed to solve: open /proc/pressure/cpu: permission denied". The pressure files (`/proc/pressure`), which Android does not let apps read, are now reported as absent, as on a Linux without that information.

**1.1.109 (versionCode 1147)** With the z2k engine, Docker (dockerd) on Alpine failed to start with "bind: permission denied". Docker creates a socket inside a folder it made without search permission (mode 0600). Real root can still do that, but root in z2term is only apparent, so it was refused. As with other operations, the folder's permission is now added for that moment and the socket is created again.

**1.1.108 (versionCode 1146)** The green frame of a GUI tab was drawn around the display area rather than the edge of the GUI, so black bands could appear between the GUI and the frame and it was unclear where the GUI ended. The frame now surrounds where the GUI is actually drawn (including zoom and pan).

**1.1.107 (versionCode 1145)** Direct local GUI display is now the default (no longer experimental). It reads the X screen directly instead of going through VNC, so it is faster and lighter. The first time a GUI opens, Xvfb is installed for the display. Turn off **Settings → GUI → Direct local GUI display** to use the conventional VNC display (if you had turned it off yourself, it stays off).

**1.1.106 (versionCode 1144)** In the experimental direct local GUI display, starting a GUI with `z2run` left black bands above and below a portrait GUI tab, because `z2run` first started X at the default size (1280x720). With direct display it now waits for the GUI tab to start X at the tab's size (if the tab has not started it after 10 seconds, `z2run` starts it as before).

**1.1.105 (versionCode 1143)** Matching the edge bar colour to the background no longer writes a harmless warning to the system log every second.

**1.1.104 (versionCode 1142)** In the experimental direct local GUI display, the pointer seemed to move only every 0.5–1 s. Besides the arrow the app draws, X drew its own small pointer into the screen; its movement was not reported as a change, so it only moved on the once-a-second full read. X no longer draws its pointer (applies to GUIs started from now on).

**1.1.103 (versionCode 1141)** In a GUI tab, the built-in keyboard's predictive input changed the GUI size (resolution) every time the candidate bar appeared or disappeared. While predictive input is on and a Japanese face is open, the bar's space now stays reserved, as in terminal tabs. With predictive input off, the bar is drawn over the bottom edge of the GUI.

**1.1.102 (versionCode 1140)** The description of the "Direct local GUI display (experimental)" setting still said it installs x11vnc, which is no longer used since 1.1.97. Only Xvfb, used for the display, is installed.

**1.1.101 (versionCode 1139)** On an OS without the GUI packages, `z2run` could leave the GUI tab at "GUI failed to start": the terminal and the tab both started installing and the later one failed. An app started with `z2run` could also stay hidden or receive no keys; it now starts after the window manager is ready.

**1.1.100 (versionCode 1138)** The app uses less CPU while idle (about 7.5% to about 1.8% of a core in our measurement). Matching the edge bars' color to the background copied the whole screen into memory every second; it now reads only the pixels next to the bars. The terminal view also stops checking 10 times a second for Kitty image animations while there are none.

**1.1.99 (versionCode 1137)** The z2k execution engine now catches the wait syscalls (ppoll, pselect6, epoll_pwait) only when a signal mask is passed. Programs that wait in short loops use less CPU (x11vnc with one input connection went from about 25% to about 13% of a core).

**1.1.98 (versionCode 1136)** Removed the input-only VNC connection code that direct display no longer uses. Behavior is unchanged.

**1.1.97 (versionCode 1135)** Experimental direct local GUI display now sends keys, pointer input and clipboard to Xvfb from the app, without x11vnc. With its single input connection, x11vnc used about 25% of a core even while nothing was drawn. Pasting long text with many characters that are not on the keyboard layout (Japanese, for example) no longer drops characters or turns them into others.

**1.1.96 (versionCode 1134)** Experimental direct local GUI display now reads changed areas when Xvfb reports them. This reduces reads on a still screen and lets small updates arrive sooner. Android draws the pointer.

**1.1.95 (versionCode 1133)** Stopping a share through a relay server crashed the app; this is fixed. The cleanup closed the connection to the relay on the screen's own thread. `z2-server add <name> <command>` and `z2-server remove <server>` register and delete resident servers from the command line (a new one is added stopped; start it with `z2-server start`). The new `z2-conn` registers and deletes connections from the command line and opens each of them. `z2-conn open <connection>` opens SSH (or serial) in a new tab; add `sftp` or a service name (`vnc`, `smb` …) to open that screen instead. Passwords never go on the command line: `--password-stdin` asks for them (without echo on a terminal).

**1.1.94 (versionCode 1132)** USB drives written with `z2-disk write --persist` were slow to return to the prompt when started on a PC; this is fixed. The inode tables of the ext4 area that keeps changes were not filled with zeros when it was created, so Linux on the PC kept filling them in the background on every start, holding up small writes. They are now filled while writing (on large drives this adds a few minutes).

**1.1.93 (versionCode 1131)** In German, the message shown for USB devices without Bulk-Only support now addresses the reader the same way as the other messages.

**1.1.92 (versionCode 1130)** `z2-disk` can use USB SSDs bound to Android's UAS driver when they also support Bulk-Only Transport (BOT). It switches to BOT while it uses the drive and hands it back to Android on detach.

**1.1.91 (versionCode 1129)** While the phone's memory was busy, for example while containers ran, `z2-disk` writes could stop with "Input/output error" or "No buffer space available"; this is fixed. Transfers to the USB drive and through the z2k engine's FUSE (files opened with `z2-disk mount` and similar) now move smaller pieces at a time, so they no longer need large contiguous memory.

**1.1.90 (versionCode 1128)** `z2-disk write` no longer compares after writing by default; add `--verify` to compare. `backup` and `clone` always check the copy. `--no-verify` was removed.

**1.1.89 (versionCode 1127)** `z2-disk write` can write disk images (`.img`) and images compressed with xz, zstd or gzip (such as Raspberry Pi `.img.xz` files). Compressed images are unpacked while writing and again for the comparison afterwards. `--persist` now also supports Ubuntu and Debian live ISOs (changes are kept with UEFI and BIOS boot; while it starts, text scrolls by instead of the logo).

**1.1.88 (versionCode 1126)** No user-visible changes

**1.1.87 (versionCode 1125)** Virtual machines can have a virtual TPM 2.0 (`--tpm`; Windows 11 needs one to install). Install `swtpm` in the Linux OS to use it.

**1.1.86 (versionCode 1124)** Virtual machines can be made from cloud images (`z2-vm new <name> --cloud <image>`). On the first boot cloud-init sets up a user and your SSH keys, and an SSH port forward is added automatically.

**1.1.85 (versionCode 1123)** Phone folders can be shared with Linux virtual machines (`z2-vm set <name> --share <folder>[:<share>][:ro]`). `z2-vm start` prints the mount commands to run inside.

**1.1.84 (versionCode 1122)** `z2-vm suspend` saves a virtual machine, memory included, and stops it; the next `z2-vm start` continues from there (`--fresh` discards the saved state and starts over). The watch gained free memory (`mem:<MB>:<action>`) and a save-and-stop action (`suspend`). This also fixes z2-vm help text added in 1.1.82 and 1.1.83 that did not build.

**1.1.83 (versionCode 1121)** z2-vm can watch the phone's temperature and battery while a virtual machine runs (off by default). Set the value and the action (notify, pause and notify, or shut down and notify) for each VM, for example `z2-vm set <name> --watch temp:45:pause`. The pause notification has a Resume button. `z2-vm pause` / `resume` pause and resume by hand.

**1.1.82 (versionCode 1120)** `z2-vm clone` copies a stopped virtual machine as a whole (port forwarding and the USB drive setting are not copied). `z2-vm template create` copies a VM's disk into a template, and `z2-vm new <name> --from <template>` makes a VM whose small disk holds only the changes from the template. A template cannot be deleted while VMs made from it remain.

**1.1.81 (versionCode 1119)** If Android has a USB drive mounted, z2-disk now asks before taking it (`--yes` skips the question). z2-disk operations wait only for operations on the same USB drive (or image); operations on different USB drives run side by side. `z2-disk mount` waits up to 60 seconds for the mount and cleans up if it does not finish. For USB drives with only formats Android cannot open, such as ext4, z2-disk no longer waits for Android to mount them after disconnecting.

**1.1.80 (versionCode 1118)** Use `z2-vm delete` to remove a stopped virtual machine and its data. It shows the target folder and asks you to confirm by typing the VM name.

**1.1.79 (versionCode 1117)** Use `z2-disk format --part` to create partitions of specified sizes on a USB drive or disk image. You can allocate the remaining space to the last partition and create swap partitions.

**1.1.78 (versionCode 1116)** z2-disk detects USB drives mounted by Android or reserved by a virtual machine. After releasing a USB drive, it waits for Android to remount it and reports the result.

**1.1.77 (versionCode 1115)** z2-disk can check the ISO’s SHA-256 before writing or making bootable USB drives. It also shows estimated copy time and the stages of formatting and making bootable drives.

**1.1.76 (versionCode 1114)** Added `--dry-run` to z2-disk for writing, making bootable drives, formatting, backing up, cloning, and erasing. It shows the source, target, and planned operation.

**1.1.75 (versionCode 1113)** Added `z2-disk mount` and `unmount`. From a z2k shell, you can read and write ext2/3/4 and NTFS files on USB drives and disk images. Install the FUSE driver for your filesystem in Linux.

**1.1.74 (versionCode 1112)** From a shell reached over ssh, `z2-disk` (and `z2-vm --target-usb`, which uses it) ended with "permission was not given" even when the USB drive was allowed. This is fixed. It already worked in z2term's tabs.

**1.1.73 (versionCode 1111)** When tab pop-ups overlap, the one you touch comes to the front and the keyboard stays open (1.1.72 raised a window only from its top bar, and the keyboard closed and reopened when it did).

**1.1.72 (versionCode 1110)** With two or more tab pop-ups open, touching another window closed and reopened the keyboard every time. Touching a terminal now moves typing there and keeps the keyboard open. An overlapped window comes to the front only when you touch its top bar (the keyboard closes and reopens when it does).

**1.1.71 (versionCode 1109)** With two or more tab pop-ups open, a window brought to the front by touching it stopped updating: typed text did not show (it appeared only when another window was touched), ↩ did not return it to its tab and it could not be scrolled. This is fixed.

**1.1.70 (versionCode 1108)** With two or more tab pop-ups open, touching another, overlapping one only re-added the window and never brought up the keyboard, so you could not type in it. This is fixed. The window also no longer moves when the keyboard opens or closes (1.1.65–1.1.69 moved it right above the keyboard, so it jumped every time); if the keyboard covers it, drag the top bar.

**1.1.69 (versionCode 1107)** The corners you drag to resize a tab pop-up are easier to hit (28dp → 48dp). The special key bar now has ⇧ (Shift) by default, right of CTRL. It adds Shift to the bar's own arrows, TAB, F1–F12 and so on (⇧ then TAB sends Shift+Tab); it does not affect text typed on the OS keyboard. If you saved your own bar layout, "Restore duplicated defaults" in the editor, then Save, adds it.

**1.1.68 (versionCode 1106)** A group can be popped up as a group: long-press the group in the tab bar, let go without moving and choose "Pop up". The panes keep the group's split and ratios, you can drag the dividers to change them, and you type in the pane you touched.

**1.1.67 (versionCode 1105)** While a tab was popped up, its scrollbar stayed in the original tab and did not appear in the window. The scrollbar and the "latest" and "copy" buttons now appear in the window.

**1.1.66 (versionCode 1104)** Tab pop-ups can be resized from any of the four corners (the opposite corner stays put). The mark in the bottom-right corner is gone. A corner is taken only once your finger moves, so a plain tap on a button or extra key in a corner still works.

**1.1.65 (versionCode 1103)** Three fixes for tab pop-ups. Dragging the top bar by the tab name now moves the window. With two or more pop-ups, touching one now moves typing to it (if they overlap, the touched one comes to the front). When the keyboard opens, the window moves right above it so the extra keys sit next to the keyboard (it goes back when the keyboard closes; Android 11 and later).

**1.1.64 (versionCode 1102)** Fixed a crash when popping up a tab.

**1.1.63 (versionCode 1101)** "Teach z2term to your AI" in Automation › AI adds the agy registration command and, for other AIs, a JSON snippet for the mcpServers of their settings file (for this phone and for a PC).

**1.1.62 (versionCode 1100)** The tab menu gains "Pop up": a terminal tab floats in a small window over other apps and you can type in it. Drag the bar to move it, the bottom-right corner to resize it, — to minimize and ↩ to go back to the tab. Open as many as you like; the extra keys follow your settings.

**1.1.61 (versionCode 1099)** Long-press the macro name on the action macro bars to open z2term's macro list. The bar to choose and run stays; the stop bar pauses the macro first.

**1.1.60 (versionCode 1098)** The action macro editor and the snippet editor now keep Cancel and Save pinned to the bottom of the screen, like the automation rule, connection and server editors (Cancel on the left, Save on the right).

**1.1.59 (versionCode 1097)** Human-like input no longer makes the speed of recorded touches jagged either (speed variation and hand tremor are now smooth).

**1.1.58 (versionCode 1096)** Human-like input no longer makes the speed of swipes and drags jagged (the hand tremor is now a smooth wobble like a real hand). Long-press "～" on the stop bar or the bar to choose and run to change the wobble strength (1–20) without opening the settings; the new strength is saved to the macro.

**1.1.57 (versionCode 1095)** The action macro step editor now has a "Fling (lift without stopping)" switch for `swipe` and `drag`.

**1.1.56 (versionCode 1094)** Rebuilt human-like input in action macros (`human=`). Swipes and drags now decide the path first and then the speed and timing, so the movement no longer changes abruptly at a drag point. They slow on tight curves but not at points passed straight, and at an end where the finger stops they now and then go slightly past and come back. Each run of a macro decides its habits (pace, how moves stop, and so on) once, and every operation in that run varies around them. A trailing `fling` on `swipe` and `drag` lifts the finger at full speed instead of stopping (`swipe … accelerate` does the same, and stays a fling with human-like input).

**1.1.55 (versionCode 1093)** Fixed `podman logs` printing nothing by default with Podman on Arch. When journald is not running, z2term now adds a setting (`/etc/containers/containers.conf.d/50-z2term-log-driver.conf`) that makes Podman write logs to files.

**1.1.54 (versionCode 1092)** Fixed z2k so that a container started after Docker’s `docker cp` no longer occasionally fails while setting up its network (introduced in 1.1.53).

**1.1.53 (versionCode 1091)** z2k preserves a worker thread’s bind mounts when it starts a child process. This fixes permission errors while building container images on Alpine.

**1.1.52 (versionCode 1090)**: z2k handles the IPv4 socket option that embedded DNS needs to start receiving UDP queries on its virtual loopback listener in user-defined networks.

**1.1.51 (versionCode 1089)**: When a worker thread joins a container's mount namespace to list its processes, z2k shows only the container's processes, with their PIDs inside the container.

**1.1.50 (versionCode 1088)**: z2k preserves permitted capabilities across threads when switching to a non-root UID. Descriptors used to read container process lists report cgroup2. User-defined networks handle UDP forwarding for embedded DNS, and root changes made by worker threads during file copies stay local to those threads.

**1.1.49 (versionCode 1087)**: The z2k port relay can share a listening socket reserved for `-p` before the container engine hands it to the monitor process.

**1.1.48 (versionCode 1086)**: The z2k port relay gained support for sharing reserved listening sockets held by the container monitor.

**1.1.47 (versionCode 1085)**: Fixed z2k so that ports published with Podman’s `-p` are reachable from the phone when the firewall uses iptables, as on Alpine. `podman top` now shows only the container’s processes, with their numbers inside the container, instead of every process on the phone.

**1.1.46 (versionCode 1084)**: Use `z2-vm set` to change an existing VM’s memory, CPU count, ISO and local TCP/UDP port forwarding. Use `z2-vm snapshot` to create, list, restore or delete snapshots of its internal disk while the VM is stopped.

**1.1.45 (versionCode 1083)**: `z2-disk format` now supports NTFS, ext4, Btrfs, XFS, F2FS, and the `--gpt` option. Use `z2-disk backup` to save an entire disk to an image and `z2-disk clone` to copy it to another disk.

**1.1.44 (versionCode 1082)**: Fixed z2k making programs that keep starting child processes, such as Podman and Docker, use a little more memory with each start (introduced in 1.1.43).

**1.1.43 (versionCode 1081)**: Fixed z2k mixing up arguments or mount information when several programs start at the same time. z2k now detects at startup whether Android blocks `faccessat2` and uses its fallback directly on those devices.

**1.1.42 (versionCode 1080)**: Fixed Podman with crun under z2k reporting a successful `pause` while the container kept running. `pause` stops the container and `unpause` resumes it.

**1.1.41 (versionCode 1079)**: `z2-disk write` has a new `--persist` option. When writing an Arch Linux ISO to a USB drive, it makes a save area in the free space so that changes made after booting (installed packages, files you create) stay on the drive. It works when the PC boots the drive in UEFI mode

**1.1.40 (versionCode 1078)**: `z2-vm new` has a new `--target-usb` option. It makes a USB drive plugged into the phone the virtual machine's disk, so an ISO's installer can put an OS onto it (`z2-vm new usb --iso <ISO> --target-usb` → `z2-vm start usb`). A PC can then boot from that USB drive. The drive is connected with z2-disk at `z2-vm start` and given back to Android at `z2-vm stop`. It works with the z2k engine

**1.1.39 (versionCode 1077)**: Fixed runc containers in Alpine's Podman failing to start with "can't set process label: write /proc/thread-self/attr/exec: permission denied" (z2k). Android's SELinux now looks disabled, as it does for Linux inside a container

**1.1.38 (versionCode 1076)**: The new command `z2-disk` writes a bootable ISO to a USB drive plugged into the phone. Linux and similar ISOs are written whole and then compared (`z2-disk write <ISO>`); a Windows installation ISO is made bootable with UEFI by copying its files (`z2-disk make <ISO>`). It can also format a drive as FAT32 or exFAT (`z2-disk format`). The USB drive is taken from Android only while it is in use and goes back afterwards. It works with the z2k engine. Also, z2term now appears in the "Open Z2Term?" prompt when you plug in a USB drive. Choosing it also gives the USB permission, so `z2-disk` works without typing `z2-usb allow`

**1.1.37 (versionCode 1075)**: Fixed a long wait for the prompt after restarting the app once containers had been used. Read-only folders from container images were never cleaned up and piled up, and every restart walked tens of thousands of files. The first start of this version cleans them up once

**1.1.36 (versionCode 1074)**: Two fixes in z2k for devices with 16 KB pages. Starting a program that has no PT_PHDR could compute the location of its program headers wrongly; this is fixed. The offset check when mapping a FUSE file now uses the device's real page size

**1.1.35 (versionCode 1073)**: Fixed runc containers under Podman on Alpine failing to start with “re-opening handle to …/sys/fs/cgroup: permission denied”. Also fixed Podman's default network on Alpine failing with “Extension MARK revision 0 not supported” (iptables targets such as `-j MARK` now work)

**1.1.34 (versionCode 1072)**: New command `z2-vm` runs a virtual machine on the phone. It boots an OS from an ISO file and opens its screen in a z2term tab (`z2-vm new <name> --iso <ISO>`, then `z2-vm start <name>`). QEMU comes from the Linux OS packages. On devices where `/dev/kvm` can be used, aarch64 systems run fast with KVM; otherwise they run in slow CPU emulation

**1.1.33 (versionCode 1071)**: Fixed runc containers (Alpine's default container runtime) failing to start under Podman on Alpine with "can't get final child's PID from pipe: EOF". On z2k, the child of a musl program that creates it on a small stack crashed right after it was created

**1.1.32 (versionCode 1070)**: Containers can now be started with runc 1.5 on z2k (a container runtime; with Podman on Arch you choose it with `--runtime runc`). Until now it crashed with a segmentation fault on every start. Networking, `exec`, health checks, `pause`/`unpause` and pods work too. Also fixed
- Inside a container, a multi-threaded program calling setuid, setgroups and the like could hang (the threads that received glibc's broadcast signal ignored it as coming from the wrong sender)
- Programs that make syscalls directly (Rust programs and so on) got "Function not implemented" from `faccessat2` (Android blocks it, so z2k answers instead)

**1.1.31 (versionCode 1069)**: The 📜 › Connections list can now be reordered (Reorder in the header). The new command `z2-vnc` opens a VNC screen inside the phone without registering a connection (`z2-vnc` alone opens 127.0.0.1:5901). Also fixes for containers on z2k
- A long RUN in `podman build` (installing large packages and so on) crashed partway with "fatal error: entersyscall". z2k kept a little memory every time a child was started and ran short after about 1000 starts. Go programs that start many children no longer crash either
- UNIX socket files could not be created inside a container ("No such file or directory"). A VNC server (Xvnc) inside a container now starts
- Inside a container, programs using glib could not connect to D-Bus ("Error sending credentials: Operation not permitted"). An Xfce desktop inside a container no longer stops partway
- Inside a container, programs that listen on the same port over both IPv4 and IPv6 (nginx and others) failed with "Address in use". This is why nginx published with `-p` could not be reached
- A port published with `-p` could stop answering from the second connection on
- Starting a container with `-p` on the same port right after removing the previous one failed with "address already in use"
- Names could not be resolved inside a `podman build` RUN, so `apk add` and the like could not fetch packages
- Places mounted with `--read-only` or `:ro` could still be written to (they now give "Read-only file system", as on real Linux)
- `useradd`, `passwd` and the like inside a container stopped with "cannot lock /etc/passwd"
- A `podman build` with many steps stopped partway with "Cannot allocate memory"
- After z2term was updated (the app restarted), Podman thought stopped containers were still "Up" and `podman start` did nothing (when the app restarts, the OS's `/run` and `/dev/shm` are now emptied, as after a phone restart)
- Stopping from one tab a container started in another tab (or over ssh) failed with "netavark: setns: IO error: Invalid argument" (mounts were separate per tab)

**1.1.16 (versionCode 1054)**: When you attach to a tab with `z2-session attach`, the earlier log (the scrollback) is now sent to your terminal as well. Before, only the current screen came across and the log from before attaching could not be scrolled back to (while a full-screen program is running, only the current screen is sent)

**1.1.15 (versionCode 1053)**: Fixes places where containers on z2k stopped during ordinary use
- In Debian, Ubuntu and similar containers, `apt-get update` stopped with "Unknown error executing apt-key" and "is not signed". The shell's child that apt starts to check signatures was crashing
- With Podman and Docker, Alpine, Ubuntu and other images did not start, failing with "resolv.conf: No such file or directory" or "creating /etc/mtab symlink: permission denied"
- Starting a container with runc stopped with "not a cgroup file" (Podman on Alpine uses runc by default)
- Containers with `--read-only` or `--tmpfs /run` did not start, failing with "stat `run/lock`: No such file or directory"
- openSUSE and similar images could not be pulled, failing with "lsetxattr …: operation not permitted" or "permission denied" (the file-capability mark and hard links could not be made)
- In Go images (golang and the like), `go` crashed with a segmentation fault
- The SELinux labels Android puts on files are no longer visible from inside the OS (as on Linux without SELinux), so programs that copy xattrs no longer stop on them
- Copies made in place of hard links no longer have their permissions changed by the umask

**1.1.14 (versionCode 1052)**: The new execution engine **z2k** can now be chosen in ⚙ Settings › Linux › Execution engine. **The default is still z2root**, so updating alone changes nothing.
- **What z2k is**: z2root stops a program from outside every time it makes a system call and watches it. z2k handles them inside the program's own process, so it is faster without the round trips. As a new engine, if something does not work on it, switch back to z2root. The chosen engine is used by tabs opened afterwards
- **z2k's speed** (rough figures against z2root on the same phone): looking up the working folder (`getcwd`) about 25×, opening and closing a file about 3.5×, thread wake-ups (futex) about 3.3×, walking folders in Python about 2.2×, walking folders with `find` about 2×, starting many programs about 1.7×. Only very short, repeated fork-and-wait loops are about 20% slower
- **What z2k adds** (without root): Podman and Docker containers (pull, build, run, exec, logs, stop, publishing ports with `-p`, bridge networking with name resolution, and reaching outside), namespaces with `unshare` or crun (pid, UTS, mount, network, IPC, user), virtual networks inside containers with `ip` and `nft` (the phone's own networking is not changed), FUSE such as `sshfs`, and SysV IPC and POSIX message queues
- On a device where z2k cannot start, z2root is used automatically
- After the phone restarts, the OS's `/run` is emptied before it starts (as on real Linux). This fixes Podman stopping with "current system boot ID differs from cached boot ID" after a restart. `/tmp` is left alone
- `z2-update --apk <file>` takes a z2term APK you already have to the install screen (only one with the same signature as the installed z2term), since installing with `cmd package` from ssh and the like is refused on current Android
- `z2run --help` no longer tries to start a program called "--help" instead of printing its usage (on an OS without the GUI set it started installing packages). `z2-pacman-keyring --help` now prints its usage too, and `z2menu --help` exits with 0. `z2-server list` no longer fails when nothing is registered; it prints a note and exits with 0
- If you tried z2k in developer mode: fixed `curl` and `pacman -Syu` sometimes crashing, paths such as `/proc/self/fd/<n>/…` not opening, commands with very many arguments (from about 10,000) failing with "Argument list too long", every process name showing as busybox in `ps` and the like on Alpine, dockerd occasionally crashing while starting containers in a row, and small container issues

**1.0.338 (versionCode 1037)**: The first-launch guide (the first three cards) no longer flashes for a moment right after an app update or when a tab is added. The no-OS notice no longer flashes after it has been dismissed either

**1.0.337 (versionCode 1036)**: No user-visible changes

**1.0.336 (versionCode 1035)**: No user-visible changes

**1.0.335 (versionCode 1034)**: No user-visible changes

**1.0.334 (versionCode 1033)**: No user-visible changes

**1.0.333 (versionCode 1032)**: No user-visible changes

**1.0.332 (versionCode 1031)**: No user-visible changes

**1.0.331 (versionCode 1030)**: No user-visible changes

**1.0.330 (versionCode 1029)**: No user-visible changes

**1.0.329 (versionCode 1028)**: No user-visible changes

**1.0.328 (versionCode 1027)**: No user-visible changes

**1.0.327 (versionCode 1026)**: No user-visible changes

**1.0.326 (versionCode 1025)**: No user-visible changes

**1.0.325 (versionCode 1024)**: No user-visible changes

**1.0.324 (versionCode 1023)**: No user-visible changes

**1.0.323 (versionCode 1022)**: No user-visible changes

**1.0.322 (versionCode 1021)**: No user-visible changes

**1.0.321 (versionCode 1020)**: No user-visible changes

**1.0.320 (versionCode 1019)**: No user-visible changes

**1.0.319 (versionCode 1018)**: No user-visible changes

**1.0.318 (versionCode 1017)**: No user-visible changes

**1.0.317 (versionCode 1016)**: No user-visible changes

**1.0.316 (versionCode 1015)**: No user-visible changes

**1.0.315 (versionCode 1014)**: No user-visible changes

**1.0.314 (versionCode 1013)**: No user-visible changes

**1.0.313 (versionCode 1012)**: No user-visible changes

**1.0.312 (versionCode 1011)**: No user-visible changes

**1.0.311 (versionCode 1010)**: No user-visible changes

**1.0.310 (versionCode 1009)**: No user-visible changes

**1.0.309 (versionCode 1008)**: No user-visible changes

**1.0.308 (versionCode 1007)**: No user-visible changes

**1.0.307 (versionCode 1006)**: No user-visible changes

**1.0.306 (versionCode 1005)**: No user-visible changes

**1.0.305 (versionCode 1004)**: No user-visible changes

**1.0.304 (versionCode 1003)**: No user-visible changes

**1.0.303 (versionCode 1002)**: No user-visible changes

**1.0.302 (versionCode 1001)**: No user-visible changes

**1.0.301 (versionCode 1000)**: No functional changes (same as 1.0.300; the version code moved on because a comparison build used 999)

**1.0.300 (versionCode 998)**: No user-visible changes

**1.0.299 (versionCode 997)**: No user-visible changes

**1.0.298 (versionCode 996)**: No user-visible changes

**1.0.297 (versionCode 995)**: No user-visible changes

**1.0.296 (versionCode 994)**: No user-visible changes

**1.0.295 (versionCode 993)**: No user-visible changes

**1.0.294 (versionCode 992)**: `z2-session send` no longer switches the screen to the tab it types into (like `z2-session group send`, the tab on screen stays). Sending to a tab opened with `z2-session new --bg` brought it to the front at that point. Text received from the share sheet still shows the tab it went into

**1.0.293 (versionCode 991)**: No user-visible changes

**1.0.292 (versionCode 990)**: No user-visible changes

**1.0.291 (versionCode 989)**: The 📡 (broadcast) entry pulled out at the right end of the tab list no longer starts to close after 4 seconds and then springs back open forever. A pinch while not broadcasting now changes the text size of the pinched tab only (every tab, including the other panes of a group, used to change with it; new tabs open at the last pinched size). `z2-session new --help` no longer opens a tab named "--help" (it prints the usage, and other unknown options are refused; put a name that starts with "-" after `--`). 1.0.286 to 1.0.290 were never built, and their changes are included here

**1.0.285 (versionCode 983)**: No user-visible changes

**1.0.280 (versionCode 978)**: No user-visible changes

**1.0.279 (versionCode 977)**: No user-visible changes

**1.0.276 (versionCode 974)**: No user-visible changes

**1.0.275 (versionCode 973)**: No user-visible changes

**1.0.274 (versionCode 972)**: No user-visible changes

**1.0.272 (versionCode 970)**: No user-visible changes

**1.0.271 (versionCode 969)**: No user-visible changes

**1.0.270 (versionCode 968)**: No user-visible changes

**1.0.269 (versionCode 967)**: No user-visible changes

**1.0.268 (versionCode 966)**: No user-visible changes

**1.0.267 (versionCode 965)**: No user-visible changes

**1.0.266 (versionCode 964)**: No user-visible changes

**1.0.265 (versionCode 963)**: No user-visible changes

**1.0.264 (versionCode 962)**: No user-visible changes

**1.0.263 (versionCode 961)**: No user-visible changes

**1.0.262 (versionCode 960)**: On rooted devices, opening a tab using the z2root execution engine while a chroot tab was running could change the owner of the device's `/dev`, `/proc` and `/sys` (and the SELinux label of `/dev`) to this app, which could make app installs and other operations hang (since 1.0.236). When files created in chroot are given back to the app, the device folders that chroot attached are no longer touched. The `/dev/shm` fix of 1.0.261 is now applied only when the space was actually prepared. A device that was already changed returns to normal after a restart

**1.0.261 (versionCode 959)**: No user-visible changes

**1.0.260 (versionCode 958)**: No user-visible changes

**1.0.259 (versionCode 957)**: No user-visible changes

**1.0.258 (versionCode 956)**: No user-visible changes

**1.0.257 (versionCode 955)**: No user-visible changes

**1.0.256 (versionCode 954)**: No user-visible changes

**1.0.255 (versionCode 953)**: No user-visible changes

**1.0.254 (versionCode 952)**: No user-visible changes

**1.0.253 (versionCode 951)**: No user-visible changes

**1.0.252 (versionCode 950)**: No user-visible changes

**1.0.251 (versionCode 949)**: No user-visible changes

**1.0.250 (versionCode 948)**: No user-visible changes

**1.0.249 (versionCode 947)**: No user-visible changes

**1.0.248 (versionCode 946)**: No user-visible changes

**1.0.247 (versionCode 945)**: No user-visible changes

**1.0.246 (versionCode 944)**: No user-visible changes

**1.0.245 (versionCode 943)**: No user-visible changes

**1.0.244 (versionCode 942)**: No user-visible changes

**1.0.243 (versionCode 941)**: No user-visible changes

**1.0.242 (versionCode 940)**: The app, z2root and the helpers used inside the OS can now be loaded on devices that manage memory in 16 KB pages (some devices with Android 15 or later). They were built for 4 KB pages, so on such devices the core of the app might not load

**1.0.241 (versionCode 939)**: No user-visible changes

**1.0.240 (versionCode 938)**: No user-visible changes

**1.0.239 (versionCode 937)**: No user-visible changes

**1.0.238 (versionCode 936)**: No user-visible changes

**1.0.237 (versionCode 935)**: Tabs opened with root chroot started in `/`; they now start in the home folder (`~`), like z2root tabs

**1.0.236 (versionCode 934)**: Closing a tab left its connection to the terminal (the pseudo-terminal) open inside the app; one more was left behind each time a tab was closed. This is fixed

**1.0.235 (versionCode 933)**: No user-visible changes

**1.0.234 (versionCode 932)**: No user-visible changes

**1.0.233 (versionCode 931)**: No user-visible changes

**1.0.232 (versionCode 930)**: No user-visible changes

**1.0.231 (versionCode 929)**: No user-visible changes

**1.0.230 (versionCode 928)**: No user-visible changes

**1.0.229 (versionCode 927)**: No user-visible changes

**1.0.228 (versionCode 926)**: Tabs can now be opened in a chosen OS from the command line, as in `z2-session new --os ubuntu`. It is the same as long-pressing + on screen; for `<OS>` write an id listed by `z2-session os` or the start of a name (`arch`, for example). An OS that is not installed is refused with a list of the installed ones (nothing is downloaded)

**1.0.227 (versionCode 925)**: No user-visible changes

**1.0.226 (versionCode 924)**: No user-visible changes

**1.0.225 (versionCode 923)**: No user-visible changes

**1.0.224 (versionCode 922)**: No user-visible changes

**1.0.223 (versionCode 921)**: No user-visible changes

**1.0.222 (versionCode 920)**: No user-visible changes

**1.0.221 (versionCode 919)**: No user-visible changes

**1.0.220 (versionCode 918)**: No user-visible changes

**1.0.219 (versionCode 917)**: No user-visible changes

**1.0.218 (versionCode 916)**: No user-visible changes

**1.0.217 (versionCode 915)**: No user-visible changes

**1.0.216 (versionCode 914)**: The terminal font Z2 Mono has taller lines. Its cells were wider than in other monospace fonts, so the `fastfetch` logo and text-drawn start-up art looked stretched sideways. Letter shapes and widths are unchanged, and box-drawing and block characters still join the lines above and below

**1.0.215 (versionCode 913)**: Edge panels and their editor now use the language chosen in the app. Before, with the app set to English or another language, panels and the editor (gestures, taps, command fields and so on) stayed in the phone's own language. Panels opened after changing the language follow it

**1.0.214 (versionCode 912)**: In the screen macros list, opening or closing a routine tree no longer makes the list flash back to the top for a moment. Reordering and refreshing also stay where you were

**1.0.213 (versionCode 911)**: Same as 1.0.212. The check that makes `read-colors` in screen macros refuse below Android 11 is now written in a form the build check (lint) recognises. Behaviour is unchanged

**1.0.212 (versionCode 910)**: When a USB serial connection is waiting for the device it remembered, the tab now names it, for example "waiting for Board in FS mode · 2e8a:0005". Before, it only said it was waiting for the USB device, so there was no clue why a different device did not connect. To use a different device, tap Forget in the connection's editor. Devices remembered by 1.0.211 or earlier get their name the next time they connect

**1.0.211 (versionCode 909)**: USB serial no longer raises the DTR / RTS lines on USB-UART bridge chips (CH340, CP210x, FTDI, PL2303). On boards such as the ESP8266 ones those lines drive reset and boot mode, and starting with them raised made the board reset over and over (about 50 times a second), so nothing could be read. CDC-ACM devices (Raspberry Pi Pico, …) still get them raised as before

**1.0.210 (versionCode 908)**: For serial over the network, when the other end cuts an established connection (for example the relay restarts), the tab now says the connection was lost instead of "cannot connect". It still reconnects every 3 seconds

**1.0.209 (versionCode 907)**: Serial now connects over the network too. In the connection editor, choose Network (TCP) next to USB and enter the address and port of a relay that passes a UART straight through over TCP. Put a Wi-Fi microcontroller next to a device and you can reach its console without walking over with a cable. If the connection drops the tab stays and reconnects every 3 seconds. The AI's serial tools work with it as they are. An example that turns a Raspberry Pi Pico 2 W into the relay is in `examples/pico-wifi-serial/`

**1.0.208 (versionCode 906)**: An AI connected over MCP can now use the serial tabs you opened (`serial_list` / `serial_read` / `serial_send`). It returns only what arrives after each send, so you can hand an AI jobs such as "read this switch's configuration" or "ask the microcontroller for its state". What the AI sends and what comes back appear in the tab. Choose Off (default), Read only, or Read and send under "AI and serial" in 📜 › Automation › AI

**1.0.207 (versionCode 905)**: In the screen-actions tab list, tapping the name of a macro that calls routines now opens and closes its tree too; the ▸ at its left alone was small and hard to hit

**1.0.206 (versionCode 904)**: While `call` has entered another macro, the stop bar and the notification show which macro's step is running, as in "› pad-round › pad-battle". Before, only the first macro's name was shown, so you could not tell where it was. In the screen-actions tab list, routines now sit as a tree under the macros that call them (open with ▸), so even many routines stay grouped by the macro you start. Only routines nothing calls are listed under "Unused routines" at the bottom

**1.0.205 (versionCode 903)**: Action macros can clean up when stopped. The shell command in the `cleanup=` header runs when the macro is stopped (stop button, notification or screen off), when a step fails and on a timeout; not when it finishes. It runs with the screen off too, so a server the macro started is reliably stopped. The command gets `Z2_ACTION_STATE` (cancelled, failed or timeout) and the macro's variables. In the form it is "Run when stopped". The list in the screen-actions tab no longer jumps back to the top each time routines are opened or closed or rows are moved

**1.0.204 (versionCode 902)**: Resident servers (sshd and so on) now start again on their own after an app update. Before, the update stopped them and they stayed stopped until you pressed Start. They come back only if they were running before the update; servers you stopped yourself stay stopped. When updating from 1.0.203 or earlier, start them by hand that one time

**1.0.203 (versionCode 901)**: Human-like input in action macros has been reworked. A drag (`drag`) now moves each given point separately. Before, the whole shape moved by one offset, so every point was still reached exactly. How far points move grows with the strength (about 8 px at 5, 32 px at 20). Drags also start and stop like a finger now: they used to start and stop at full speed, and now speed up from rest and slow to a stop at the end, easing a little at each point without stopping. The `jitter=speed,path,aim` header picks whether speed, line and landing points vary (all three by default; "What to vary" in the form). The speed-up and slow-down apply whatever is chosen. Add `exact` to the end of a coordinate step to keep that step's landing points exact ("Exact landing points" in the form). The `routine=on` header marks a macro that is only run from other macros with `call` (a routine). Routines are left out of the run bar and the edge panel pickers, and sit folded under "Routines" at the bottom of the list

**1.0.202 (versionCode 900)**: A terminal connected with `z2-session attach` now also gets the notice lines a tab prints (serial "cable unplugged" and "waiting for permission", SSH disconnects and so on). They used to show only on the phone, so from a PC attached to a serial tab you could not tell when the cable was pulled

**1.0.201 (versionCode 899)**: USB serial connections (experimental). Choose "Serial" under New in the connection list to talk to a microcontroller board, a router's management port, or a board's UART over a USB cable, with no Linux distro needed. CDC-ACM, FTDI, CP210x, CH340/CH341 and PL2303 are supported. The default speed is 115200, and data bits, parity, stop bits and flow control are under Details (8N1, no flow control by default). The connection remembers the first device you connect, so you are not asked again with two or more cables plugged in. Unplugging keeps the tab open, and plugging the same device back in reconnects it after Android's permission prompt. usb-serial-for-android 3.12.0 (MIT) is bundled for this and added to the OSS licence list

**1.0.200 (versionCode 898)**: Action macros gain `read-colors NAME X,Y …`. It reads up to 32 points from one capture and stores each point's `RRGGBB`, separated by spaces, in a variable. Colour conditions take a capture per term, close to a second each, so reading 30 points such as a game board took tens of seconds. Now the whole board is read at once and a shell step (`$Z2_VAR_NAME`) or `run-output` can decide what to do. The step editor's "Add step" gains "Read colours into a variable"

**1.0.199 (versionCode 897)**: `z2-notify` gains `-l` (`--low` / `--quiet`). The notification is posted quietly, with no sound, vibration or banner, and only shows in the shade and the status bar. Use it for notices nobody needs to be alerted to, such as a long-running macro leaving the command that stops it behind a "Copy" button. It has its own entry, "Terminal API (quiet)", in Android's notification settings, so you can change how it behaves separately from ordinary notifications

**1.0.198 (versionCode 896)**: You can now tell when a bundled macro has been updated. `z2-macro install` never overwrites a copy, so a fixed sample never reached people who already had it, and "differs" in `list` could not say whether you had edited it or the bundled one was newer. The bundled version you installed is now remembered, and `list` tells `update` (not edited by you, bundled one is newer) from `edited`. After an app update, one notification lists unedited copies with updates; run `z2-macro update` from its Copy button in a terminal tab and only the unedited ones are replaced. `z2-macro hold <name>` keeps one as it is, out of the notice and of updates (`unhold` to release; the list is `~/.z2term/macros/.hold`). A difference in language alone is not counted as an update. Copies installed in 1.0.197 or earlier are recognised from the next launch too, as long as you have not edited them

**1.0.197 (versionCode 895)**: Voice command gains web search. Say "search for Tokyo Tower", "look up …" or "google …" and the phone's default browser opens the results in a new tab. The site is Google by default and can be changed with `search_url=` in `~/.z2term/voice/config`. "phone number of …" still opens the map. Added to the word tables of all 14 languages and to "what can I say". If voice.sh is already installed, reinstall it with `z2-macro install -f voice` (`z2-macro diff voice` shows the difference first)

**1.0.196 (versionCode 894)**: The bar for choosing and running a macro gains ～ (human-like input on/off), so it can be chosen before the run starts. It starts from the chosen macro's `human=`, and the choice applies to that one run. The Screen actions tab gains "Keep the bar after the macro ends" (off by default, so the bar still closes). When on, the bar returns as the choose-and-run bar after the macro ends, so the same macro can be run again right away. The description of "Show a stop button over other apps" now says what ‖ and ～ do

**1.0.195 (versionCode 893)**: In AI app control, a press on an input field addressed directly by `id=…` or `text=…` instead of a number is now also saved as `tap ui`. It used to be saved as `click` and stopped the replay. The last screen read tells whether the target was an input

**1.0.194 (versionCode 892)**: In steps recorded from AI app control, a press on an input field stopped the replay with "UI element not found", because the macro step `click` cannot find input fields. Such a press is now saved as `tap ui`, which finds the field by ID and taps it with a finger (coordinates for a field without an ID). The "saving" section of the guide for AI now matches the current behaviour, where typing can be saved

**1.0.193 (versionCode 891)**: With `human=`, screen-action macros now `type` one character at a time with gaps (a little longer after a space or punctuation). Saving steps recorded through AI app control now keeps typing and Enter: they become a finger tap on the field followed by `type` / `enter` (appending text is still refused)

**1.0.192 (versionCode 890)**: Screen-action macros gain variables. `set NAME VALUE` stores, `add NAME NUMBER` adds, and the conditions `var NAME>3` / `var NAME=VALUE` compare. "Stop after 10 successes" or "tell me after 3 failures in a row" no longer need a shell. Variables start empty on every run and are shared with called macros; shell steps read them as `$Z2_VAR_NAME`

**1.0.191 (versionCode 889)**: Screen-action macros can pass values to a call. With `call tap-at 540 1200`, the called macro's `$1` and `$2` become those values (`$#` is their count), so one macro serves steps that differ only in coordinates or text. Shell steps get them as their own `$1`. `z2-action run NAME VALUE…` passes values to the first macro. Each call is checked with its values before the run starts. `$` followed by a digit outside shell text is now read as a value; rewrite text such as `text=$5` with a partial match

**1.0.190 (versionCode 888)**: Screen-action macros gain `try … else … end`. When a step inside fails (a missing element, a wait that times out, a failing shell command, a failure in a called macro), the rest is skipped, the `else` steps run and the macro carries on after `end`. Leave out `else` to simply carry on. A long loop no longer stops over one miss. Stopping, pausing, time limits and a locked screen still end the run. The editor's Add step offers "Add try (steps on failure)"

**1.0.189 (versionCode 887)**: Screen-action macros can type: `type TEXT` replaces the content of the focused input field and `enter` presses the enter key (password fields are refused). New `tap ui SELECTOR` finds an element and taps its centre with a finger, so it works in games and web pages where `click` does not. Input fields match by their hint, so tap the field, type and confirm can be written as is

**1.0.188 (versionCode 886)**: Screen-action loops can now end on a condition: `repeat until CONDITION` checks before each pass and stops once it holds, and `repeat 10 until CONDITION` runs at most 10 passes. `break` leaves the innermost loop at once. Element selectors gain partial matches, `text~=` / `desc~=`, for labels whose numbers change; AI app control accepts them too

**1.0.187 (versionCode 885)**: Human-like input now goes up to strength 20 (`human=20`); 11 and above move enough to miss their targets

**1.0.186 (versionCode 884)**: Human-like input gains a strength: `human=1`..`human=10`, larger numbers move more (`human=on` is 5). Drag corners no longer stay sharp: they are rounded along the path, and speed waves within segments and slow hand drift were added. The "Human-like input" row in the form editor takes a strength from 0 to 10

**1.0.185 (versionCode 883)**: Drags (`drag`) with `human=on` now look like a finger. Segments used to stay straight, so corners such as an inverted V looked mechanical; now every given point is still passed, but each segment bows a little, the finger slows near corners and corners are slightly rounded. The screen-actions tab gains "Show the trail of operations": like AI app control, it draws where a macro presses and the lines it traces (human-like movement included)

**1.0.184 (versionCode 882)**: Screen-action macros gain `human=on`: taps land slightly off each time, swipes bow a little and start and stop slowly, and drags and `wait` vary their timing a little. ～ on the stop bar switches it while running, and the "Human-like input" row in the form editor flips on / off

**1.0.183 (versionCode 881)**: Screen-action macros gain `watch CONDITION call NAME`, which watches the condition until its block ends and, when it holds, calls that macro as an interruption before returning to where it was. A waiting step is cut short and redone afterwards; taps and shell commands finish first. `run-output SHELL` was added too: the steps a program prints on standard output are checked and executed in place, so work such as reading a board and deciding the moves can become a macro without an AI

**1.0.182 (versionCode 880)**: Screen-action macros can now decide from what is on screen. `if` conditions can test whether an element is shown (`ui text=OK`), the colour of a screen point (`color 540,1200=green` or `=#33aa55`) and a shell exit status (`command …`), and `|` joins alternatives. New `wait-until MS CONDITION` waits until a condition holds and `wait-while MS CONDITION` waits while it holds; 0 ms waits up to the macro's own limit. Reading the screen needs no per-app permission, and the AI control screen now says that z2-action is outside those permissions

**1.0.181 (versionCode 879)**: Screen-action macros can now carry a comment after a step (`wait 800  # until the screen opens`). It starts at a `#` that follows whitespace and is followed by whitespace or the end of the line, so text such as `text=#5` and the shell text of `command` lines are unchanged. Text editing shows comments in grey and `repeat` `if` `else` `end` `call` in the accent colour, and the **# Comment** button comments out the selected lines or restores them. Editing a step through the form keeps its trailing comment

**1.0.180 (versionCode 878)**: Eight hours after the app started, SSH tabs dropped while the screen was off, and resident servers stopped answering from outside. What keeps the device from sleeping with the screen off ran out after 8 hours and was never taken again (the resident notification stayed up). It now renews itself before it runs out for as long as the app stays resident. With low-power mode on it is still not used

**1.0.179 (versionCode 877)**: Connecting a PC's AI to z2term over SSH got no answer to any call. When SSH runs a single command, the search path (PATH) lacks the folder of the helper z2-ui uses to talk to the app, so it was not found. z2-ui now adds its own folder to the path

**1.0.178 (versionCode 876)**: Fixed the registration commands in "Teach z2term to your AI". The Claude Code ones now add `-s user` so the AI finds z2term from any folder (without it, only in the folder where it was registered). The PC ones give `z2-ui` as a full path so it is found over SSH, and there is now a Codex line for the PC too

**1.0.177 (versionCode 875)**: Split screens can now mix rows and columns. Long-press a pane title and drag it to the edge of another pane; let go and it sits on that side (let go in the middle to swap). Tabs in the tab bar can be dragged onto a pane the same way and join the group on screen; dropped on a single ungrouped tab, the two become a new group. Before you let go, the place it will take is shaded green, and each divider can still be dragged

**1.0.176 (versionCode 874)**: You can now teach z2term to an AI that runs commands (Claude Code, Codex and the like). In 📜 › Automation › AI, tap a registration command under "Teach z2term to your AI" to copy it and run it once on the AI side (there is also an SSH command for an AI on a PC). The connected AI looks up only the sections it needs in the English user docs bundled with the app. The note sent when an AI connects is now short, and the app-operation tools are hidden while AI app control is off, so every conversation uses much less. The screen also shows when an AI last connected

**1.0.175 (versionCode 873)**: The 📡 broadcast can now be driven from the command line. `z2-session group broadcast start <group>` starts it (`--on` sends from the start), `on` / `off` switches sending, `stop` ends it, and `status` prints the current state. `tab <tab>... on|off` decides per tab whether input reaches it. A macro can now open tabs, connect them to servers, group them and start broadcasting, and `z2-when` can launch it

**1.0.174 (versionCode 872)**: SSH tabs no longer get cut when left idle, which happened mostly on mobile data. An SSH tab is silent while you are not typing, so the carrier's shared exit (NAT) or routers on the way discarded the connection as unused. Tabs now send a small keepalive every 15 seconds, for every destination. If the other side does not answer for 45 seconds (3 in a row), the tab treats the connection as lost and closes it.

**1.0.173 (versionCode 871)**: Settings now has "Do not wrap long lines" to choose the standard behavior (off at first). Changing it updates every terminal tab and carries over to new tabs and later launches. No line wrap and Wrap lines in the tab long-press menu now switch only that tab temporarily and are not saved.

**1.0.172 (versionCode 870)**: No line wrap and Wrap lines now apply to every terminal tab. Your choice is saved, so new tabs and later app launches keep it.

**1.0.171 (versionCode 869)**: The terminal can now be shown without line wrapping. Long-press a tab and let go without moving, then choose No line wrap or Wrap lines to switch that tab (wrapping is on by default). The menu on a group pane title has the same entry. With wrapping off, swipe sideways to move left and right. Typing brings the view to the cursor. Full-screen programs still use the screen width. Lines already on screen keep their shape when you switch.

**1.0.170 (versionCode 868)**: While broadcasting, a pinch now changes the text size only in the tabs that receive your input. Unticked tabs stay as they are. With the 📡 switch off, or when you pinch in an unticked tab, only that tab changes. Each tab scales from its current size by the same ratio, so pinch to the minimum or maximum to make them match. Outside broadcast, a pinch still changes every tab. The text size slider in Settings makes every tab the same size.

**1.0.169 (versionCode 867)**: After switching the app language, messages such as "Starting …" in new tabs stayed in the previous language. They now follow the new language right away, as do toasts, notifications and other text created outside the main screen.

**1.0.168 (versionCode 866)**: Punctuation and symbols no longer come before words in the predictive candidate bar. When nothing is typed, the bar shows words you confirm often, then set phrases, then symbols. Next-word candidates after a commit also list words first.

**1.0.167 (versionCode 865)**: Three fixes. (1) The Copy button is hidden while you drag a selection, so it no longer shows up in the magnifier. It returns when you lift your finger. (2) Shells that cannot receive a paste as one block, such as Alpine's default ash, run a multi-line paste line by line. The bar shown before pasting now says so. (3) Typing きかない now offers 効かない. The conjugated forms of きく also offer 効く, 利く, 聴く and 訊く.

**1.0.166 (versionCode 864)**: More predictive input candidates (with Settings → Japanese input → "Predictive input" on). Common words now appear from the first character of a reading. The common-word table grew from about 17,000 to 50,000 entries and includes conjugated forms, such as わかりました for わかりま and 連絡します for れんらく. Right after a commit, next words now include likely continuations as well as words you typed there before (が and を after 問題, します after お願い). Predictive input stays off by default.

**1.0.165 (versionCode 863)**: Set phrases now rank lower in predictive input. While typing they follow common words and your own words. When nothing is typed, the bar shows punctuation, then words you confirm often, then set phrases.

**1.0.164 (versionCode 862)**: `z2-alarm` now accepts seconds: `z2-alarm at 12:34:56 name` and `z2-alarm daily 07:00:30 name` (a time with seconds used to read the seconds as the minutes). `z2-alarm in` no longer always fails when no OS is installed. Android action macros can run without a time limit using `timeout=0`; the 10000-instruction limit is lifted too, and `z2-action run` / `wait` wait until the run ends. Stop such a run with the stop bar, the notification or `z2-action stop`.

**1.0.163 (versionCode 861)**: Double-tapping a group in the tab bar now closes the whole group (all of its tabs); before, a group did not close on a double-tap. If something is running in any of its tabs, you are asked first, as with a single tab. A group does not close when there is no tab outside it (just as the last tab does not close).

**1.0.162 (versionCode 860)**: Fewer ways into groups. A tab's long-press menu now only renames it, a group's only renames or ungroups it, and long-pressing the 📡 switch no longer opens the editor. Groups are arranged in the editor, which is the same whether opened from 📡 or from long-press GUI → "Edit groups…": you can just arrange and close, or press "📡 Start broadcast". During broadcast, the GUI button's long-press offers "📡 Stop" as well.

**1.0.161 (versionCode 859)**: While attached to a tab with `z2-session attach` (from a PC, for example), what you type there now follows the broadcast rule too: with broadcast ON and that tab ticked, it reaches every ticked tab. Cursor keys are rebuilt for each receiving tab.

**1.0.160 (versionCode 858)**: The group editor now lets you choose each group's direction (top / bottom or left / right). The two choices sit under the group name, with the chosen one framed in green. Top / bottom is the default.

**1.0.159 (versionCode 857)**: Three broadcast fixes. (1) Sending to tabs not on screen raised "waiting for input" notifications whenever their shells rang the bell (for example ⌫ at the start of a line); a bell right after input reached the tab is a reply to what was typed and is no longer reported. (2) During broadcast every receiving pane was yellow, making it hard to see which pane you were typing in; that pane now always has a thick green frame and a tinted title. (3) A group with only one tab is now shown as a group, with a tick box on its title, so it can join a broadcast.

**1.0.158 (versionCode 856)**: Fixed SSH sessions opened from "Connect" dropping after a while. Several threads were writing keys you typed in quick succession to the SSH connection at once, corrupting what was sent, and the server closed the connection. A tab's input is now sent one piece at a time, in the order typed. Also fixed a `%` left at line ends with zsh in tabs opened from "Connect": the screen width did not reach the server during connecting, so it stayed at 80 columns; the width is now sent again once connected.

**1.0.157 (versionCode 855)**: Fixed "… is waiting for input" notifications for panes that are on screen in a group. Only the focused tab counted as looked at, so another pane beside it ringing the bell (for example after a broadcast deleted too far) raised a notification. Every pane on screen now counts as looked at, and its notification is cleared.

**1.0.156 (versionCode 854)**: Broadcast now reaches across groups. Typing in a ticked tab sends to every ticked tab **in any group** (before, only within the group of the tab you typed in). Groups are there to split tabs that do not fit on one screen. Starting ticks the terminal tabs of every group. Tabs in no group do not receive.

**1.0.155 (versionCode 853)**: While a group is shown, the toolbar ⚪ now turns the log on or off for the whole group. On starts recording every terminal tab of the group and shows 🔴 on each pane title (press it to pause ⚪ / resume 🔴 that pane alone). Off ends every recording and the pane buttons disappear. Pane buttons appear only while the log is on.

**1.0.154 (versionCode 852)**: Group pane titles now have a log button for each tab (left of the expand button). ⚪ means not recording or paused, 🔴 means recording. Pressing it switches between recording and paused, and resuming from pause appends **to the same file** (the toolbar ⚪ still starts and stops a recording, and resumes when pressed while paused). Log files are now also **created when there is first something to write**: starting a recording and stopping it before anything appears leaves no empty file. This applies to tabs outside groups too.

**1.0.153 (versionCode 851)**: Pinching the tab bar now actually changes the width of tabs and groups. It used to change only the width limit, so short names (such as "Group 1") did not change. After a pinch every tab and group has the same width (a group's count, `·4`, stays outside it). Until you pinch, widths follow the names as before.

**1.0.152 (versionCode 850)**: Fixed the zoom hint at the bottom of the full-screen SFTP image preview falling off the screen (the same cause as the group editor in 1.0.150).

**1.0.151 (versionCode 849)**: Changed how the broadcast 📡 appears. It is hidden to the right of + / 🖥; sliding left on + / 🖥 pulls it in from the right edge with your finger (+ / 🖥 move left by the same amount). Let go with more than half of it out and it opens fully, otherwise it slides back. Once open it hides when pressed or after 4 seconds; sliding right closes it too.

**1.0.150 (versionCode 848)**: Fixed the bottom row of the group editor ("Close", "Start with this" and so on) falling off the bottom of the screen. Broadcast can now also be started with "📡 Start broadcast" when the editor is opened from "Edit groups…" in a tab's long-press menu.

**1.0.149 (versionCode 847)**: `z2-session` can now manage tab groups. `z2-session group list` lists them, `group new <name> <tab>...` makes one, `group add` / `group remove` move tabs in and out, `group delete` ungroups and `group show` puts a group on screen. `group send <group> <text> --enter` types the same command into every terminal tab of the group and runs it (it goes to the named group regardless of the on-screen broadcast ON/OFF; without `--enter` it only types). `z2-session list` gains a 6th column with the group name (the first five columns are unchanged).

**1.0.148 (versionCode 846)**: Pinching with two fingers on the tab bar now widens or narrows every tab and group at once. Spread to show longer names, pinch in to fit more tabs. The width ranges from 48 to 200dp and the number of characters shown follows it (the previous 12 characters correspond to 84dp). The width is kept for next time. One-finger scrolling, taps and long presses work as before.

**1.0.147 (versionCode 845)**: Input can now be sent to several tabs of a group at once (broadcast). Slide left starting on + / 🖥 at the right end of the tab bar and a 📡 button appears (it hides when pressed or after 4 seconds). It opens the group editor: choose a group and press Start with this. Every terminal tab of the group is ticked, and a 📡 switch stays in the tab bar: tap for ON / OFF, long-press to rearrange the group. While ON, what you type in a ticked tab reaches every ticked tab of that group; typing in an unticked tab, or while OFF, reaches that tab alone. Receiving panes are framed in the warning colour (the theme's yellow) and the switch shows how many tabs receive. Keys, toolbar keys, pasting (also from the history), snippets, voice input and input from the Android keyboard and a physical keyboard are sent; text still being converted, scrolling, taps and mouse, the search box, `z2-session send` / `key` and automation rules are not. Cursor keys and pastes are rebuilt for each receiving tab's own state. Tabs that have not started and GUI tabs receive nothing. The confirmation for multi-line pastes shows how many tabs receive it. Broadcast starts OFF (change it with "Start broadcasting ON" in ⚙ Settings). To stop, slide left again and press "📡 Stop".

**1.0.146 (versionCode 844)**: Tabs can now be put in groups. A group of two or more tabs takes one entry in the tab bar (with a count, such as `Work ·3`); tapping it stacks its tabs top to bottom (or side by side). Tap a pane to type there, drag a divider to resize, and long-press a pane title and drag to reorder. The button at the right end of a title, or a double-tap on the title, shows only that pane; press it again to return to the group. Long-pressing a tab and letting go without moving opens a menu: rename, add to or leave a group, and Edit groups…. Edit groups… lists every group on the left and the tabs in no group on the right: tap to move a tab in or out, long-press and drag to reorder (the selected group has a green frame). How many tabs one group holds is set in ⚙ Settings under "Tabs per group": 4 by default, up to as many as fit with each pane keeping at least 4 rows with the keyboard open (at most 8). Groups last while the app is running. The tab you pick from a long-press on 🖥 now joins the current tab's group too.

**1.0.145 (versionCode 843)**: Restoring a font from a backup with the same name as the font in use now shows the restored font right away. Before, the previous font stayed until the app was reopened.

**1.0.144 (versionCode 842)**: Imported fonts are now included in backups. After restoring, your imported fonts are usable as before. A font with the same name is replaced by the one in the backup. The confirmation shown before restoring also lists the number of fonts.

**1.0.143 (versionCode 841)**: You can now add your own font files for the terminal. In Settings → "Font family", tap "Import a font file" and pick a TrueType / OpenType font (.ttf / .otf / .ttc); it appears after the bundled fonts and is switched to. Remove it with "Remove" in the same place. The terminal makes every character as wide as "M", so pick a monospaced font. Imported fonts are not included in backups. Also fixed: adding SMB to an SSH destination filled the SMB host with localhost when the SSH host was still empty. SMB cannot connect through localhost, so the host is now left empty and the SSH host is used when connecting. Saved SMB services whose host is localhost behave the same way.

**1.0.142 (versionCode 840)**: Duplicated keyboard faces can now be removed with "Delete" right in the face list in Settings. Before, you had to open the editor and press "Delete this layout" at the bottom. A confirmation appears first. Built-in faces have no Delete button.

**1.0.141 (versionCode 839)**: The key layout editor now has ↶ (Undo) and ↷ (Redo) next to "Multiple selection". A wrong change to a key, or a reset of the whole layout, can be stepped back one action at a time. A burst of typing or one slider drag is undone in a single tap. The history lasts while the editor is open.

**1.0.140 (versionCode 838)**: Japanese predictive input is now a choice in Settings → Japanese input → "Predictive input". **It is off at first**, and while off, candidates appear only while you type, as in 1.0.136. When on, you get the prediction of 1.0.137 to 1.0.139 (completions while typing, the switch on Convert, next words after a commit) plus the following. While a Japanese face (kana or romaji, including duplicated faces) is open, the candidate bar's space stays reserved, so the bar no longer covers the line you are typing and the terminal does not move when it appears or disappears. Set phrases such as ありがとうございます and よろしくお願いします appear as completions. Whenever nothing is typed (right after opening, after Enter, ⌫ and so on), the bar shows punctuation such as 、。？！…, set phrases and words you confirm often. The 1.0.139 "Next-word prediction" setting is folded into "Predictive input".

**1.0.139 (versionCode 837)**: Japanese input now works like common phone keyboards. While you type, the candidates include more of the longer words that continue the reading (開発 and 開始 for かい). Pressing "変換" switches the list to words that match the reading exactly (会, 回, 解, 買い …); before, both showed the same list. Right after you confirm a word, the next words now appear without typing anything: words you have typed after it before (お願いします after よろしく). Tap one to enter it; typing or pressing a key closes them. Turn it off with Settings → Japanese input → "Next-word prediction". Also fixed: with an imported user dictionary, rare dictionary words (廻乾就湿 for かい) came first while typing and common words did not appear.

**1.0.138 (versionCode 836)**: Fixed completions for a partly typed reading sometimes leaving out common words. On readings where you had used many phrases before, those filled every completion slot, so かい never showed 開発 or 開始. Now at most one of your earlier phrases comes first and the rest of the slots go to common words; your other phrases still appear further back in the row. Whole sentences you typed earlier (such as 改善出来ないでしょうか？) are no longer offered as completions; they still apply when you type the whole reading.

**1.0.137 (versionCode 835)**: Japanese input now offers completions for a partly typed reading. Once two or more characters are typed, words starting with that reading appear from the second candidate: 仕事 for しご, 新しい for あた, 開発, 開始 and 会社 for かい, with common words first. Phrases you have used before come ahead of those. The first candidate is now the conversion of the reading as typed (previously, phrases you had used were listed before it). The word order comes from written text, so greetings and other set phrases are still weak.

**1.0.136 (versionCode 834)**: Japanese conversion now handles place and personal names inside sentences. とうきょうへいきます gave 当供へ行きます, おおさかしゅっしんです gave 多さ化出身です and たなかさんにでんわする gave 他中三二電話する; these now give 東京, 大阪 and 田中さん. The 724 most common names are covered. Words normally written in hiragana are also turned into kanji less often: 待って下さい, 宜しくお願いします, 時間が無いので and 走って行く now come out as 待ってください, よろしくお願いします, 時間がないので and 走っていく.

**1.0.135 (versionCode 833)**: Japanese conversion now puts the commonly used word first among words with the same reading. みずをのむ gave 瑞を飲む, そうじをする gave 相似をする, たかいやま gave 高いヤマ, へやのなか gave 部屋のなか and もじがよめない gave 文字が讀めない; these now give 水, 掃除, 山, 中 and 読めない. Word frequencies were counted in Wikipedia text and rarer words are moved back. Conversions you have taught it still take priority. Homophones of different parts of speech (加味 and 紙 for かみ, for example) and place and personal names inside sentences are not fixed yet.

**1.0.134 (versionCode 832)**: Japanese conversion no longer ranks odd spellings first inside sentences. でんわをかける became 電話を×, せんたくをする became 選択をスる, かえってきた became カエってきた, あがる became アガる and いちまんえん became １万円. Symbol-only words and words mixing katakana with hiragana now come after the ordinary word when one exists for the same reading. They stay in the candidate list and can still be chosen.

**1.0.133 (versionCode 831)**: The shade characters in the "Z2 Mono" font (░ ▒ ▓, used for the empty part of gauges and the like) are now drawn as diagonal lines instead of fine dots. The pattern stays visible at small sizes, and the lines continue unbroken when the characters are placed side by side.

**1.0.132 (versionCode 830)**: Some full-screen commands left stray text such as "5;1u" on screen at startup; this is fixed. The terminal read only part of a keyboard-setup sequence the command sends and printed the rest as text.

**1.0.131 (versionCode 829)**: When VNC is added to a host, the initial port and the hint in the port field are now **5900**, the VNC standard, instead of 5901. Ports of saved hosts are not changed.

**1.0.130 (versionCode 828)**: The "Z2 Mono" font gains symbols that often appear in terminals: arrows (← → ↑ ↓ ↻ and so on), check marks and crosses (✓ ✗ and so on), dots, dashes and quotation marks (· • … — “ ” and so on), the marks that lead a prompt or a reply (❯ ⏺ ⎿), the marks that alternate while waiting (✳ ✻ and so on), checkboxes and the warning sign (☐ ☑ ☒ ⚠), and the 256 Braille patterns (used by dot spinners and dot-drawn graphs). These used to come from the system font, so their weight and size did not match the letters. Also, `|` `[` `]` `{` `}` no longer stick out slightly beyond the row.

**1.0.129 (versionCode 827)**: The geometric shapes in the "Z2 Mono" font (● ○ ■ □ ▲ ▶ ◆ and so on) are larger. The ones added in 1.0.128 looked small next to letters, so they now use the full width of one character. ◯ is a size larger still.

**1.0.128 (versionCode 826)**: The "Z2 Mono" font gains box-drawing characters (─ │ ┌ ╔ ╭ and so on, 128 in all), geometric shapes (● ○ ◯ ■ □ ▲ ▶ ◆ and so on, 53 in all) and the play / pause marks (⏵ ⏸). Box lines now join the lines in the neighbouring cells with no gap, so frames and tables close cleanly. Circles and squares fit the width of one character and no longer overlap the next one. All of these used to come from the system font, so lines broke, sizes did not match, or a missing character showed as "□".

**1.0.127 (versionCode 825)**: With the "Z2 Mono" font, pictures drawn from block characters (such as the logo a command shows at startup) were distorted; this is fixed. Z2 Mono now has the block characters itself (▀ █ ▛ and so on, 32 in all), and each one exactly fills a character cell. They used to come from the system font, whose size did not match the cell, leaving gaps and steps between blocks. Letters, digits and symbols are unchanged.

**1.0.126 (versionCode 824)**: Tapping the "Last spoken" notification now opens **the list of earlier replies**: newest first, with date and time, up to the latest 50. Earlier replies can be read again after talking to it several times. "Clear history" in the title bar deletes the list. It stays inside the app and goes neither to shared folders nor into backups.

**1.0.125 (versionCode 823)**: Spoken replies (voice commands and anything else read out by `z2-say`) can now be read with the volume down. The notification used to appear only while speaking and vanish when it finished, so without sound you could not tell what had been said. When speech finishes, what was said now stays in a "Last spoken" notification. Tap it to open the full text in the viewer, so even a reply too long for a notification (an AI answer, say) can be read to the end. Only the latest one stays, and you can swipe it away. Nothing stays when you used "Stop".

**1.0.124 (versionCode 822)**: The F-Droid build no longer crashes when you tap "Download and install" after "Check for updates" in Settings. The F-Droid build lacks the permission in-app updates need, so wherever it was installed from, the update section now only says to update it from where it came from, and never compares it with the GitHub release (F-Droid catches up a little later, so the comparison announced a "new version" that could not be installed from there). `z2-update` refuses in the same way. Also, the "You can use the Android system shell" notice shown above the terminal while no OS is installed can now be closed with ✕, and it stays closed. To install an OS later, use the notice at the top of Settings (it stays until an OS is installed) or Settings › Linux environment.

**1.0.123 (versionCode 821)**: z2term's screen is no longer rebuilt when a foldable is folded or unfolded, when it goes into split screen or when its window is resized. Until now the screen flickered and open sheets, half-typed text and the scroll position were reset (running shells were not lost).

**1.0.122 (versionCode 820)**: Copied **images and files** now show up in the built-in keyboard's paste pad (📋) and in the clipboard history. Until now they appeared only as a `content://…` string, and pasting one gave neither an image nor a file. Images are shown as a small picture, everything else by name and size. What picking one does depends on where it goes.
- In the **terminal**, it is placed in `~/z2term-inbox/` in your home and its path is typed in. This is the same folder that files shared to z2term land in. The 📋 button in the toolbar now does the same.
- In **another app's input field** (with z2term chosen as the input method), the image or file itself is handed over. If the field cannot take it, nothing is inserted and a short message says so.
- One copy can hold up to 64 MB and 16 items, and the whole history up to 256 MB. Beyond that the oldest ones go. Deleting a row also deletes the image or file captured for it (what was placed in `~/z2term-inbox/` stays).
- **Pinning** is added. **Long-press** a row in the paste pad or the clipboard history and it stays at the top. Use it for things you paste again and again, such as an address or an email address. A pinned row is not removed by the 50-entry limit or by Clear (🗑 in the pad). Its right edge shows 📌 instead of ✕; tap 📌 to unpin (to delete it, unpin first, then ✕). The 🔒 rows that clear themselves after 30 seconds cannot be pinned.

**1.0.121 (versionCode 819)**: **Vietnamese** is added: the app screens, the help and messages of the `z2-*` commands, the notes in the sample macros and the voice-command word table. Pick it under Settings › Language. Voice commands also catch phrases heard with a Vietnamese capital (Đ or a toned vowel) at the start. The reminder macro no longer uses its notification button names unquoted (in a language whose names contain a space, the whole macro would have stopped working).

**1.0.120 (versionCode 818)**: **Turkish** is added: the app screens, the help and messages of the `z2-*` commands, the notes in the sample macros and the voice-command word table. Pick it under Settings › Language; phones set to Turkish from Cyprus get it too. Two voice-command fixes come with it: a Turkish phrase heard with a capital I at the start no longer misses the word table, and a weekday whose name contains another one (Turkish cumartesi, Saturday, contains cuma, Friday) is no longer mistaken for it.

**1.0.119 (versionCode 817)**: The reminder macro (remind.sh) forms “every 19:00” and “every wed 19:00” failed with “cannot read the time” whenever the app language was neither Japanese nor English; fixed. The description of “Show a stop button over other apps” in the settings now matches what the bar does: when the macro touches under it, the bar turns faint and lets the touch through instead of hiding (the behaviour since 1.0.113).

**1.0.118 (versionCode 816)**: **Russian** is added: the app screens, the help and messages of the `z2-*` commands, the notes in the sample macros and the voice-command word table. Pick it under Settings › Language; phones set to a regional Russian (Ukraine, Kazakhstan and so on) get it too. No Cyrillic keyboard layout is bundled, so switch to your OS input method to type Russian.

**1.0.117 (versionCode 815)**: Learning history and User dictionary in the settings now sit together in a “Japanese input” group, since both are used only for Japanese input. Tap the heading to open or fold it. When Japanese input is not available (the app language is not Japanese and the Japanese faces, kana and romaji, are off), the group starts folded. The app language alone never hides it: with any display language you can turn on a Japanese face and type Japanese. With the faces off, opening the group still lets you review and delete registered dictionaries and learned words. Inside the group, “Japanese IME learning history” is shortened to “Learning history”.

**1.0.116 (versionCode 814)**: The stop bar and the macro chooser bar now return to their place after being shifted to stay on screen. A bar that moved up when its list opened, or left for long text, used to stay there after the list closed or the text got shorter. The shift is now worked out each time from where you placed the bar (top right if you have not moved it).

**1.0.115 (versionCode 813)**: Progress on the stop bar that does not fit even at full screen width (for example several nested repeats) now scrolls instead of being cut with "…". It rests at the start for 1.2 seconds, scrolls left, rests at the end for 1.2 seconds and returns to the start, repeatedly. Text updates as steps advance do not restart the scroll. Progress that fits does not move.

**1.0.114 (versionCode 812)**: With long progress on the stop bar (for example several nested repeats), ‖ and ■ on its right were squeezed and cut off, which made them hard to press. Android first measures an overlay window that wraps its content at a dialog width of about 320dp, so the long progress took the space first and nothing was left for the buttons. The bar now measures its own size with the screen width as the limit, so the buttons always keep their full size. When the progress does not fit the screen width, only its end is shortened with "…".

**1.0.113 (versionCode 811)**: Two fixes to the stop bar (shown during action macros and AI operation).
- After 1.0.112 the progress still ended in "…" when the bar sat at the right edge of the screen. Android cuts this bar at the screen edge, so a bar at the right edge could not grow to the right and kept its cut width. The bar now measures its new width first whenever its text changes, and moves left until that width fits before it is drawn.
- When a macro or AI finger passes under the bar, the bar no longer disappears. It turns faint and stays visible; meanwhile it cannot be pressed and the finger goes through to the app below. It returns to full strength 700 ms after the gesture.

**1.0.112 (versionCode 810)**: The progress on the action macro stop bar ("pass 1/6 · step 2/4" and so on) was cut off with "…" because its width had a cap. It is now shown in full, and when the bar grows it moves itself back inside the screen.

**1.0.111 (versionCode 809)**: An action macro's `launch` now waits until the launched app is in front before the next step (up to 10 seconds). It used to move on as soon as the launch was requested, so on a slow start the next scroll or tap took the screen behind as its target and stopped with "Target application changed" once the app arrived (the Settings app once took 1.7 seconds, longer than the macro's `wait 1200`). If the app is not in front within 10 seconds, the step fails.

**1.0.110 (versionCode 808)**: ■ on the bar shown while the AI operates an app now ends the current task without turning AI operation off. It used to act like the notification's Stop and switch AI operation off, so it had to be turned back on in the settings every time. ■ now stops the current move, answers the AI's next call once with `ended` (the user ended the task) so it finishes, and removes the bar and the notification. AI operation stays on for the next task. The emergency stop that also turns it off remains in the notification's Stop and the setting.

**1.0.109 (versionCode 807)**: The notification shown while the AI operates an app was folded into the "Silent" section together with z2term's other ongoing notifications (for example "z2term 3"), so Resume and Stop took two expansions to reach. Like the action macro notification (1.0.95), it now appears in the regular section, still without sound or vibration. Its notification channel is recreated (if you had turned the old one off, turn it off again).

**1.0.108 (versionCode 806)**: Right after an update, for example, an action macro could wait 5 seconds and fail to start with "could not find the screen behind z2term". The app in front was known only from the notice sent when the screen changes, so after the accessibility service restarted it stayed unknown until the app in front changed. A window whose app is not known yet is now read directly once and remembered. z2-ui uses the same lookup for its target app.

**1.0.107 (versionCode 805)**: Pulling the command sheet down from the Screen actions list made it shake. The list moves down with the sheet, so the finger seemed to travel back, and the sheet alternated between following the finger and backing off. The finger is now measured against the screen.

**1.0.106 (versionCode 804)**: Since 1.0.105, in the Screen actions tab the command sheet could be pulled down to close only from its handle at the very top: the pull left over once the content reached its top never reached the sheet. As in the other tabs, pulling down on the content now closes the sheet when the content is at its top (while editing it still does not close, to keep unsaved changes).

**1.0.105 (versionCode 803)**: In Command list → Automation → Screen actions, the macro editor did not scroll, leaving its lower part out of reach. This screen is drawn with Android Views embedded in the sheet, and the sheet's own drag (pulling it to close) took every vertical drag before the editor saw it. The editor now takes the finger as soon as it touches; pulling down further at the top still moves the sheet.

**1.0.104 (versionCode 802)**: The bar for choosing and running a macro (`z2-action pick`) gets its own icon: a large ▶ with three lines beside it. An edge panel item with an empty icon field shows it automatically (and an empty label becomes "Action macro"); a tile gets it automatically too. The drawing is added as "macro" at the end of the `z2-icon` list and the icon picker, so other items can use it as well.

**1.0.103 (versionCode 801)**: While AI app control (z2-ui) is paused or stopped, action macros can no longer operate z2term's own screen. An AI with a shell could otherwise save a macro that presses Resume in z2term's settings and lift the user's pause by itself. A macro that tries to tap, swipe, scroll, send a key or operate an element on z2term's screen in that state fails at that step; macros on other apps run as before. After Stop, the restriction lasts until AI operation is turned on again.

**1.0.102 (versionCode 800)**: A bar to choose an action macro and run it. Put `z2-action pick` on an edge panel or a tile ("Action macro: choose and run" in the item editor's macro list); pressing it shows a bar over the current app. Open the list with "name ▾", choose a macro, run it with ▶, or close with ×. The last choice is remembered. Once the run starts the bar turns into the stop bar (‖ ■ and progress) and closes when the macro ends, so one edge icon covers every macro. AI app control (z2-ui) now shows the same ‖ ■ bar too, because the notification's Stop can be out of reach while the AI keeps operating. The bar is shown while the ongoing notification is, and can be turned off in Command list → Automation → AI ("Show a stop button over the app", on by default). Pulling down the notification shade also pauses the AI (except while it waits for an approval). The bar ignores the AI's own taps.

**1.0.101 (versionCode 799)**: `z2-action resume` now answers once it knows whether the run continued. It used to return as soon as the request was taken, still showing `"state":"paused"` while it waited. Now it returns `"state":"running"` with exit status 0 when the run continued, or `"state":"paused"` with a non-zero exit when no screen to operate appeared within 5 seconds, so a shell macro can branch with `if z2-action resume; then …`.

**1.0.100 (versionCode 798)**: While an action macro scrolled, the stop bar shown over other apps stayed hidden wherever it was placed: the whole column from top to bottom was treated as the finger path, so on a phone the bar always overlapped it. It now hides only when the line a finger is really placed on (60% of the window height) crosses it, and not at all when the scroll needs no finger. The macro list in Command list → Automation → Screen actions also gains Reorder: each row turns into ↑ ↓ and every press saves the order, which `z2-action list` follows too.

**1.0.99 (versionCode 797)**: The switches in the Screen actions tab and the edge panel settings are back to their shape before 1.0.98.

**1.0.98 (versionCode 796)**: Moved the “Reset settings” button from “About this app” to “Maintenance” in ⚙ Settings. The Maintenance description already listed resetting settings, but the button lived elsewhere; it now sits with Reset terminal and the other operations that cannot be undone. The switches in the Screen actions tab (“Show a stop button over other apps”) and in the edge panel settings now have the same shape as the other settings switches, with an outline while OFF, so OFF reads as clearly as ON.

**1.0.97 (versionCode 795)**: Added `z2-action pause [RUN_ID]` and `z2-action resume [RUN_ID]`, the same pause and resume as the notification and the floating bar, for shell macros and `z2-when`. `resume` waits up to 5 seconds for a screen other than z2term to settle in front, so when typing it in z2term, switch to the screen to operate meanwhile.

**1.0.96 (versionCode 794)**: Action macros can now be **paused and resumed**. Pulling down the notification shade during a run used to end it as a failure (“Cannot identify the foreground screen to operate”), and the notification vanished with its Stop button. Now the run pauses on the spot and the notification offers Resume and Stop macro. Closing the shade does not restart it; Resume closes the shade and continues once the target screen has settled. A step cut off midway is sent again from its start. The floating bar gains ‖ (pause), which turns into ▶ (resume) while paused, and the Screen actions tab has a Pause/Resume button. The macro's time limit does not run while it is paused.

**1.0.95 (versionCode 793)**: While an action macro runs, a **small bar with a stop button (■) and the progress** can now stay on top of the app it operates. Turn it on in Command list → Automation → Screen actions with “Show a stop button over other apps” (off by default). The bar reads like “pass 3/10 · step 2/5”: which pass of each repeat, and which step of the current block. Drag it anywhere; the next run opens it in the same place. It hides for a moment whenever a macro tap or swipe passes under it, so the macro never presses the bar itself. The run notification also no longer folds into the Silent section of the shade, where its Stop button stayed hidden; it now sits with ordinary notifications (still without sound or vibration) and shows the same progress.

**1.0.94 (versionCode 792)**: Leaving the edge panel's app picker open and switching to another app no longer brings the edge panel settings up over that app two minutes later, when the picker times out. A picker that times out in the background now closes without showing anything.

**1.0.93 (versionCode 791)**: Adding an app to the edge panel no longer crashes when the same app is installed both in your own profile and in another one.

**1.0.92 (versionCode 790)**: The edge panel can now hold apps installed in another profile, such as a work profile. They appear in the app list with the profile's badge and name. From the command line, `z2-intent -p PACKAGE --profile N` opens them (N is in the command saved when you add that app). Apps in another profile cannot open in split screen.

**1.0.91 (versionCode 789)**: Voice command now matches what was heard even when the recognizer starts with an accented or Cyrillic capital (É, Ü, С…), and phrases written with a typographic apostrophe in the French and Italian tables (l’heure, l’ora) now match too.

**1.0.90 (versionCode 788)**: **Italian** is added: the app screens, the help and messages of the `z2-*` commands, the notes in the sample macros and the voice-command word table. Pick it under Settings › Language; phones set to Swiss Italian get it too.

**1.0.89 (versionCode 787)**: **Indonesian** is added: the app screens, the help and messages of the `z2-*` commands, the notes in the sample macros and the voice-command word table. Pick it under Settings › Language.

**1.0.88 (versionCode 786)**: **French** is added: the app screens, the help and messages of the `z2-*` commands, the notes in the sample macros and the voice-command word table. Pick it under Settings › Language; phones set to Canadian or Belgian French get it too.

**1.0.87 (versionCode 785)**: **German** is added: the app screens, the help and messages of the `z2-*` commands, the notes in the sample macros and the voice-command word table. Pick it under Settings › Language; phones set to Austrian or Swiss German get it too.

**1.0.86 (versionCode 784)**: **Brazilian Portuguese** is added: the app screens, the help and messages of the `z2-*` commands, the notes in the sample macros and the voice-command word table. Pick it under Settings › Language; a phone set to European Portuguese gets it too. Also fixed: in Spanish reminders, the "weekly" label ran into the next word.

**1.0.85 (versionCode 783)**: Settings › Edge panels gains “Long-press outside an open panel to open its settings”. Turn it off and a long press outside the panel no longer opens its settings; it just closes the panel, like a tap (it is on by default, as before). The settings still open from “Open edge panel settings” or from the panel’s ⚙. A long press on an empty spot inside the panel still opens the settings as before.

**1.0.84 (versionCode 782)**: Translations of the text shown in the terminal (`z2-*` help and messages, the notes in the sample macros, and so on) now live in one file per language, so adding a language no longer makes the code that uses the text any longer. Everything reads the same as before, except for one fix: when `z2-session key` is given a key with Shift, the Spanish message stopped mid-sentence and the second half of the Korean one was in Spanish.

**1.0.83 (versionCode 781)**: Flicking ⏎ left on the accessory bar no longer starts voice input; the accessory bar's ⏎ only taps and repeats. Flicking ⏎ left on the built-in keyboard still types by voice as before.

**1.0.82 (versionCode 780)**: Closing an edge panel (by tapping outside it and so on) no longer briefly shows the keyboard, including when closing over the z2term screen or after using a text field in the panel. Tapping a text field in a panel still brings up the keyboard as before.

**1.0.81 (versionCode 779)**: (1) In landscape, raising the keyboard height all the way with a ⌨ triple-tap let the keyboard fill the screen and hid the size bar behind it, with no way back; fixed — the height now only goes up to what fits on screen, and in landscape it goes down to 140dp (200dp before). (2) In landscape the tab bar now runs horizontally beside the toolbar column (in the vertical column the names were written vertically and hard to read); the toolbar keeps its full-height vertical column at the side. (3) Turning the phone sideways no longer changes edge panels and their handles: they keep their portrait orientation, size and position, with handles flush against the same edge of the phone. (4) In "Session layout" (long-press 🖥), top/bottom and left/right are now radio choices with a diagram, plus a preview of where the current tab and the tab you tap will go. (5) The build now produces the same APK wherever it is built. The NDK used for the native code is pinned to r27c, `libz2term.so` no longer carries a build ID that changed with the build location, and the signature no longer carries dependency metadata for Google. The app itself works the same.

**1.0.79 (versionCode 777)**: When editing a connection, a server or an automation rule, Cancel and Save now stay at the bottom of the screen, so you no longer have to scroll all the way down to reach them.

**1.0.78 (versionCode 776)**: The rules that `voice.sh setup` adds are now explained. Settings › Show a guide › `voice` names all 4, and both the guide and the setup output say that the Count steps rule only keeps the step counter running and runs nothing. ⚠ Reinstall with `z2-macro install -f voice` to get the new macro text.

**1.0.77 (versionCode 775)**: When the device's speech recognition has stalled, the message is now **"Speech recognition isn't responding"** instead of "Timed out", with how to recover (force stop Android System Intelligence or similar in Android Settings › Apps). `z2-listen` exits with 2 in this case.

**1.0.76 (versionCode 774)**: Fixed voice input from the ⏎ left flick and 🎤 sometimes being impossible to stop. (1) **Flick (or press) again while listening to stop.** (2) If recognition gives no sign of life for 10 seconds, it ends instead of waiting 90 seconds (it is not cut off while you are speaking). (3) Listening stops when you leave the z2term screen. (4) When another app is using the device's speech recognition, the message now says so instead of "another z2-listen is running".

**1.0.75 (versionCode 773)**: `sh ~/.z2term/macros/voice.sh listen` **opens the listening screen from a terminal** so you can speak (the same screen as the tile). Added to Settings › Show a guide › `voice` too. ⚠ Reinstall with `z2-macro install -f voice`.

**1.0.74 (versionCode 772)**: (1) Voice command **works on the lock screen** (tile, power-button long press and so on). While locked, only things that are fine for anyone to do — music, volume, time, weather, timers and so on — run at once; calls, apps, navigation, notes, AI and the like go on once you unlock. ⚠ Reinstall with `z2-macro install -f voice` and run `sh ~/.z2term/macros/voice.sh setup` again. (2) Stopping with a double press of a volume button **no longer moves the volume for a moment**; a single press now takes effect 0.3 s later.

**1.0.73 (versionCode 771)**: **Trying to change the volume with the volume buttons while the phone spoke stopped the speech** (one press delivers two signals from Android, and they were counted as a double press); fixed. It stops only when **the same button is pressed twice within 0.3 s**; normal presses change the speech volume.

**1.0.72 (versionCode 770)**: **A double press of a volume button while the phone speaks still did not stop it** (the 1.0.71 fix missed the cause). The presses were dropped inside z2term and only the cast volume panel moved; fixed.

**1.0.71 (versionCode 769)**: (1) After saying just "navigate", **the screen that asks for the destination stopped at once and had to be opened again**. The closing screen was also stopping the next one's listening; fixed. (2) **A double press of a volume button did not stop the speech.** The first press, made while the volume panel was hidden, was not counted; fixed. While the phone speaks, the volume panel shows the cast style (a screen with Wi-Fi waves): that is z2term taking the volume buttons.

**1.0.70 (versionCode 768)**: Voice command gains **navigation and a place's phone number**. "navigate to Tokyo Station", "take me to …" and "phone number of …" open the place in the phone's map app (start the route or the call from its page for the place). Saying just "navigate" opens the listening screen again and asks where to; if it is not heard, you can type the destination in a notification's reply box. Added to the "what can I say" list too. ⚠ Reinstall the installed `voice.sh` with `z2-macro install -f voice`.

**1.0.69 (versionCode 767)**: In voice command's "open …": (1) apps whose names are written in letters now **open from the way they sound** (in Japanese, a katakana reading such as the one recognition returns for a Latin name used to end in "not found"). (2) **Kinds of app** — "browser", "maps", "camera", "mail", "settings", "calculator" and so on — open the phone's default one. (3) For an app that still does not open, write a **nickname** under `app_names` in the word table (`nickname:app name`). `z2-intent` gets `-c` to give a category. The **double press of a volume button** while the phone speaks now allows 0.8 s between presses instead of 0.4 s (two presses with a finger were too slow for 0.4 s, so it never stopped). ⚠ An installed `voice.sh` is not updated by itself; reinstall it with `z2-macro install -f voice`.

**1.0.68 (versionCode 766)**: In the `z2-edit` editor, **pinch with two fingers to make the text larger or smaller**. The size is remembered, and the next file opens at the same size.

**1.0.67 (versionCode 765)**: (1) **`z2-edit <file>`** edits a text file in z2term's own **editor**. Change it in a plain text box and press "Save" to write it back to the file. If you close with unsaved changes, it asks first. `voice.sh words` now opens the word table here too (no more nano, and it opens even from a tile or panel). (2) While the phone is speaking, **pressing a volume button twice in a row stops the speech**. A single press still changes the volume (after a double press the volume goes back to where it was). It works with the screen off; it may not work while another app is playing music.

**1.0.66 (versionCode 764)**: You can now **stop the phone while it is speaking** (`z2-say`). While it speaks, a notification shows the sentence being spoken. "Stop" in that notification, or pressing the "Voice command" tile, stops the current sentence and everything after it (when nothing is being spoken, the tile listens as before; stopping does not need you to unlock). The notification goes away when it finishes speaking.

**1.0.65 (versionCode 763)**: The receiver macro for voice command, **`voice`**, is now bundled. After `z2-macro install voice` and `sh ~/.z2term/macros/voice.sh setup`, what you say skips tracks, changes the volume, sets timers and alarms, adds reminders, reads the weather and news, takes notes, opens the dialer and opens apps (Settings › Show a guide › `voice` has the steps too). The words live in a **word table** per language (`~/.z2term/voice/words-<lang>.txt`); open it with `voice.sh words` to add or change phrases. Tables for English, Japanese, Chinese (Simplified and Traditional), Spanish and Korean are bundled, and the app's language is used (`voice.sh lang` changes it). `voice.sh try <phrase>` tries one without speaking. **AI is off at first**; turn it on with `voice.sh ai <name>` (`voice.sh ai` lists the names). Even then it is only asked when you start with "AI", and with no model set it uses that AI's default. When no rule receives what you said, the screen now tells you how to install it. A **microphone, `mic`**, joins the `z2-icon` drawings, and `voice.sh` on a tile gets it.

**1.0.64 (versionCode 762)**: New **voice command**. Use the "Voice command" quick settings tile, or choose z2term as the device's digital assistant app (opened with a long press of the power button and the like), and a small listening screen appears. What you say is recorded as a `voice` event, which `z2-when event:voice` rules can connect to macros that skip tracks, set timers, open calls or ask AI. It asks for an unlock while locked. Recognition stays on the device. `voice` is exempt from the per-rule minimum interval so a second command within 10 seconds is not dropped.

**1.0.63 (versionCode 761)**: With 🎤 and the ⏎ left flick, spelling "el es" was typed as `LS` in capitals and did not run as a command. **Latin words that are all capitals are now typed in lower case** (full-width letters become half-width too). Mixed-case words such as `Git` and Japanese text are unchanged; words like `README` also become lower case. `z2-listen` output is unchanged.

**1.0.62 (versionCode 760)**: On the default keyboard, **flick ⏎ left to type by voice** (the same as the 1.0.61 🎤 key). This covers the Latin, romaji, kana and number faces and the accessory bar's default keys. Nothing changes visually; tapping and holding to repeat still send Enter. As the system input method in other apps and in GUI tabs, a left flick still sends Enter. Added to ⚙ Settings › Tips and tricks too.

**1.0.61 (versionCode 759)**: Keys can now carry a **🎤 voice input** action (`voice_input`). Place it on the accessory bar or on a face of your own in the editor under ⚙ Settings › Key layout (your own). Press it and speak, and what you said is typed into the tab. **Enter is not pressed**, so you can check it before sending. When the whole utterance is "enter" or "send", Enter is sent; "control c" sends Ctrl+C. The key lights green while listening. Recognition is the same as `z2-listen`: on the device only, Android 12 and later.

**1.0.60 (versionCode 758)**: `z2-listen -w` sometimes missed the word you said. In 1.0.59, saying the Japanese word 改行 was judged on the top guess (a different word with the same sound) and missed. The recogniser's other guesses now come back too, so a word in second place or lower still matches.

**1.0.59 (versionCode 757)**: New command **`z2-listen`** turns what you say into text; capture it with `text=$(z2-listen)`. Recognition runs **on the device only** and your voice never goes to the network (Android 12 and later, on devices with on-device speech recognition; download your language for offline speech recognition in the device's voice input settings). Speak with z2term on screen; it stops when you go quiet. The first run asks for microphone access. With a list such as `z2-listen -w "next,stop"`, it prints the matched word only when you say one of them. All of the recogniser's guesses are checked, not just the top one, so a word that comes back with a different spelling of the same sound still matches. Exit codes: 0 = done, 1 = nothing heard or none of the words, 2 = unavailable (the reason is printed). The microphone permission was added for this.

**1.0.58 (versionCode 756)**: The port in the `ssh -p` command on the home screen widget and in the SSH help under ⚙ Settings **could differ from the port sshd actually opens**. Only `Port` in `/etc/ssh/sshd_config` was read, so with a server started as `sshd --lan -p 65152` it showed the default 2222. The port is now worked out in the same order as sshd (the command's `-p` → `Port` in the config file → the default). When OpenSSH itself (`/usr/sbin/sshd`) is used, settings under `sshd_config.d` are read too.

**1.0.57 (versionCode 755)**: The widget **settings screens** (picking macros, and picking the file for live tail) are rebuilt with the same standard Android look as the 1.0.56 widgets. Macros are picked from a checkbox list, with the count shown in the bottom bar. Text size and tail / head are chosen with segmented buttons. The file path goes in a text field that turns red with the reason when it is not a file (Save stays disabled until a file is picked). Folders and files are told apart by icons. Colours follow the device's light / dark setting and colour scheme.

**1.0.56 (versionCode 754)**: The macro and live tail widgets are restyled to match the standard widgets on an Android home screen. (1) **The ssh command at the top was cut off at "ssh -p 6…"** and could not be read. It now has a full-width line of its own, with servers, rules and battery below it. (2) Colours now **follow the device's light / dark setting**, and on Android 12 and later use the device colour scheme made from your wallpaper (up to 1.0.55 it was always black and green). (3) No more outlines, and corner radii match the device. A running macro's tile gets a coloured fill and a failed one turns red. (4) Text uses the device's standard font and is a little larger. Only the ssh command and log lines stay monospace.

**1.0.55 (versionCode 753)**: The home screen widgets are rebuilt. (1) There are now **two macro widgets**: the **grid** (the former "Z2Term status"; its four side-by-side buttons are now a 2×2 grid of tiles) and a new **list** (one macro per row, up to 30, scrolling inside the widget). Widgets already on your home screen stay. (2) Each macro shows its **name, description and state** separately, and the state reads "running (elapsed time)", "done", "**failed (exit code)**" or "stopped", with today's start–end time. Before, a failed macro still got a ✓. (3) **Live tail** scrolls inside to read back up to 200 lines, wraps long lines and colours error lines. Before, only the lines that fitted the height could be read and long lines were cut at the edge. (4) A new look: the ⚙ / ⟳ glyphs are now icons, the status at the top is split into labels and values, and text sizes are graded. The text size setting still works on the new look.

**1.0.54 (versionCode 752)**: More automation (`z2-when`) triggers, and a rebuilt trigger picker. (1) New triggers: **a Bluetooth device connecting or disconnecting** (`bt:connect=<name>`; silent devices such as a watch or a car can be told apart), **an app coming to the front or being left** (`app:open=<app>`; uses Accessibility and never polls, so no battery cost), **today's steps reaching a goal** (`steps:reach=8000`; reads the phone's own step counter, no other app or service), **the battery temperature** (`battery:temp>45`), and **a file in a folder being rewritten or removed** (`file:changed=` / `file:deleted=`). `event:` gains **battery saver, Do Not Disturb, app install/uninstall/update, time-zone change, USB plug/unplug and Bluetooth connect/disconnect**. (2) Picking a trigger: kinds are grouped into five rows (Time, Power, Connections, Apps & notifications, Device), and choices are listed as sentences ("Battery level drops below the value (percent)") instead of raw forms. Choosing one folds the list away, and choices that take a number get a field for just the value. `event:` choices come from a list, so names need not be remembered. When a trigger cannot run with the current settings (detection off, a permission missing, Accessibility off), the reason and a fix button appear right below it. (3) The Bluetooth (Nearby devices) and step (Physical activity) permissions were added to ⚙ Settings › Permissions & notifications. ⚠ **Overwriting an existing file now fires `file:changed`, not `file:new`.** Add a `file:changed` rule where overwrites should run too.

**1.0.53 (versionCode 751)**: Fixed **Chromium and Electron apps not appearing** in the GUI. The GUI runs as root, so these apps reported that root needs the sandbox turned off (`--no-sandbox`) and exited without a window. When an app started from ☰ or the GUI menu exits for exactly this reason, it is now restarted automatically with `--no-sandbox`. Other apps start as before. Apps started by typing a command in a GUI terminal are not covered.

**1.0.52 (versionCode 750)**: (1) When rearranging apps and other items directly on an edge panel, you can now **drop them between rows**. Until now, wherever you dropped an item it joined the target's row side by side. Dropping near the **top or bottom edge** of an item makes a new row above or below its row; dropping near the **middle** places it beside the item. A line shows where it will go before you drop. (2) Scrolling inside a note, fixed in 1.0.51, was taken by tab switching in horizontal panels (where a vertical swipe changes tabs); this is fixed.

**1.0.51 (versionCode 749)**: In edge panel notes, (1) a long note now **scrolls inside the note** instead of the whole panel. Until now the panel took the scroll and the note did not move (the same applied inside items with a set height). When the text fits, the whole panel scrolls as before. (2) Double-tapping to start editing now puts the cursor **where you double-tapped** instead of at the start of the line.

**1.0.50 (versionCode 748)**: (1) You can now **choose how many days of notification and SMS logs to keep** (in the notification and SMS detection settings; unlimited by default, as before). Older entries are cut from the same file the next time an entry is written. It stays one file and works with your own format too. Entries from before this version are counted from the day you update. (2) Commands received by QR can now be **checked by their content, not their name**. Whoever makes the QR can name it anything, so the command is shown large in a frame, and saving it as a snippet or adding it as an edge button first shows the name and the command again for confirmation.

**1.0.49 (versionCode 747)**: (1) Restoring a backup now **brings automatic settings in stopped**. Automation rules, resident servers and edge panels arrive off, and the auto-start at boot and the new-tab start command are not restored, so commands planted in a backup from someone else cannot start before you have looked at them. The screen tells you how many were left stopped. For your own backup, tick "Keep automatic settings running" to restore them as they were. The counts shown before restoring are now recounted from the contents for unencrypted backups. (2) The HTTP preset for resident servers now listens on the phone only and serves just `~/public`. Before, it showed the folder it started in (your home, `~/.ssh` included) to anyone on the same Wi-Fi without a password. Servers you already added are unchanged.

**1.0.48 (versionCode 746)**: The intake through which `z2-*` commands hand requests to the app moved to an app-private place that other apps cannot see, and it now only accepts requests carrying a token that changes every time the app starts. The old intake was in shared storage (inside `Android/data`), so apps with the storage permission on Android 10, file managers given access to `Android/data` and a PC connected over USB could also ask it to type into a tab, read the screen or operate apps through `z2-ui`. Nothing changes in how you use it from the terminal (the `/storage/app/z2api` path stays). If `z2-*` is refused in a tab that was open before the update, open the tab again.

**1.0.47 (versionCode 745)**: AI app control (`z2-ui`) can point at a board or a grid of buttons by column and row. With `--cells X0,Y0 DX,DY COLSxROWS` (the same form as `colors --grid`), `tap` / `long` / `drag` / `colors` take cells such as `c3r2` (column 3, row 2; top-left is `c1r1`) instead of pixels, e.g. `z2-ui drag --cells 100,1516 177,177 6x5 c3r2 c3r1 c4r1`. The cells of a board just read can be used as they are, so the AI or a script no longer computes pixels, or gets them wrong. The log and macros keep the pixels.

**1.0.46 (versionCode 744)**: In AI app control (`z2-ui`), (1) arguments sent quoted as one word are now accepted: `drag "540,1200 600,1300"`, `--until "brighter 125"` and `--grid "100,1516 177,177 6x5"` work as they are (before they were refused as wrong arguments, costing the AI a round trip to resend). Text to type or find is still never split. (2) Every line of the log (`~/.z2term/ui/log.jsonl`) now has the time the call took (`ms`), so z2term's own time can be told apart from the time the AI spent thinking between calls. (3) The AI operation settings gained "Show the finger trail" (off by default), which draws where the AI touches (a circle for a tap or long press, a line with numbered points following the finger for a swipe or drag, fading about a second after the finger lifts). It is removed before every capture, so the images and colours the AI reads never include it.

**1.0.45 (versionCode 743)**: The AI guide (`z2-ui --help`) now describes handing a repeating procedure to a small script that calls z2-ui, with the AI deciding only when the script meets something unknown. This removes the AI round trip (5–10 s each) during the repetition. Permissions, pause and stop still apply to the script.

**1.0.44 (versionCode 742)**: The AI operation settings gained "Catch small moving parts" (on by default). Since 1.0.42 the "has it stopped" check is stricter, so a screen with a part that never stops may wait up to the limit every time; turning this off restores the check up to 1.0.41. The AI can also choose per call with `--settle-check strict|loose`.

**1.0.43 (versionCode 741)**: AI app control can now wait until the screen's colours meet a condition, without any image (`z2-ui colors ... --until`). For example "until the board brightens (it is my turn)", "until the lamp is green" or "until any colour changes": z2term checks about every third of a second and returns the colours as text the moment the condition holds. Before, the AI kept capturing, reading the image and deciding to wait again, at 5–10 s per round.

**1.0.42 (versionCode 740)**: AI app control waits less and needs fewer calls. (1) A screen where only a part is still moving is no longer reported as stopped too early, and with `--box` only movement inside the box counts (effects elsewhere no longer keep it waiting). (2) `--expect-change` waits for a late-reacting screen to change before waiting for it to stop. (3) `--grid` on `shot` / `--shot` returns the image and a colour grid in one call. (4) `--peek` may be used in any one step of a `seq`. (5) `drag --hold MS` keeps the finger on the start point before moving, so screens that ignore an immediate move can be dragged faster.

**1.0.41 (versionCode 739)**: Background tabs that call for you now show a notification, so you notice an AI command-line tool (or anything else) waiting for your reply. (1) When a tab you are not looking at rings its bell or asks for a notification (OSC 9 / OSC 777) (on by default). (2) When such a tab printed for a while and then stays quiet for the chosen time (off by default, 10–600 s). Both are in Settings > Display. Tapping the notification opens the tab, and looking at the tab clears it.

**1.0.40 (versionCode 738)**: On Android 10, `z2-ui enter` (the Enter action of an input in AI app control) could crash the app. The Enter action exists from Android 11, so on 10 it now returns `unsupported`.

**1.0.39 (versionCode 737)**: AI app control sends the AI fewer and smaller images. (1) `--box X,Y,W,H` captures only the part of the screen that is needed; smaller images are faster for the AI to read. (2) With `--if-changed`, an unchanged screen returns just "unchanged" instead of an image, so the AI does not re-read the same picture after an operation that changed nothing. The comparison is strict so that small text changes are not missed.

**1.0.38 (versionCode 736)**: AI app control can go faster in any app. Most of the time is the AI reading images and thinking, so these reduce how often and how much. (1) `z2-ui colors` returns the colour at known places on the screen as words such as "red" or "blue"; `--grid` reads a whole grid such as a game board at once. This is much faster for the AI than reading an image. (2) `z2-ui seq` sends known steps (type and send, close a known series of dialogs, ...) together in one call, so the AI does not think between them. Permissions, approvals and pause still apply to every step.

**1.0.37 (versionCode 735)**: AI app control can now capture the screen while the finger is still down. Before, a capture waited for the gesture to end, so the AI could not see things shown only during a touch (such as a puzzle's remaining move time). Add `--peek MS` to `long @X,Y` / `swipe` / `drag` to also get the screen MS after the finger touches. `--hold MS` sets the length of a long-press at coordinates. Captured screen files are no longer kept around: they are deleted after two unused minutes and on stop, and over MCP as soon as they are returned.

**1.0.36 (versionCode 734)**: AI app control is faster again. (1) Add `--shot` to an operation (MCP: `"shot": true`) and z2-ui waits for the screen to stop moving, captures it and returns it in the same reply, so the AI thinks once per step instead of twice (tap, then capture). (2) `z2-ui shot --stable` waits for animations to finish before capturing, instead of capturing again and again. (3) Every `z2-*` command hands requests over with less work: even a no-op took about 0.5 s; the terminal side now starts 1–2 external commands instead of 8–10.

**1.0.35 (versionCode 733)**: Screen-action macros (`z2-action`) gained Drag through points, a step that moves through several points without lifting the finger. Tap the points in order with Pick coordinates (they are numbered and joined, and Undo fixes mistakes), then choose the time per segment; on replay all points are joined at an even pace. In text: `drag percent 100 20,30 50,30 50,60`. Sequences using `z2-ui drag` saved with `z2-ui save` become this step.

**1.0.34 (versionCode 732)**: AI app control (`z2-ui`) is fast enough for timed games. (1) `z2-ui drag` sends a move through many points without lifting the finger in one call; the AI thinks before touching, so the move itself takes points × step time. (2) Coordinate taps and swipes no longer watch the screen for up to a second and return as soon as the gesture ends (on game screens without elements no change could be detected, so every call waited a full second). (3) Consecutive captures wait about 0.34 s instead of about 1 s, and can be saved as lighter JPEG (the MCP default). Set games to No approval.

**1.0.33 (versionCode 731)**: `z2-ui --help` is now a detailed guide written for AIs (in English): how to use every command, what to do for each error, and the rules to follow (put the user's instructions first, never repeat a refused operation, never work around permissions, and so on). A freshly started AI can operate the phone after reading `z2-ui --help`, and MCP connections receive the same guide up front. People see the same text, so you can check what the AI is told.

**1.0.32 (versionCode 730)**: AI app control (`z2-ui`) now speaks MCP (a common protocol for connecting AIs and tools). Register `ssh <phone> z2-ui mcp` in your PC's AI to read, tap, type and capture as tools. Also added: per-app notes (with the app version they were written for, so outdated notes are flagged after an update), `mark` → `save` to keep a working sequence as a `z2-action` macro (it runs from tiles and panels without the AI; ranges with typing or scrolling cannot be saved, and macros with the same name are never overwritten), and `noti list` / `press` for notification buttons (subject to the same permissions, such as Ask each time).

**1.0.31 (versionCode 729)**: AI app control (`z2-ui`) gained operations for screens that expose no buttons. `z2-ui shot` captures only the foreground app window to an image (the notification shade and other apps are not included) and returns the values for mapping image positions to screen coordinates. `swipe` swipes by coordinates and `scroll` scrolls a list. `look --tree` adds parent/child structure and `look --in N` reads only inside element N. Scrolling and swiping are subject to the same permissions, such as Ask each time.

**1.0.30 (versionCode 728)**: An AI running in the terminal can now operate other apps (`z2-ui`). It reads screen elements with their position and kind (`look`), taps them by number (`tap #2`), enters text into fields (`type`), presses Enter or Back, opens apps and waits for elements. Every result is one line of JSON. It is off by default: turn it on in commands → automation → **AI** and set each app to Off / Read only / Ask each time / No approval (apps not in the list are Read only). Ask each time requests approval from a notification for every move, and "Allow for N min" approves a while at once. z2term, settings, installers and the notification shade are never available. The notification shown during operation offers Pause, Send instruction and Stop; instructions reach the AI as the reply to its next call. Password fields are never read or typed into. Details: [AI app control](AI-BRIDGE.md).

**1.0.29 (versionCode 727)**: Scrolling the snippet, server and automation lists no longer reorders them by accident. The ≡ handles appear only while **Reorder** in the header is on: drag ≡, then press **Done**. While reordering, ✎, ✕ and the other row buttons are hidden and tapping a row does not run it. The **QR** button was also removed from each connection's action row, which now lists only connection types: SSH, SFTP and added services.

**1.0.28 (versionCode 726)**: Japanese input can now convert proverbs. Type the whole reading without breaks, e.g. ねこにこばん → 猫に小判 or あつものにこりてなますをふく → 羹に懲りて膾を吹く; typing part of it shows it as a prediction. About 300 entries, focusing on common proverbs and classical sayings with unusual kanji. Four-character idioms were already in the dictionary (こしたんたん → 虎視眈々 and so on).

**1.0.27 (versionCode 725)**: The key layout editor can now leave space at both ends of each row. Selecting a key shows "Row side margins", with sliders for the row's left and right ends (0–3 in 0.1 steps, where one even frame is 1). Use it to offset rows like a real keyboard. With multiple selection it applies to every selected row. Built-in layouts are unchanged (margin 0 = full width as before).

**1.0.26 (versionCode 724)**: The snippet list now shows which group each snippet belongs to under "All". The group name appears in green on the small line above the command (ahead of the label, if any). Nothing is shown while a group is open, or for snippets in no group. The edge panel's snippet list also shows the group name above each row under "All".

**1.0.25 (versionCode 723)**: Closing edge panel settings and moving to another panel take fewer taps. (1) Pressing Done with unsaved edits offers Save, Discard or Keep editing. Save saves and returns to the panel without pressing the Save button below. Every edit is checked before anything is written, so a mistake in any field saves nothing and keeps you in settings with its message. A tab or panel name typed without pressing Add is not saved. (2) Tapping the settings title ("Edit: … ▼") lists the panels; choosing one opens its settings on the same page (Layout, Panel, Actions or Manage). Before, Manage → Other panels → choosing the page again took up to three taps. With only one panel there is no ▼.

**1.0.24 (versionCode 722)**: The title bar of the `z2-view` full screen now looks like the bar at the top of the app's Settings: a green ← at the left and the title in green monospace. The ✕ added at the right in 1.0.23 is gone. A tap anywhere on the bar still closes it, and the bar keeps its height.

**1.0.23 (versionCode 721)**: The screen `z2-view` opens from a terminal can now be closed on screen; before, only Android's Back closed it. The title bar at the top has ✕ at its right end, and a tap anywhere on the bar closes the screen (like the bar at the top of the app's Settings). The bar keeps its height, so the page has no less room. With a form half filled in, it asks before discarding, as Back does.

**1.0.22 (versionCode 720)**: In split view, a terminal pane that is not the input target can now scroll. Drag up or down to move through its scrollback, and flick to keep it going. Focus stays where it is, so you can type in one pane while reading back through the other. A tap still makes that pane the input target. A full-screen program (a screen with no scrollback) still needs its pane focused first.

**1.0.21 (versionCode 719)**: The bundled `rss.sh` lets you choose whether new articles are notified. Refresh and Articles on the list screen ran the whole feed poll, so new articles also raised a notification. Settings on the list gains two switches: "Notify new articles (scheduled poll)" and "Notify new articles (fetched from the list)". By default the scheduled poll notifies and a fetch from the list does not. From a terminal, `rss.sh notify on|off` (scheduled poll) and `rss.sh notify-view on|off` (from the list) switch them. The `rss` guide under ⚙ Settings › Maintenance › Show a guide has a new "Turn off new-article notifications" card (press it to stop the poll's notifications; skip it with × to keep them). For an installed macro, check with `z2-macro diff rss` and replace it with `z2-macro install -f rss`.

**1.0.20 (versionCode 718)**: In split view, the built-in keyboard's conversion candidates appeared at the bottom of the focused pane instead of just above the keyboard. While typing into the upper pane they landed mid-screen, over the terminal text. Whichever pane has focus, the candidates now appear at the bottom of the whole split area, just above the keyboard. GUI tabs in a split behave the same.

**1.0.19 (versionCode 717)**: In `z2-view`, a page that set no text colour showed black text on black under a dark theme. Without a colour from the page, text now uses the terminal theme's foreground and links its accent (colours the page sets are kept). The Refresh and Find buttons of the screen opened from the terminal can now be hidden: they still appear by default, and `z2-view --no-refresh` / `--no-find` removes them.

**1.0.18 (versionCode 716)**: In `z2-view`, a pinch can now zoom the whole page instead of the text, which suits pages that break when re-wrapped, such as pictures and tables. The text size can also be set as a number. For the screen opened from the terminal, choose each time with `z2-view --pinch page` (zoom the page) and `--text-size 130` (this page's text size, 50–300%). For an edge panel view item, choose Pinch and Text size (%) under the item's Display (`view-pinch=page`, `view-text-size=130`). When a page is zoomed in a panel, a sideways move pans it while it can still move that way, and changes tabs at its edge. Without any choice, a pinch sizes the text as in 1.0.16.

**1.0.17 (versionCode 715)**: When a program inside the OS started another program with long arguments (more than about 30 KB in total), it failed with "No such file or directory". It happened with programs that start others through posix_spawn, so Rust (cargo / rustc) and large C/C++ builds could not start the linker and similar tools. Typing the command in a shell was not affected. Arguments too long to start at all now give "Argument list too long".

**1.0.16 (versionCode 714)**: Pinching did nothing in a page opened with `z2-view`; it now changes the text size (50–300%). The page is not magnified as a whole: the text grows or shrinks and re-wraps to the width, so nothing runs off the side. The screen opened from the terminal keeps one size for the next page too, and each edge panel view item keeps its own (`view-text-size`).

**1.0.15 (versionCode 713)**: `z2-view` does more. (1) A command's output can be read as it is: `ls -l | z2-view` or `z2-view -` reads standard input, and text that is not HTML (its first visible character is not `<`) is shown wrapped and monospaced, with terminal colour codes removed. `--text` / `--html` decide explicitly. (2) Find in page: type a word after Find to highlight the matches and see their count, and move between them with ▲▼. The full-screen view always shows it; an edge panel view item shows it only when Show Find button is on under Display (`view-find-button=on`). (3) For macros, a page link can hand one value to an action (`"param": true` in the action definition, linked as `z2-action:ID/VALUE`), so a list no longer registers an action per row. (4) Forms gain multiline, number, switch, date-only and time-only fields (`multiline` `number` `switch` `date` `time`). In the bundled `rss.sh`, every article in the list now has Delete (before, the action limit left older articles without one when there were many), and the two Settings entries are switches. In `remind.sh`, Add's content field is multiline. For an installed macro, check with `z2-macro diff rss` / `z2-macro diff remind` and replace it with `z2-macro install -f rss` / `z2-macro install -f remind`.

**1.0.14 (versionCode 712)**: An edge panel can now have its own colour scheme. Under the panel's settings › Colours, choose a terminal theme and that panel alone takes its colours — frame, buttons and the page inside (the default still follows the terminal; `z2-edge panel ID 'scheme=THEME'` sets it from the shell). The bar handle gains grey, red, orange, yellow, green, cyan, blue, purple and pink beside automatic, white and black (`#RRGGBB` from the command). The bundled `rss.sh` was reworked: Refresh and Articles on the list screen always poll the feeds, and the list folds by site. It adds Delete per article and per site, thumbnail images (fetch or not under Settings; needs Pillow), and an archive that keeps every collected article by month (one month and 50 per page, search across months, delete by month). Subscriptions, Archive and Settings are links inside the page, so a narrow panel no longer stacks buttons. The `edge-workspace` guide also adds a tab for the `rss` and `remind` macros when they are installed. In the guide list in Settings, "Clean up" is framed so its edge against the row that shows the steps is visible. 1.0.13 (versionCode 711) was not published.

**1.0.12 (versionCode 710)**: Automation (`z2-when`), tiles, widgets and edge-panel buttons now run in the same shell as a terminal tab. They always used `/bin/sh`, so environment variables set in the tab's startup file (`.zshrc`, `.bashrc`, …) never arrived, and a command that works when typed in a tab could fail in automation (the same fix the mini terminal got in 1.0.10). Automation rules can also carry "what to reply when the command asks". A command asking `[y/N]` or a password used to stop, since a run without a screen has nobody to answer. Any number of prompt/reply pairs can be registered; when the last line of the output ends with the prompt text, the reply and Enter are sent (`z2-when … answer='[y/N]=>y' run …`). A hidden reply such as a password is entered in the rule editor with "Hide the input"; its content is kept encrypted inside the app and never reaches the rule file or the run log.

**1.0.11 (versionCode 709)**: The "Action automation" tab under Command list › Automation is now called "Screen actions" (its contents and your saved action macros are unchanged). The name now matches the store description: `z2-action`, which drives the screen from the shell. In Japanese and Korean, the button that returns to normal touch while picking coordinates was renamed so that it does not share the tab's name; it works as before.

**1.0.10 (versionCode 708)**: The edge panel's simple terminal now runs the same shell as a terminal tab (it was always `/bin/sh`, so commands and aliases that work in a tab could fail). It uses the OS's login shell and reads the same startup file (`.bashrc`, `.zshrc` and so on); the status line shows the shell. Its snippet list also remembers the group you had open, separately from the group selected in the main app's snippet screen.

**1.0.9 (versionCode 707)**: In the edge panel's simple terminal, pinching the result with two fingers now changes the text size (8–32 sp). The size is saved per item, and the terminal width follows it.

**1.0.8 (versionCode 706)**: A running command can now be answered in the edge panel's simple terminal. Until now a command's input was empty, so a command that asks y/n, such as `pacman -Syu`, ended there. While a command runs, the input row answers it and the button reads Send (an empty row sends Enter). Stop now ends only the running command and keeps the shell (the directory you changed to and your variables stay; ↻ still resets everything). Progress displays that used to pile up into one endless line now replace their line. The terminal width follows the result view, and pagers are not used, so `git log` and `man` no longer stop waiting for a key. When a password is asked for, it does not appear in the result, but the characters are visible in the input row while you type. Programs that read single keys or run full-screen still belong in a regular terminal tab.

**1.0.7 (versionCode 705)**: Removed the card at the top of the QR guide (Settings › Maintenance › "Show a guide" › `qr`) that told you to install `qrencode`. The app has made QR codes itself since 0.8.630, so nothing needs installing inside a z2term tab.

**1.0.6 (versionCode 704)**: What a guide added can now be put back when you decide not to use it. Each row under Settings › Maintenance › "Show a guide" has "Clean up" at its right end. It shows the steps that remove the macro, automation rules, panels and tile slots that guide added, on the same kind of cards as the guide. Nothing is removed until you tap a card, and ✕ keeps whatever you want to keep. What you entered yourself, such as the feed list or the reminder records, is on a separate card. Also added `z2-macro remove <name>`, which deletes your copy of a bundled sample (it stops without deleting a copy you edited). The Tips in Settings now mention that double-tapping text in the terminal selects a word.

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

**0.9.27 (versionCode 690), release candidate**: `/system/bin/pm` and `am` now work on Alpine, Ubuntu and Kali too (they ended with "cmd: inaccessible or not found").

**0.9.26 (versionCode 689), release candidate**: Android commands (`/system/bin/cmd`, `pm`, `am`) now return their result when called from a tab as they are, including through a pipe; realtime signals 36 / 38 no longer start out ignored.

**0.9.25 (versionCode 688), release candidate**: Long command-line arguments are no longer cut at 4095 bytes; scripts without a `#!` line run; root can write read-only files and delete read-only folders (fixes package installs that stopped half-way); walking a folder tree by name no longer misses mounted-in folders or follows links out of the OS; `chroot` works.

**0.9.24 (versionCode 687), release candidate**: `uptime` / `w` work on Arch and Ubuntu; Android commands under `/system/bin` (`ls`, `getprop`, `pm`, `am`) run correctly.

**0.9.23 (versionCode 686), release candidate**: Picking an OS in Settings opens it in a new tab instead of replacing the tab in use.

**0.9.22 (versionCode 685), release candidate**: Ctrl+Z → `fg` no longer freezes a tab; `su` / `sudo` work on Ubuntu and Arch; `~/.local/bin` is on PATH out of the box; single-executable JS CLIs start on Alpine; hosts connect in a new tab. `useradd` and packages with hard links install correctly. `tmux` / `gpg` work over SSH.

**0.9.17 (versionCode 680), release candidate**: More symbols from conversion (きごう lists them all; ①②, ♡, ✓, αβ, ㎝ and more by reading).

**0.9.16 (versionCode 679), release candidate**: The special key bar editor preview scrolls sideways like the real bar.

**0.9.15 (versionCode 678), release candidate**: The edge-panel scroll speed toast is short and replaces the previous one.

**0.9.14 (versionCode 677), release candidate**: The special key bar ends with F1–F12 by default.

**0.9.13 (versionCode 676), release candidate**: Continuous edge-panel scrolling no longer hitches at the end of each stroke range and keeps getting faster at high speeds. A second pointer takes over before the first lifts, so the touch never breaks.

**0.9.12 (versionCode 675), release candidate**: Continuous edge-panel scrolling keeps getting faster at high speed settings. A step cut short at the end of the range no longer takes a full segment.

**0.9.11 (versionCode 674), release candidate**: As an OS input method, the keyboard no longer leaves a gap above the 3-button navigation bar on devices whose input window already sits above the bar. It is lifted only by the height that actually overlaps the bar.

**0.9.10 (versionCode 673), release candidate**: Continuous edge-panel scrolling no longer pauses between gesture segments. Continuations are queued ahead so Android joins them without a gap, and range ends hand off through a fling instead of stopping.

**0.9.9 (versionCode 672), release candidate**: Continuous edge-panel scrolling can move a browser back up again, and strokes stay away from the top and bottom bars. Longer continued segments and gradual catch-up after pointer resets reduce jerky movement.

**0.9.8 (versionCode 671), release candidate**: Continuous auto scrolling uses direct terminal actions and continued vertical swipes elsewhere. It accounts for touch slop, callback delays and pointer resets, and releases without an unwanted fling.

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

**0.8.642-alpha (versionCode 650)**: Layout places terminal, GUI, VNC and RDP sessions in two panes or on an external display. Settings adds experimental direct local GUI pixels from XWD, with existing RFB for input. `z2-file pick/save` opens Android document selection/export. Opted-in snippets process selected text from other apps, preview the result, and return it. Task-specific behavior stays in user commands/macros. Direct GUI uses a fixed starting resolution without GPU acceleration. Release installation, startup and the text-processing screen were verified on Android, and six tests passed in the separate debug package. External displays, split-pane interaction, text replacement and direct rendering on Android remain unverified. [Workspace](docs/en/WORKSPACE.md).

**0.8.641-alpha (versionCode 649)**: Edge item editing now includes instructions and examples for every component and behavior. Choosing a component explains the available uses; selecting a behavior shows its purpose and the next settings to configure. Use example fills an empty draft field without saving or running it. Refresh intervals, timeouts, choices and dimensions have inline guidance. Text display is renamed Display to include HTML views. Available in all six UI languages. Swiping the tab strip scrolls its labels; swiping horizontally on a view changes tabs. View refresh is selectable as Manual only (default) or Automatic, and the Refresh and Expand buttons can each be shown or hidden. Purpose-specific logic remains in macros. Desktop release build, 133 related unit tests and lintDebug (zero errors) passed, along with seven Android device tests for touch routing, presentation and generic controls. Manual finger interaction with the actual panel has not been checked.

**0.8.640-alpha (versionCode 648)**: Edge panels now accept generic `type=view` items and HTML sent with `z2-view --edge PANEL:ITEM`. A separate `--controls` definition supplies text, date/time and choice forms and action buttons; values are passed as arguments to an installed macro. The app has no purpose-specific interpretation: RSS fetching and reminder storage, scheduling, addition and deletion remain macro-side. Bundled macros demonstrate the public protocol. No new dependencies. [Viewer and form documentation](docs/en/VIEWER.md). Desktop release build, 104 related tests, and lintDebug passed. Not yet verified on device.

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

**0.8.617-alpha (versionCode 625) — build unverified**: Creation uses Add app and Add item. Select components and behaviors independently, bind arguments, standard input and output displays, and configure per-item dimensions, alignment and free placement. Existing items, files and scripts are retained. See [components and behaviors](docs/en/EDGE-MACRO-FORMS.md).

**0.8.615-alpha (versionCode 623) — build unverified**: Retains the 0.8.614 integration and corrects the unit-test syntax used by CI. Validation and distribution run on GitHub CI.

**0.8.614-alpha (versionCode 622) — build unverified**: The Linux engine now handles fd, cwd, namespace and memory-map magic links without interpreting their descriptions as filenames. This targets pipes, anonymous files, unlinked open files and working directories, and indirect executable references. Translation forms and mini terminals also receive outside long presses to open settings. Outside taps and Back keep these panels open; the panel captures outside touches. When the translation CLI is missing, the wrapper prints manual installation commands for the current distribution. Also fixes the translation macro icon mapping and Japanese weekday/clock parsing in byte-oriented shells and locales. Verification on the updated device is pending.

**0.8.613-alpha (versionCode 621)**: Horizontal flicks over terminal and translation results switch tabs while vertical drags still scroll output. Up/Down in the mini terminal recall the regular shell history. The action-row ≡ button opens existing snippets for selection, registration, editing and deletion, using the same data as the main app. Selection inserts a command; Run executes it.

**0.8.612-alpha (versionCode 620)**: Edge-panel tabs and Close keep the same position across pages, without switching window geometry. Mini-terminal input sits at the bottom; blank labels omit headings. Terminal and translation results scroll inside their result boxes, and the persistent help text is removed. Items can be deleted directly from the list, preserving its scroll position.

**0.8.611-alpha (versionCode 619)**: Edge panels support independent argument boxes, macro actions and result boxes. Bind text, choices or fixed values in argument order; clear, copy or stop results. A translation template uses the same form mechanism. Users install the translation CLI themselves; no SDK, model or automatic download is added to the APK. [Usage](docs/en/EDGE-MACRO-FORMS.md).

**0.8.610-alpha (versionCode 618)**: Edge panels now offer a mini terminal with one-line commands and live output cleared before each run. Directory and environment changes last only for the current opening; closing also stops ordinary jobs. Explicit `nohup` jobs and detached `tmux` / `screen` sessions can continue. Outside taps and Back keep the panel open; use its Close button. No external dependencies were added. [Usage](docs/en/MINI-TERMINAL.md).

**0.8.609-alpha (versionCode 617)**: The reminder macro accepts a weekday for a single upcoming reminder, including Japanese input such as `土曜日の夜九時` (Saturday at 21:00). Japanese morning/night expressions, kanji numerals and full-width digits are supported. A later time on the same weekday means today; a time already reached means next week. [Syntax and updating an installed macro](docs/en/MACRO-GUIDE.md).

**0.8.608-alpha (versionCode 616)**: `z2-share --file` sends file contents through Android's share sheet. Incoming text and attachments are saved as one receipt, with an optional choice of registered snippets. Snippets can request text, numbers, choices and files, preview the command, then insert it for execution with Enter. [Sharing and command input guide](docs/en/SHARE-WORKFLOW.md).

**0.8.607-alpha (versionCode 615)**: The call macro now describes its actual purpose: a notification to copy a phone number. It includes saved and unsaved callers whenever the title or body contains a bare number. The existing name `unknown-call` and automation rules remain compatible. Installed copies are not updated automatically: after updating the app, inspect `z2-macro diff unknown-call` and, if you have no custom edits to preserve, replace the copy with `z2-macro install -f unknown-call`.

**0.8.606-alpha (versionCode 614)**: Added Korean, Spanish, Simplified Chinese and Traditional Chinese strings for foreground-screen automation, recording, gestures and placement, fixing missing-translation lint errors. Updated the public pages to the current version.

**0.8.605-alpha (versionCode 613) — build not verified**: Action automation can record a whole sequence of taps, swipes and two-finger touches until stopped. Choose a recording surface or live recording through root. Only leading/trailing idle time is trimmed; pauses and timed paths are retained. Manual acceleration/deceleration, double tap, pinch in/out and two-finger swipe are also available. Place saved macros in Quick Settings tiles or edge panels. Device behavior is not verified.

**0.8.605-alpha (versionCode 613) — build not verified**: Action automation can save taps, scrolling and UI-element steps without selecting an app. GUI Run moves z2term to the background and operates the foreground screen. Explicit app targets remain available; `target current` returns to foreground-screen operation. [Usage](docs/en/ACTION-MACROS.md).

**0.8.604-alpha (versionCode 612)**: Moved each connection’s QR button to the end of its action row. Buttons appear in this order: SSH, SFTP, added services, then QR.

**0.8.603-alpha (versionCode 611)**: QR tools keep a history of what you scan. Tap an entry to show it again, or long-press it to pin or delete it; Clear all keeps pinned entries. Turning edge panels on no longer creates a panel by itself. Instead, the edge-panel guide gains one step that creates the same sample app panel: one line of the existing `z2-edge panel` and `z2-edge set` commands, built from the apps found on the device. The Action automation tab now matches the other command sheet tabs: monospace headings and text, bordered rows with ▶, Duplicate, ✎ and ✕ actions, bordered buttons, hint boxes and dialogs in the app's colours.

**0.8.602-alpha (versionCode 610)**: After a scan, QR tools show one Open button matching the content. URLs open in their app, such as LINE, or in a browser; phone numbers open the dialer; mail and SMS open a compose screen; Wi-Fi opens the connection screen; contacts and events open an add screen. Nothing opens by itself. z2term commands and SSH endpoints keep their review screen. The QR entry moved from the Snippets and Connections headers to Settings › QR tools and the new `z2-qr` command, which starts with the camera scanning. `z2-qr` can be assigned to a quick-settings tile or an edge panel.

**0.8.601-alpha (versionCode 609)**: The QR tools entry moved from the top of the command sheet to the Snippets and Connections tab headers, next to “+ New”. The top is again only the drag handle, which closes the sheet when tapped. QR tools and Share files through a relay now use the command sheet's monospace text, bordered buttons and fields. The relay entry at the bottom of the Servers tab is now a bordered row with a chevron. Turning edge panels on with no panels creates an app list opened from a bar on the right edge. It lists the z2term, browser, camera, phone, messages and settings apps found on the device. Settings › Maintenance › Show a guide adds “edge-panel”, covering the overlay and accessibility permissions, turning the panel on and long-pressing outside the menu to open settings.

**0.8.600-alpha (versionCode 608)**: QR tools remain available. File sharing now requires a self-hosted relay, with a small “Share files through a relay” entry at the bottom of the Servers tab. Choose a saved SSH profile and configure your own public HTTPS origin and server-side loopback port. Automatic third-party relays and direct device-address sharing have been removed. The QR appears after the public URL passes a health check. Stop, expiry or network change closes the share connections and removes the sending copy.

See [QR tools and self-hosted relay setup](docs/en/QR-TOOLS.md) for setup and public-access requirements.

**0.8.597-alpha (versionCode 605)**: QR tools open from the top-left of the command sheet. They read camera frames and images, offer reviewed URL opening, import SSH endpoints and short commands, and display content as QR codes. The separate “z2term — QR” share target also accepts QR images and decoded text from other apps. Automation places Rules on the left and Action automation on the right; Rules remains selected by default. The direct device-address sharing added in this version was removed in 0.8.600.

**Startup race fix (0.8.596)**: A theme initialization crash found after the device update is addressed by constructing the shared palette during Application startup and applying the asynchronously loaded theme on the main thread. This prevents composition from racing with the first creation of palette state.

**0.8.595-alpha (versionCode 603)**: The edge panel Manage page now displays recreation commands with a Copy commands button. It exports saved settings and items as `z2-edge` commands. Selecting a parent includes its tabs and their order; selecting a child preserves existing parent settings and other tabs. Note contents, referenced scripts and images need separate backups.

**0.8.594-alpha (versionCode 602)**: The Android system shell now starts without a Linux installation. Android `z2-*` helpers, automation, edge panels, tiles and widget commands can run using the shared home. `z2help` lists the supported scope. Existing Linux execution paths are preserved; Linux packages and the audio/image helpers still require Linux. The selected OS can also be deleted after confirmation; removing the last OS moves affected tabs to the Android shell and keeps shared home.

Also includes temporary notification diagnostics through `z2-noti trace`, recording types and lengths of received fields and extracted text without retaining text values. Missing notification text remains under investigation.

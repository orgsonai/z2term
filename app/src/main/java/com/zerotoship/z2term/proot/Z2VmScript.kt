package com.zerotoship.z2term.proot

/**
 * `z2-vm` (1.1.34) — スマホの中で仮想マシンを動かす (QEMU)。画面は `z2-vnc` のタブで開く。
 *
 * QEMU と UEFI は **Linux の OS のパッケージ**を使い、アプリには同梱しない (ライセンスの追加なし)。
 * `/dev/kvm` を開ける端末で aarch64 を動かすときだけ KVM、それ以外は TCG (CPU を真似る遅い方式)。
 * 置き場は `~/vms/<名前>/` (`Z2VM_HOME` で変えられる)。仕様は docs/ja/DESIGN-SPEC.md の z2-vm の項。
 *
 * ⚠ 文言だけを [CliText] で持ち替え、処理は 1 本 (他の言語の訳は proot/lang/ に名前 `vm.*` で置ける)。
 *   文言はシェルの "..." の中へそのまま入るので、`"`・バッククォート・`\\` を入れないこと。
 */
fun z2VmScript(lang: String): String {
    val d = '$'
    val t = CliText(lang)
    val help = t("vm.help",
        en = "Run a virtual machine on the phone (QEMU). Its screen opens in a z2-vnc tab.\nz2-vm new NAME [--iso ISO] [--disk 32G|none] [--mem 1G] [--cpus 4] [--arch aarch64|x86_64] [--bios] [--target-usb [N]]\nz2-vm start NAME [--no-iso] [--no-screen]   start it and open its screen (says whether KVM or slow emulation is used)\nz2-vm stop NAME [--force]                   press its power button (--force cuts the power at once)\nz2-vm list                                  virtual machines and whether they are running\nz2-vm console NAME                          connect to its serial console (Ctrl+] to leave)\nz2-vm screen NAME                           open its screen again\nz2-vm check                                 whether this device can use KVM\nFiles live in ~/vms/NAME/ (vm.conf, disk.qcow2, UEFI variables, serial.log).\nKVM speeds up only aarch64 guests (the same CPU type as the phone); x86_64 always uses slow emulation.\nQEMU comes from the Linux OS packages (Arch: pacman -S qemu-system-aarch64 qemu-img edk2-aarch64).\n--target-usb [N] makes a USB drive plugged into the phone the VM's disk, to install an OS onto it (z2-disk, z2k engine). Afterwards z2-vm start NAME --no-iso boots from it.",
        ja = "スマホの中で仮想マシンを動かす (QEMU)。画面は z2-vnc のタブで開きます。\nz2-vm new <名前> [--iso ISO] [--disk 32G|none] [--mem 1G] [--cpus 4] [--arch aarch64|x86_64] [--bios] [--target-usb [番号]]\nz2-vm start <名前> [--no-iso] [--no-screen]   起動して画面を開く (KVM か、CPU を真似る遅い方式かを 1 行で出す)\nz2-vm stop <名前> [--force]                   電源ボタンを押して止める (--force はすぐ切る)\nz2-vm list                                    作った仮想マシンと動いているか\nz2-vm console <名前>                          シリアルのコンソールにつなぐ (Ctrl+] で抜ける)\nz2-vm screen <名前>                           画面をもう一度開く\nz2-vm check                                   この端末で KVM が使えるか\n置き場は ~/vms/<名前>/ (vm.conf・disk.qcow2・UEFI の変数・serial.log)。\nKVM で速くなるのはスマホと同じ ARM 版 (aarch64) の OS だけです。x86_64 はいつも遅い方式です。\nQEMU は Linux の OS のパッケージを使います (Arch: pacman -S qemu-system-aarch64 qemu-img edk2-aarch64)。\n--target-usb [番号] は、スマホに挿した USB メモリを仮想マシンのディスクにします (OS を入れる用。z2-disk・z2k エンジン)。入れた後は z2-vm start <名前> --no-iso でそこから起動します。"
    )
    val badName = t("vm.badName",
        en = "names use up to 40 letters, digits, . _ - and cannot start with .: ${d}1",
        ja = "名前は英数字と . _ - だけで 40 文字まで (先頭に . は使えません): ${d}1"
    )
    val usbAttached = t("vm.usbAttached",
        en = "The USB drive is the virtual machine's disk: ${d}upath (z2-vm stop gives it back to Android)",
        ja = "USB メモリを仮想マシンのディスクにしました: ${d}upath (z2-vm stop で Android に返します)"
    )
    val usbFail = t("vm.usbFail",
        en = "could not connect the USB drive (z2-disk attach)",
        ja = "USB メモリをつなげませんでした (z2-disk attach)"
    )
    val usbStopPending = t("vm.usbStopPending",
        en = "the virtual machine is still stopping. Run z2-vm stop again to finish stopping it",
        ja = "仮想マシンは停止処理中です。z2-vm stop をもう一度実行してください"
    )
    val noVm = t("vm.noVm",
        en = "there is no virtual machine named ${d}1 (z2-vm list)",
        ja = "${d}1 という仮想マシンはありません (z2-vm list)"
    )
    val kvmArch = t("vm.kvmArch",
        en = "KVM is not tried on this CPU (${d}(uname -m))",
        ja = "この端末の CPU (${d}(uname -m)) では KVM を試していません"
    )
    val kvmNoDev = t("vm.kvmNoDev",
        en = "/dev/kvm does not exist (the device or OS has no KVM, or root is needed)",
        ja = "/dev/kvm がありません (端末と OS の側に KVM が無いか、root が要ります)"
    )
    val kvmNoPerm = t("vm.kvmNoPerm",
        en = "/dev/kvm exists but cannot be opened (root is needed)",
        ja = "/dev/kvm はありますが開く権限がありません (root が要ります)"
    )
    val chkKvmOk = t("vm.chkKvmOk",
        en = "KVM: available (aarch64 guests run fast)",
        ja = "KVM: 使えます (ARM 版の OS は速く動きます)"
    )
    val chkKvmNo = t("vm.chkKvmNo",
        en = "KVM: not available",
        ja = "KVM: 使えません"
    )
    val chkTcg = t("vm.chkTcg",
        en = "     virtual machines run in slow emulation (TCG)",
        ja = "     CPU を真似る遅い方式 (TCG) で動きます"
    )
    val found = t("vm.found",
        en = "found",
        ja = "あり"
    )
    val missing = t("vm.missing",
        en = "missing",
        ja = "なし"
    )
    val freeMem = t("vm.freeMem",
        en = "Available memory",
        ja = "空きメモリ"
    )
    val exists = t("vm.exists",
        en = "${d}name already exists (${d}d)",
        ja = "${d}name はもうあります (${d}d)"
    )
    val unknownOpt = t("vm.unknownOpt",
        en = "unknown option: ${d}1",
        ja = "知らない指定: ${d}1"
    )
    val isoNotFound = t("vm.isoNotFound",
        en = "ISO not found",
        ja = "ISO が見つかりません"
    )
    val archGuess = t("vm.archGuess",
        en = "cannot tell the CPU type from the ISO name; using aarch64 (use --arch x86_64 if wrong)",
        ja = "ISO の名前から CPU の種類が分からないので aarch64 にします (違えば --arch x86_64)"
    )
    val archBad = t("vm.archBad",
        en = "--arch must be aarch64 or x86_64",
        ja = "--arch は aarch64 か x86_64"
    )
    val biosArm = t("vm.biosArm",
        en = "aarch64 supports UEFI only (--bios is for x86_64)",
        ja = "aarch64 は UEFI だけです (--bios は x86_64 用)"
    )
    val memBad = t("vm.memBad",
        en = "--mem takes a size such as 1G or 768M",
        ja = "--mem は 1G や 768M の形で"
    )
    val cpusBad = t("vm.cpusBad",
        en = "--cpus takes a number",
        ja = "--cpus は数で"
    )
    val noTool = t("vm.noTool",
        en = "${d}1 not found; install it from your Linux OS packages",
        ja = "${d}1 がありません。Linux の OS のパッケージで入れてください"
    )
    val diskFail = t("vm.diskFail",
        en = "could not create the disk",
        ja = "ディスクを作れませんでした"
    )
    val noUefi = t("vm.noUefi",
        en = "no UEFI firmware for ${d}ARCH (Arch: edk2-aarch64 / edk2-ovmf, Debian/Ubuntu: qemu-efi-aarch64 / ovmf)",
        ja = "${d}ARCH の UEFI がありません (Arch: edk2-aarch64 / edk2-ovmf・Debian/Ubuntu: qemu-efi-aarch64 / ovmf)"
    )
    val created = t("vm.created",
        en = "Created",
        ja = "作りました"
    )
    val memory = t("vm.memory",
        en = "memory",
        ja = "メモリ"
    )
    val disk = t("vm.disk",
        en = "disk",
        ja = "ディスク"
    )
    val startHint = t("vm.startHint",
        en = "Start it: z2-vm start ${d}name",
        ja = "起動: z2-vm start ${d}name"
    )
    val confHeader = t("vm.confHeader",
        en = "# z2-vm settings (you may edit them; they take effect at the next start)",
        ja = "# z2-vm の設定 (書き換えてよい。次の start から効きます)"
    )
    val noPort = t("vm.noPort",
        en = "the screen port is unknown",
        ja = "画面の番号が分かりません"
    )
    val screen = t("vm.screen",
        en = "Screen",
        ja = "画面"
    )
    val running = t("vm.running",
        en = "${d}NAME is already running",
        ja = "${d}NAME はもう動いています"
    )
    val howKvm = t("vm.howKvm",
        en = "KVM (fast)",
        ja = "KVM (速い方式)"
    )
    val howTcg = t("vm.howTcg",
        en = "TCG (slow emulation; KVM: ${d}(kvm_state))",
        ja = "TCG (CPU を真似る遅い方式。KVM: ${d}(kvm_state))"
    )
    val howX86 = t("vm.howX86",
        en = "TCG (x86_64 always uses slow emulation)",
        ja = "TCG (x86_64 はいつも遅い方式)"
    )
    val memWarn = t("vm.memWarn",
        en = "⚠ memory ${d}MEM is large for the free memory (${d}av MB); Android may stop z2term",
        ja = "⚠ メモリ ${d}MEM は端末の空き (${d}av MB) に対して大きく、Android が z2term ごと止めることがあります"
    )
    val isoMissing = t("vm.isoMissing",
        en = "ISO not found: ${d}ISO (fix ISO in vm.conf or use --no-iso)",
        ja = "ISO が見つかりません: ${d}ISO (vm.conf の ISO を直すか --no-iso)"
    )
    val startFail = t("vm.startFail",
        en = "could not start",
        ja = "起動できませんでした"
    )
    val noDisplay = t("vm.noDisplay",
        en = "no free screen number",
        ja = "空いている画面の番号がありません"
    )
    val started = t("vm.started",
        en = "Started ${d}NAME",
        ja = "${d}NAME を起動しました"
    )
    val console = t("vm.console",
        en = "Console",
        ja = "コンソール"
    )
    val stopWord = t("vm.stopWord",
        en = "Stop",
        ja = "止める"
    )
    val blackNote = t("vm.blackNote",
        en = "The screen stays black until the guest OS draws on it (some OSes print boot messages only to the serial console). Progress: z2-vm console ${d}NAME",
        ja = "中の OS が画面に描くまでは黒いままです (起動の文字をシリアルにだけ出す OS もあります)。進み具合: z2-vm console ${d}NAME"
    )
    val isStopped = t("vm.isStopped",
        en = "${d}NAME is stopped",
        ja = "${d}NAME は止まっています"
    )
    val powerdown = t("vm.powerdown",
        en = "Pressed the power button of ${d}NAME; waiting up to 60 seconds for it to stop",
        ja = "${d}NAME の電源ボタンを押しました。止まるまで待ちます (最長 60 秒)"
    )
    val noResp = t("vm.noResp",
        en = "It did not stop, so the power is cut (the guest OS ignores the power button)",
        ja = "止まらないので切ります (中の OS が電源ボタンに応えていません)"
    )
    val stopped = t("vm.stopped",
        en = "Stopped ${d}NAME",
        ja = "${d}NAME を止めました"
    )
    val none = t("vm.none",
        en = "No virtual machines yet (z2-vm new NAME)",
        ja = "仮想マシンはまだありません (z2-vm new <名前>)"
    )
    val stRun = t("vm.stRun",
        en = "running",
        ja = "動いている"
    )
    val stStop = t("vm.stStop",
        en = "stopped",
        ja = "止まっている"
    )
    val notRunning = t("vm.notRunning",
        en = "${d}NAME is stopped (z2-vm start ${d}NAME)",
        ja = "${d}NAME は止まっています (z2-vm start ${d}NAME)"
    )
    val noSocat = t("vm.noSocat",
        en = "socat not found; install it from your Linux OS packages. For output only: tail -f ${d}d/serial.log",
        ja = "socat がありません。Linux の OS のパッケージで入れてください。出力だけなら: tail -f ${d}d/serial.log"
    )
    val consoleNote = t("vm.consoleNote",
        en = "Serial console. Press Ctrl+] to leave",
        ja = "シリアルのコンソールです。抜けるときは Ctrl+]"
    )
    val usage = t("vm.usage",
        en = "usage: z2-vm new|set|start|stop|list|snapshot|delete|clone|template|pause|resume|suspend|console|screen|check (z2-vm --help)",
        ja = "使い方: z2-vm new|set|start|stop|list|snapshot|delete|clone|template|pause|resume|suspend|console|screen|check (z2-vm --help)"
    )
    val unknownCmd = t("vm.unknownCmd",
        en = "unknown command: ${d}cmd (z2-vm --help)",
        ja = "知らないコマンド: ${d}cmd (z2-vm --help)"
    )
    val manageHelp = t("vm.manageHelp",
        en = "z2-vm set NAME [--mem SIZE] [--cpus N] [--iso ISO | --no-iso] [--forward [tcp:|udp:]HOST:GUEST ... | --clear-forwards]\nChanges apply at the next start. --forward replaces the rules and listens only on 127.0.0.1 (TCP by default).\nz2-vm snapshot NAME list | create TAG | restore TAG | delete TAG\nSnapshots save only the internal disk. Stop the VM first.",
        ja = "z2-vm set <名前> [--mem サイズ] [--cpus 数] [--iso ISO | --no-iso] [--forward [tcp:|udp:]端末ポート:ゲストポート ... | --clear-forwards]\n設定は次の起動から有効です。--forward は転送設定を置き換え、127.0.0.1 だけで待ち受けます (既定は TCP)。\nz2-vm snapshot <名前> list | create <タグ> | restore <タグ> | delete <タグ>\nスナップショットは内蔵ディスクだけを保存します。先に仮想マシンを止めてください。"
    )
    val busy = t("vm.busy",
        en = "another operation is in progress for ${d}1",
        ja = "${d}1 は別の操作を実行中です"
    )
    val badForward = t("vm.badForward",
        en = "use --forward [tcp:|udp:]HOST:GUEST with ports from 1 to 65535: ${d}1",
        ja = "--forward [tcp:|udp:]端末ポート:ゲストポート の形で、ポートは 1〜65535 を指定してください: ${d}1"
    )
    val duplicateForward = t("vm.duplicateForward",
        en = "the host port is already used in another rule: ${d}proto:${d}hostPort",
        ja = "同じ端末ポートの転送がすでにあります: ${d}proto:${d}hostPort"
    )
    val settingsSaved = t("vm.settingsSaved",
        en = "Updated ${d}NAME. The settings apply at the next start.",
        ja = "${d}NAME の設定を更新しました。次の起動から有効です。"
    )
    val snapshotRunning = t("vm.snapshotRunning",
        en = "stop ${d}NAME before using disk snapshots (z2-vm stop ${d}NAME)",
        ja = "ディスクのスナップショットを操作する前に ${d}NAME を止めてください (z2-vm stop ${d}NAME)"
    )
    val snapshotNoDisk = t("vm.snapshotNoDisk",
        en = "${d}NAME has no internal disk (disk.qcow2)",
        ja = "${d}NAME に内蔵ディスク (disk.qcow2) がありません"
    )
    val snapshotTag = t("vm.snapshotTag",
        en = "snapshot tags start with a letter or _ and use up to 40 letters, digits, . _ -",
        ja = "タグは英字か _ で始め、英数字と . _ - だけで 40 文字まで指定してください"
    )
    val snapshotExists = t("vm.snapshotExists",
        en = "a snapshot with this tag already exists: ${d}2",
        ja = "同じタグのスナップショットがすでにあります: ${d}2"
    )
    val deleteHelp = t("vm.deleteHelp",
        en = "z2-vm delete NAME [--yes]   delete a stopped VM and the files in its folder",
        ja = "z2-vm delete <名前> [--yes]   停止した仮想マシンと、そのフォルダ内のファイルを削除する"
    )
    val deleteBlocked = t("vm.deleteBlocked",
        en = "stop ${d}NAME and release any USB drive before deleting it (z2-vm stop ${d}NAME)",
        ja = "${d}NAME を停止し、使用中の USB があれば外してから削除してください (z2-vm stop ${d}NAME)"
    )
    val deleteLink = t("vm.deleteLink",
        en = "cannot delete a VM through a symbolic link",
        ja = "シンボリックリンク経由では仮想マシンを削除できません"
    )
    val deleteMounted = t("vm.deleteMounted",
        en = "unmount the filesystem in the VM folder before deleting it (${d}mountedPath)",
        ja = "仮想マシンのフォルダを削除する前にマウントを解除してください (${d}mountedPath)"
    )
    val deleteConfirm = t("vm.deleteConfirm",
        en = "The VM ${d}NAME and all files in this folder will be permanently deleted.",
        ja = "仮想マシン ${d}NAME と、次のフォルダ内のすべてのファイルを完全に削除します。"
    )
    val deletePrompt = t("vm.deletePrompt",
        en = "Type ${d}NAME to confirm.",
        ja = "削除するには ${d}NAME と入力してください。"
    )
    val deleteNoTerminal = t("vm.deleteNoTerminal",
        en = "confirmation requires a terminal. Pass --yes to confirm deletion without prompting",
        ja = "確認には端末が必要です。確認を省いて削除する場合は --yes を指定してください"
    )
    val deleteCancelled = t("vm.deleteCancelled",
        en = "deletion cancelled",
        ja = "削除を取り消しました"
    )
    val deleteFailed = t("vm.deleteFailed",
        en = "could not delete the VM folder: ${d}d",
        ja = "仮想マシンのフォルダを削除できません: ${d}d"
    )
    val deleteIncomplete = t("vm.deleteIncomplete",
        en = "could not finish deleting ${d}NAME. Remaining files are in ${d}staging",
        ja = "${d}NAME を削除しきれませんでした。残ったファイルは ${d}staging にあります"
    )
    val deleted = t("vm.deleted",
        en = "Deleted ${d}NAME",
        ja = "${d}NAME を削除しました"
    )
    val stopFirst = t("vm.stopFirst",
        en = "stop ${d}NAME first (z2-vm stop ${d}NAME)",
        ja = "先に ${d}NAME を止めてください (z2-vm stop ${d}NAME)"
    )
    val cloneCopying = t("vm.cloneCopying",
        en = "Copying the disk (a large disk takes a while)...",
        ja = "ディスクを写しています (大きいと時間がかかります)…"
    )
    val cloned = t("vm.cloned",
        en = "Created ${d}new as a copy of ${d}NAME",
        ja = "${d}NAME を複製して ${d}new を作りました"
    )
    val noForwardsNote = t("vm.noForwardsNote",
        en = "Port forwarding was not copied. Set it with z2-vm set ${d}new --forward HOST:GUEST",
        ja = "ポート転送は引き継いでいません。z2-vm set ${d}new --forward 端末ポート:ゲストポート で設定してください"
    )
    val noUsbNote = t("vm.noUsbNote",
        en = "The USB drive setting (--target-usb) was not copied",
        ja = "USB メモリの指定 (--target-usb) は引き継いでいません"
    )
    val templateHelp = t("vm.templateHelp",
        en = "z2-vm clone NAME NEW          copy a stopped VM as a whole (port forwarding and the USB drive are not copied)\nz2-vm template create NAME TEMPLATE | list | delete TEMPLATE [--yes]\nz2-vm new NEW --from TEMPLATE [--mem SIZE] [--cpus N] [--iso ISO]   make a VM whose disk keeps only the changes from the template\nA template is a frozen copy of a VM's disk, kept in ~/vms/.templates/. The original VM stays usable.",
        ja = "z2-vm clone <名前> <新しい名前>   止めた仮想マシンを丸ごと複製する (ポート転送と USB メモリの指定は引き継がない)\nz2-vm template create <名前> <ひな形名> | list | delete <ひな形名> [--yes]\nz2-vm new <新しい名前> --from <ひな形名> [--mem サイズ] [--cpus 数] [--iso ISO]   ひな形との差分だけのディスクで作る\nひな形は仮想マシンのディスクを写して固定したもので、~/vms/.templates/ に置かれます。元の仮想マシンはそのまま使えます。"
    )
    val templateNoDisk = t("vm.templateNoDisk",
        en = "${d}NAME has no internal disk, so it cannot become a template",
        ja = "${d}NAME には内蔵ディスクが無いので、ひな形にできません"
    )
    val templateExists = t("vm.templateExists",
        en = "a template named ${d}tname already exists",
        ja = "ひな形 ${d}tname はもうあります"
    )
    val noTemplate = t("vm.noTemplate",
        en = "no template named ${d}1 (z2-vm template list)",
        ja = "ひな形 ${d}1 はありません (z2-vm template list)"
    )
    val templateCopying = t("vm.templateCopying",
        en = "Copying the disk into the template...",
        ja = "ディスクをひな形に写しています…"
    )
    val templateDone = t("vm.templateDone",
        en = "Created template ${d}tname. Make VMs from it with z2-vm new NAME --from ${d}tname",
        ja = "ひな形 ${d}tname を作りました。z2-vm new <名前> --from ${d}tname で仮想マシンを作れます"
    )
    val templateInUse = t("vm.templateInUse",
        en = "VMs made from template ${d}tname still exist: ${d}users. Delete them first",
        ja = "ひな形 ${d}tname から作った仮想マシンがあります: ${d}users。先にそれらを削除してください"
    )
    val templateDeleteConfirm = t("vm.templateDeleteConfirm",
        en = "This permanently deletes template ${d}tname and the files in this folder:",
        ja = "ひな形 ${d}tname と、次のフォルダ内のファイルを完全に削除します:"
    )
    val templateDeleted = t("vm.templateDeleted",
        en = "Deleted template ${d}tname",
        ja = "ひな形 ${d}tname を削除しました"
    )
    val noTemplates = t("vm.noTemplates",
        en = "no templates",
        ja = "ひな形はありません"
    )
    val fromConflict = t("vm.fromConflict",
        en = "--from cannot be combined with --disk, --arch, --bios or --target-usb",
        ja = "--from と --disk・--arch・--bios・--target-usb は一緒に使えません"
    )
    val watchHelp = t("vm.watchHelp",
        en = "z2-vm set NAME --watch temp:CELSIUS:ACTION | battery:PERCENT:ACTION | mem:MB:ACTION ... | --no-watch\nWatch the phone while the VM runs (off by default). ACTION: notify (notify only), pause (pause and notify), suspend (save, stop and notify), stop (shut down and notify).\nmem is the phone's free memory. The battery is watched only while not charging. Each rule acts once, and again after the phone cools by 2 degrees, the battery recovers or 100 MB more memory is free.\nz2-vm pause NAME / z2-vm resume NAME   pause and resume by hand",
        ja = "z2-vm set <名前> --watch temp:<℃>:<動作> | battery:<%>:<動作> | mem:<MB>:<動作> ... | --no-watch\n起動中にスマホを見張ります (既定では見張りません)。動作: notify (通知だけ)・pause (一時停止して通知)・suspend (保存して止めて通知)・stop (止めて通知)。\nmem はスマホの空きメモリ。電池は充電していないときだけ見ます。同じ見張りは 1 回だけ動き、2℃ 下がる・電池が戻る・空きが 100MB 増えるとまた見張ります。\nz2-vm pause <名前> / z2-vm resume <名前>   手で一時停止・再開"
    )
    val watchBad = t("vm.watchBad",
        en = "invalid watch rule: ${d}1 (for example temp:45:pause, battery:20:notify or mem:500:suspend; actions are notify, pause, suspend and stop)",
        ja = "見張りの指定が違います: ${d}1 (例: temp:45:pause・battery:20:notify・mem:500:suspend。動作は notify・pause・suspend・stop)"
    )
    val watchDuplicate = t("vm.watchDuplicate",
        en = "the same watch is given twice: ${d}1",
        ja = "同じ見張りが 2 回あります: ${d}1"
    )
    val watchTitle = t("vm.watchTitle",
        en = "Virtual machine ${d}NAME",
        ja = "仮想マシン ${d}NAME"
    )
    val watchHot = t("vm.watchHot",
        en = "The phone is at ${d}temp°C (watch: ${d}value°C).",
        ja = "スマホの温度が ${d}temp℃ になりました (見張り ${d}value℃)。"
    )
    val watchLow = t("vm.watchLow",
        en = "The battery is at ${d}level% (watch: ${d}value%).",
        ja = "電池が ${d}level% になりました (見張り ${d}value%)。"
    )
    val watchPaused = t("vm.watchPaused",
        en = "${d}NAME is paused. Press Resume or run z2-vm resume ${d}NAME to continue.",
        ja = "${d}NAME を一時停止しました。「再開」を押すか z2-vm resume ${d}NAME で続きから動きます。"
    )
    val watchPauseFail = t("vm.watchPauseFail",
        en = "${d}NAME could not be paused (socat or python3 is needed).",
        ja = "${d}NAME を一時停止できませんでした (socat か python3 が要ります)。"
    )
    val watchStopping = t("vm.watchStopping",
        en = "Shutting down ${d}NAME.",
        ja = "${d}NAME を止めます。"
    )
    val resumeLabel = t("vm.resumeLabel",
        en = "Resume",
        ja = "再開"
    )
    val pausedNow = t("vm.pausedNow",
        en = "${d}NAME is paused (z2-vm resume ${d}NAME to continue)",
        ja = "${d}NAME を一時停止しました (z2-vm resume ${d}NAME で再開)"
    )
    val resumedNow = t("vm.resumedNow",
        en = "${d}NAME resumed",
        ja = "${d}NAME を再開しました"
    )
    val stPaused = t("vm.stPaused",
        en = "paused",
        ja = "一時停止中"
    )
    val watchWord = t("vm.watchWord",
        en = "watch",
        ja = "見張り"
    )
    val monitorFail = t("vm.monitorFail",
        en = "could not reach ${d}NAME's monitor (socat or python3 is needed)",
        ja = "${d}NAME の操作口につなげません (socat か python3 が要ります)"
    )
    val suspendHelp = t("vm.suspendHelp",
        en = "z2-vm suspend NAME   save the state (memory included) to a file and stop; z2-vm start continues from it (z2-vm start NAME --fresh [--yes] starts over)",
        ja = "z2-vm suspend <名前>   メモリの中身ごと状態をファイルに保存して止める。z2-vm start で続きから動く (z2-vm start <名前> --fresh [--yes] で最初から)"
    )
    val suspending = t("vm.suspending",
        en = "Saving the state of ${d}NAME...",
        ja = "${d}NAME の状態を保存しています…"
    )
    val suspended = t("vm.suspended",
        en = "Saved ${d}NAME and stopped it (${d}size). z2-vm start ${d}NAME continues from here",
        ja = "${d}NAME を保存して止めました (${d}size)。z2-vm start ${d}NAME で続きから動きます"
    )
    val suspendFail = t("vm.suspendFail",
        en = "could not save the state of ${d}NAME; it keeps running",
        ja = "${d}NAME の状態を保存できませんでした。そのまま動かしています"
    )
    val suspendShare = t("vm.suspendShare",
        en = "${d}NAME cannot be saved while a shared folder is mounted inside it. Unmount it in the VM (sudo umount /mnt/NAME) and try again. The VM keeps running.",
        ja = "${d}NAME の中で共有フォルダをマウントしている間は保存できません。中で外してから (sudo umount /mnt/共有名) やり直してください。そのまま動かしています"
    )
    val suspendUsb = t("vm.suspendUsb",
        en = "a VM that uses a USB drive cannot be saved (the drive may change while it is stopped)",
        ja = "USB メモリを使う仮想マシンは保存できません (止めている間に USB メモリの中身が変わることがあるため)"
    )
    val suspendOld = t("vm.suspendOld",
        en = "saving the state needs QEMU 8.2 or later",
        ja = "状態の保存には QEMU 8.2 以降が要ります"
    )
    val restoring = t("vm.restoring",
        en = "Continuing ${d}NAME from the saved state...",
        ja = "${d}NAME を保存したところから続けます…"
    )
    val restored = t("vm.restored",
        en = "${d}NAME continued from the saved state",
        ja = "${d}NAME を保存したところから再開しました"
    )
    val restoreFail = t("vm.restoreFail",
        en = "could not continue ${d}NAME from the saved state (it is kept). z2-vm start ${d}NAME --fresh starts over",
        ja = "${d}NAME を保存したところから再開できませんでした (保存は残してあります)。最初から起動するなら z2-vm start ${d}NAME --fresh"
    )
    val stateMismatch = t("vm.stateMismatch",
        en = "the memory, CPUs, ISO, shared folders or TPM of ${d}NAME differ from when it was saved. Change them back, or start over with z2-vm start ${d}NAME --fresh",
        ja = "${d}NAME のメモリ・CPU・ISO・共有フォルダ・TPM が保存したときと違います。元に戻すか、z2-vm start ${d}NAME --fresh で最初から起動してください"
    )
    val stateLocked = t("vm.stateLocked",
        en = "${d}NAME has a saved state. Memory, CPUs, the ISO, shared folders, the TPM and snapshots cannot change until it continues (z2-vm start ${d}NAME) or the state is discarded (--fresh)",
        ja = "${d}NAME は保存中です。続きから動かす (z2-vm start ${d}NAME) か保存を捨てる (--fresh) までは、メモリ・CPU・ISO・共有フォルダ・TPM・スナップショットを変えられません"
    )
    val freshConfirm = t("vm.freshConfirm",
        en = "This discards the saved state of ${d}NAME and starts it over. Type yes to continue: ",
        ja = "${d}NAME の保存を捨てて最初から起動します。続けるなら yes と打ってください: "
    )
    val freshNoTerminal = t("vm.freshNoTerminal",
        en = "confirmation requires a terminal. Pass --yes with --fresh",
        ja = "確認には端末が必要です。--fresh と一緒に --yes を指定してください"
    )
    val freshCancelled = t("vm.freshCancelled",
        en = "cancelled",
        ja = "やめました"
    )
    val stSaved = t("vm.stSaved",
        en = "saved (continues on start)",
        ja = "保存済み (続きから動きます)"
    )
    val watchMemLow = t("vm.watchMemLow",
        en = "Free memory is ${d}avail MB (watch: ${d}value MB).",
        ja = "空きメモリが ${d}avail MB になりました (見張り ${d}value MB)。"
    )
    val watchSuspending = t("vm.watchSuspending",
        en = "Saving ${d}NAME and stopping it.",
        ja = "${d}NAME を保存して止めます。"
    )
    val shareHelp = t("vm.shareHelp",
        en = "z2-vm set NAME --share FOLDER[:SHARE][:ro] ... | --no-share   share a phone folder with the VM (9p; Linux guests). SHARE defaults to the folder name, :ro makes it read-only. Applies at the next start",
        ja = "z2-vm set <名前> --share <フォルダ>[:<共有名>][:ro] ... | --no-share   スマホのフォルダを仮想マシンと共有する (9p・中が Linux のとき)。共有名を省くとフォルダ名、:ro で読むだけ。次の起動から"
    )
    val shareBad = t("vm.shareBad",
        en = "invalid share: ${d}1 (for example /sdcard/Download, ~/work:src or /sdcard/DCIM:photos:ro)",
        ja = "共有の指定が違います: ${d}1 (例: /sdcard/Download・~/work:src・/sdcard/DCIM:photos:ro)"
    )
    val shareNoDir = t("vm.shareNoDir",
        en = "no such folder: ${d}sharePath",
        ja = "フォルダがありません: ${d}sharePath"
    )
    val shareDuplicate = t("vm.shareDuplicate",
        en = "the share name ${d}shareTag is used twice",
        ja = "共有名 ${d}shareTag が 2 回あります"
    )
    val shareMissing = t("vm.shareMissing",
        en = "the shared folder is gone: ${d}sharePath (z2-vm set ${d}NAME --no-share removes the shares)",
        ja = "共有フォルダがありません: ${d}sharePath (z2-vm set ${d}NAME --no-share で共有を外せます)"
    )
    val shareHint = t("vm.shareHint",
        en = "Shared folders: run these in the Linux inside to mount them",
        ja = "共有フォルダ: 中の Linux で次を打つとマウントできます"
    )
    val shareWord = t("vm.shareWord",
        en = "shares",
        ja = "共有"
    )
    val cloudHelp = t("vm.cloudHelp",
        en = "z2-vm new NAME --cloud IMAGE [--disk SIZE] [--mem SIZE] [--cpus N] [--arch aarch64|x86_64] [--user NAME] [--ssh-key FILE.pub] [--password]   make a VM from a cloud image (cloud-init; the user and SSH keys are set on the first boot, and SSH is forwarded from a free port)",
        ja = "z2-vm new <名前> --cloud <イメージ> [--disk サイズ] [--mem サイズ] [--cpus 数] [--arch aarch64|x86_64] [--user 名前] [--ssh-key 公開鍵] [--password]   クラウド用のイメージから作る (cloud-init。最初の起動でユーザーと SSH の鍵が入り、空いているポートから SSH を転送する)"
    )
    val cloudConflict = t("vm.cloudConflict",
        en = "--cloud cannot be combined with --iso, --target-usb, --from or --bios",
        ja = "--cloud と --iso・--target-usb・--from・--bios は一緒に使えません"
    )
    val cloudNoImage = t("vm.cloudNoImage",
        en = "no such image: ${d}CLOUD",
        ja = "イメージがありません: ${d}CLOUD"
    )
    val cloudBadUser = t("vm.cloudBadUser",
        en = "invalid user name: ${d}CLOUD_USER (start with a lowercase letter; then lowercase letters, digits, _ and -)",
        ja = "ユーザー名が違います: ${d}CLOUD_USER (英小文字で始め、英小文字・数字・_・- で)"
    )
    val cloudKeyMissing = t("vm.cloudKeyMissing",
        en = "no such public key file: ${d}SSH_KEY",
        ja = "公開鍵のファイルがありません: ${d}SSH_KEY"
    )
    val cloudNoLogin = t("vm.cloudNoLogin",
        en = "there is no way to log in. Make a key (ssh-keygen -t ed25519), or pass --ssh-key or --password",
        ja = "入る方法がありません。鍵を作る (ssh-keygen -t ed25519) か、--ssh-key か --password を指定してください"
    )
    val cloudPassTty = t("vm.cloudPassTty",
        en = "entering a password needs a terminal",
        ja = "パスワードの入力には端末が要ります"
    )
    val cloudPassPrompt = t("vm.cloudPassPrompt",
        en = "Password for ${d}CLOUD_USER: ",
        ja = "${d}CLOUD_USER のパスワード: "
    )
    val cloudPassAgain = t("vm.cloudPassAgain",
        en = "Again: ",
        ja = "もう一度: "
    )
    val cloudPassMismatch = t("vm.cloudPassMismatch",
        en = "the passwords do not match",
        ja = "パスワードが一致しません"
    )
    val cloudConverting = t("vm.cloudConverting",
        en = "Copying the image...",
        ja = "イメージを写しています…"
    )
    val cloudSeedFail = t("vm.cloudSeedFail",
        en = "could not make the cloud-init disk (mkfs.fat and mcopy are needed: dosfstools, mtools)",
        ja = "cloud-init の設定ディスクを作れませんでした (mkfs.fat と mcopy が要ります: dosfstools・mtools)"
    )
    val cloudNoPort = t("vm.cloudNoPort",
        en = "no free port for SSH was found. Add one with z2-vm set ${d}name --forward PORT:22",
        ja = "SSH 用の空いているポートが見つかりませんでした。z2-vm set ${d}name --forward 番号:22 で付けてください"
    )
    val cloudReady = t("vm.cloudReady",
        en = "On the first start, cloud-init creates the user ${d}CLOUD_USER (it takes a few minutes).",
        ja = "最初の起動で cloud-init がユーザー ${d}CLOUD_USER を作ります (数分かかります)。"
    )
    val cloudSshHint = t("vm.cloudSshHint",
        en = "SSH: ssh -p ${d}sshPort ${d}CLOUD_USER@127.0.0.1",
        ja = "SSH: ssh -p ${d}sshPort ${d}CLOUD_USER@127.0.0.1"
    )
    val tpmHelp = t("vm.tpmHelp",
        en = "z2-vm new NAME ... --tpm / z2-vm set NAME --tpm | --no-tpm   give the VM a virtual TPM 2.0 (swtpm; needed by Windows 11). Its contents stay in the VM folder (tpm/)",
        ja = "z2-vm new <名前> ... --tpm / z2-vm set <名前> --tpm | --no-tpm   仮想の TPM 2.0 を付ける (swtpm。Windows 11 に要る)。TPM の中身は仮想マシンのフォルダ (tpm/) に残る"
    )
    val tpmNoSwtpm = t("vm.tpmNoSwtpm",
        en = "swtpm is not installed. Install it from your Linux OS packages (Arch: pacman -S swtpm)",
        ja = "swtpm がありません。Linux の OS のパッケージで入れてください (Arch: pacman -S swtpm)"
    )
    val tpmFail = t("vm.tpmFail",
        en = "could not start the virtual TPM (see ${d}d/tpm.log)",
        ja = "仮想の TPM を起動できませんでした (詳しくは ${d}d/tpm.log)"
    )
    val header = (help + "\n\n" + manageHelp + "\n" + deleteHelp + "\n" + templateHelp + "\n" + watchHelp + "\n" + suspendHelp + "\n" + shareHelp + "\n" + cloudHelp + "\n" + tpmHelp).lines().joinToString("\n") { "# $it" }
    return "#!/bin/sh\n$header\n" + """
        |case "${d}1" in
        |  ''|-h|--help|help) awk 'NR>1 && /^#/ { sub(/^# ?/, ""); print; next } NR>1 && NF { exit }' "${d}0"; exit 0 ;;
        |esac
        |
        |VMS=${d}{Z2VM_HOME:-${d}HOME/vms}
        |case "${d}VMS" in /*) ;; *) VMS=${d}PWD/${d}VMS ;; esac
        |die() { echo "z2-vm: ${d}*" >&2; exit 1; }
        |have() { command -v "${d}1" >/dev/null 2>&1; }
        |need() { have "${d}1" || die "${noTool}"; }
        |
        |valid_name() {
        |  case "${d}1" in ''|*[!A-Za-z0-9._-]*|.*) die "${badName}" ;; esac
        |  [ ${d}{#1} -le 40 ] || die "${badName}"
        |}
        |vm_dir() { valid_name "${d}1"; d=${d}VMS/${d}1; [ -f "${d}d/vm.conf" ] || die "${noVm}"; }
        |lock_vm() {
        |  vm_dir "${d}1"
        |  need flock
        |  exec 9>>"${d}d/.lock"
        |  flock -n 9 || die "${busy}"
        |  # 削除と作り直しが重なると、開いたロックが以前の VM を指している場合がある。
        |  [ /proc/self/fd/9 -ef "${d}d/.lock" ] || die "${busy}"
        |}
        |load() {
        |  vm_dir "${d}1"; NAME=${d}1; ARCH=; MEM=; CPUS=; ISO=; DISK=; FIRMWARE=; USB=; FORWARDS=; WATCH=; SHARES=; CLOUD_USER=; TPM=; . "${d}d/vm.conf" || exit 1
        |}
        |# UNIX ソケットのパスが 108 バイトに収まるよう、短い /tmp に置く
        |runtime_paths() {
        |  run=/tmp/z2vm.${d}(id -u); mkdir -p "${d}run" && chmod 700 "${d}run" || exit 1
        |  mon=${d}run/${d}NAME.mon; ser=${d}run/${d}NAME.ser
        |}
        |# ひな形は ~/vms/.templates/<名前>/ (disk.qcow2・uefi-vars.fd・template.conf)。仮想マシンの名前は . で始まれないので重ならない
        |TPL=${d}VMS/.templates
        |tpl_dir() { valid_name "${d}1"; t=${d}TPL/${d}1; [ -f "${d}t/template.conf" ] || die "${noTemplate}"; }
        |lock_tpl() {  # ひな形のロックは fd 8 (仮想マシンは 9)
        |  tpl_dir "${d}1"
        |  need flock
        |  exec 8>>"${d}t/.lock"
        |  flock -n 8 || die "${busy}"
        |  [ /proc/self/fd/8 -ef "${d}t/.lock" ] || die "${busy}"
        |}
        |# 作りかけ (複製・ひな形) のフォルダ。失敗や Ctrl+C で終わったら消す
        |partial=
        |trap '[ -z "${d}partial" ] || rm -rf -- "${d}partial"' EXIT
        |trap 'exit 130' INT TERM HUP
        |running() {
        |  pid=${d}(cat "${d}d/qemu.pid" 2>/dev/null) || return 1
        |  case "${d}pid" in ''|*[!0-9]*) return 1 ;; esac
        |  [ "${d}pid" -gt 0 ] 2>/dev/null && kill -0 "${d}pid" 2>/dev/null
        |}
        |
        |avail_mb() { awk '/^MemAvailable:/ { print int(${d}2 / 1024) }' /proc/meminfo 2>/dev/null; }
        |to_mb() {
        |  case "${d}1" in *[GgMm]) number=${d}{1%?} ;; *) number=${d}1 ;; esac
        |  case "${d}number" in ''|*[!0-9]*) return 1 ;; esac
        |  awk -v size="${d}1" 'BEGIN {
        |    mb = size + 0
        |    if (size ~ /[Gg]${d}/) mb *= 1024
        |    if (mb < 1 || mb > 2147483647) exit 1
        |    printf "%.0f\n", mb
        |  }'
        |}
        |
        |validate_cpus() {
        |  case "${d}CPUS" in ''|*[!0-9]*) die "${cpusBad}" ;; esac
        |  CPUS=${d}{CPUS#"${d}{CPUS%%[!0]*}"}
        |  [ -n "${d}CPUS" ] && [ "${d}CPUS" -le 2147483647 ] 2>/dev/null || die "${cpusBad}"
        |}
        |
        |resolve_iso() {
        |  [ -f "${d}ISO" ] || die "${isoNotFound}: ${d}ISO"
        |  case "${d}ISO" in /*) ;; *) ISO=${d}PWD/${d}ISO ;; esac
        |}
        |
        |conf_setting() {
        |  value=${d}(printf '%s.' "${d}2" | sed "s/'/'\\\\''/g") || return 1
        |  printf "%s='%s'\n" "${d}1" "${d}{value%.}"
        |}
        |write_config() {
        |  conf=${d}(mktemp "${d}d/.vm.conf.XXXXXX") || return 1
        |  if {
        |    printf '%s\n' "${confHeader}" &&
        |    conf_setting ARCH "${d}ARCH" &&
        |    conf_setting MEM "${d}MEM" &&
        |    conf_setting CPUS "${d}CPUS" &&
        |    conf_setting ISO "${d}ISO" &&
        |    conf_setting DISK "${d}DISK" &&
        |    conf_setting FIRMWARE "${d}FIRMWARE" &&
        |    conf_setting USB "${d}USB" &&
        |    conf_setting FORWARDS "${d}FORWARDS" &&
        |    conf_setting WATCH "${d}WATCH" &&
        |    conf_setting SHARES "${d}SHARES" &&
        |    conf_setting CLOUD_USER "${d}CLOUD_USER" &&
        |    conf_setting TPM "${d}TPM"
        |  } > "${d}conf" && mv -f "${d}conf" "${d}d/vm.conf"; then return 0; fi
        |  rm -f "${d}conf"
        |  return 1
        |}
        |
        |add_forward() {
        |  case "${d}1" in
        |    tcp:*|udp:*) proto=${d}{1%%:*}; ports=${d}{1#*:} ;;
        |    *) proto=tcp; ports=${d}1 ;;
        |  esac
        |  case "${d}ports" in *:*) ;; *) die "${badForward}" ;; esac
        |  hostPort=${d}{ports%:*}; guestPort=${d}{ports#*:}
        |  for number in "${d}hostPort" "${d}guestPort"; do
        |    case "${d}number" in ''|*[!0-9]*) die "${badForward}" ;; esac
        |  done
        |  hostPort=${d}{hostPort#"${d}{hostPort%%[!0]*}"}
        |  guestPort=${d}{guestPort#"${d}{guestPort%%[!0]*}"}
        |  for number in "${d}hostPort" "${d}guestPort"; do
        |    [ -n "${d}number" ] && [ ${d}{#number} -le 5 ] && [ "${d}number" -le 65535 ] || die "${badForward}"
        |  done
        |  case " ${d}forwards " in *" ${d}proto:${d}hostPort:"*) die "${duplicateForward}" ;; esac
        |  forwards=${d}{forwards:+"${d}forwards "}${d}proto:${d}hostPort:${d}guestPort
        |}
        |
        |network_options() (
        |  set -f
        |  forwards=
        |  for rule in ${d}FORWARDS; do add_forward "${d}rule"; done
        |  net=user,model=virtio-net-pci
        |  for rule in ${d}forwards; do
        |    proto=${d}{rule%%:*}; ports=${d}{rule#*:}
        |    net=${d}net,hostfwd=${d}proto:127.0.0.1:${d}{ports%:*}-:${d}{ports#*:}
        |  done
        |  printf '%s\n' "${d}net"
        |)
        |
        |# QEMU のカンマ区切りのオプションではファイル名のカンマを重ねる
        |qemu_escape() {
        |  escaped=${d}(printf '%s.' "${d}1" | sed 's/,/,,/g') || exit 1
        |  escaped=${d}{escaped%.}
        |}
        |
        |kvm_state() {
        |  [ "${d}(uname -m)" = aarch64 ] || { echo "${kvmArch}"; return; }
        |  [ -e /dev/kvm ] || { echo "${kvmNoDev}"; return; }
        |  [ -r /dev/kvm ] && [ -w /dev/kvm ] || { echo "${kvmNoPerm}"; return; }
        |  echo ok
        |}
        |
        |# UEFI の本体 (CODE) と変数のひな形 (VARS)。ディストロごとに置き場が違う
        |fw_paths() {
        |  CODE=; VARS=
        |  case "${d}ARCH" in
        |    aarch64) for c in /usr/share/AAVMF/AAVMF_CODE.fd /usr/share/edk2/aarch64/QEMU_EFI.fd /usr/share/qemu-efi-aarch64/QEMU_EFI.fd; do
        |               [ -f "${d}c" ] && { CODE=${d}c; break; }; done
        |             for v in /usr/share/AAVMF/AAVMF_VARS.fd /usr/share/edk2/aarch64/QEMU_VARS.fd; do [ -f "${d}v" ] && { VARS=${d}v; break; }; done ;;
        |    x86_64)  for c in /usr/share/edk2/x64/OVMF_CODE.4m.fd /usr/share/OVMF/OVMF_CODE_4M.fd /usr/share/OVMF/OVMF_CODE.fd /usr/share/ovmf/OVMF.fd; do
        |               [ -f "${d}c" ] && { CODE=${d}c; break; }; done
        |             for v in /usr/share/edk2/x64/OVMF_VARS.4m.fd /usr/share/OVMF/OVMF_VARS_4M.fd /usr/share/OVMF/OVMF_VARS.fd; do [ -f "${d}v" ] && { VARS=${d}v; break; }; done ;;
        |  esac
        |}
        |
        |cmd_check() {
        |  echo "CPU: ${d}(uname -m)"
        |  s=${d}(kvm_state)
        |  if [ "${d}s" = ok ]; then echo "${chkKvmOk}"
        |  else echo "${chkKvmNo}: ${d}s"; echo "${chkTcg}"; fi
        |  for b in qemu-system-aarch64 qemu-system-x86_64 qemu-img swtpm; do
        |    if have "${d}b"; then echo "${d}b: ${found}"; else echo "${d}b: ${missing}"; fi
        |  done
        |  echo "${freeMem}: ${d}(avail_mb) MB"
        |}
        |
        |# swtpm を 1 回分起こす (QEMU が 1 度つないで離れると終わるので、起動の試しごとに起こす)
        |tpm_start() {
        |  mkdir -p "${d}d/tpm" || die "${tpmFail}"
        |  rm -f "${d}tpmSock" "${d}tpmSock.pid"
        |  swtpm socket --tpm2 --tpmstate dir="${d}d/tpm" --ctrl type=unixio,path="${d}tpmSock" \
        |    --terminate --daemon --pid file="${d}tpmSock.pid" --log file="${d}d/tpm.log" 9>&- || die "${tpmFail}"
        |  i=0; while [ ! -S "${d}tpmSock" ] && [ "${d}i" -lt 25 ]; do sleep 0.2; i=${d}((i + 1)); done
        |  [ -S "${d}tpmSock" ] || die "${tpmFail}"
        |}
        |tpm_stop() {  # QEMU が起きなかったとき、つながれずに残った swtpm を止める
        |  tpmPid=${d}(cat "${d}tpmSock.pid" 2>/dev/null)
        |  case "${d}tpmPid" in ''|*[!0-9]*) ;; *) kill "${d}tpmPid" 2>/dev/null ;; esac
        |  rm -f "${d}tpmSock" "${d}tpmSock.pid"
        |}
        |
        |# cloud-init (NoCloud): 中の OS が最初の起動で読む設定ディスク (FAT・ラベル CIDATA) を作る。
        |# ISO を作る道具 (xorriso など) は要らない。z2-disk と同じ mkfs.fat・mcopy を使う
        |cloud_keys() {  # 入れる公開鍵 (1 行 1 本)
        |  if [ -n "${d}SSH_KEY" ]; then cat -- "${d}SSH_KEY"; return; fi
        |  for k in "${d}HOME/.ssh/id_ed25519.pub" "${d}HOME/.ssh/id_ecdsa.pub" "${d}HOME/.ssh/id_rsa.pub" "${d}HOME/.ssh/z2term_app.pub"; do
        |    if [ -f "${d}k" ]; then cat -- "${d}k"; fi
        |  done
        |}
        |yaml_quote() { printf "'%s'" "${d}(printf '%s' "${d}1" | sed "s/'/''/g")"; }
        |make_seed() {  # ${d}1 = 書き先 (seed.img)
        |  seedDir=${d}(mktemp -d) || return 1
        |  {
        |    echo '#cloud-config'
        |    echo 'users:'
        |    echo "  - name: ${d}CLOUD_USER"
        |    echo '    sudo: ALL=(ALL) NOPASSWD:ALL'
        |    if [ -n "${d}passHash" ]; then
        |      echo '    lock_passwd: false'
        |      echo "    passwd: ${d}(yaml_quote "${d}passHash")"
        |    elif [ -n "${d}passPlain" ]; then
        |      echo '    lock_passwd: false'
        |      echo "    plain_text_passwd: ${d}(yaml_quote "${d}passPlain")"
        |    fi
        |    if [ -n "${d}keys" ]; then
        |      echo '    ssh_authorized_keys:'
        |      printf '%s\n' "${d}keys" | while IFS= read -r k; do
        |        [ -z "${d}k" ] || echo "      - ${d}(yaml_quote "${d}k")"
        |      done
        |    fi
        |    echo 'ssh_pwauth: false'
        |  } > "${d}seedDir/user-data" &&
        |  printf 'instance-id: z2vm-%s-%s\nlocal-hostname: %s\n' "${d}name" "${d}(date +%s)" "${d}name" > "${d}seedDir/meta-data" &&
        |  rm -f "${d}1" && mkfs.fat -C -n CIDATA "${d}1" 2048 >/dev/null &&
        |  MTOOLS_SKIP_CHECK=1 mcopy -i "${d}1" "${d}seedDir/user-data" "${d}seedDir/meta-data" ::/
        |  seedStatus=${d}?
        |  rm -rf "${d}seedDir"
        |  return "${d}seedStatus"
        |}
        |# SSH 用の端末側のポート: 待ち受け中のものと、ほかの仮想マシンの転送に使う予定のものを避けて 2222 から
        |port_in_use() {
        |  hex=${d}(printf '%04X' "${d}1")
        |  if awk -v h=":${d}hex" 'FNR > 1 && ${d}4 == "0A" && substr(${d}2, length(${d}2) - 4) == h { found = 1 } END { exit !found }' /proc/net/tcp /proc/net/tcp6 2>/dev/null; then return 0; fi
        |  for c in "${d}VMS"/*/vm.conf; do
        |    [ -f "${d}c" ] || continue
        |    if grep -q "tcp:${d}1:" "${d}c"; then return 0; fi
        |  done
        |  return 1
        |}
        |free_ssh_port() {
        |  port=2222
        |  while [ "${d}port" -lt 2300 ]; do
        |    port_in_use "${d}port" || { echo "${d}port"; return 0; }
        |    port=${d}((port + 1))
        |  done
        |  return 1
        |}
        |ssh_hint() {  # 中の 22 番への転送があれば、入り方を出す
        |  [ -n "${d}CLOUD_USER" ] || return 0
        |  for rule in ${d}FORWARDS; do
        |    case "${d}rule" in tcp:*:22) sshPort=${d}{rule#tcp:}; sshPort=${d}{sshPort%:22}; echo "${cloudSshHint}"; return 0 ;; esac
        |  done
        |}
        |
        |cmd_new() {
        |  name=${d}1; shift; valid_name "${d}name"
        |  d=${d}VMS/${d}name; [ -e "${d}d" ] && die "${exists}"
        |  ISO=; DISK=32G; MEM=1G; CPUS=4; ARCH=; FIRMWARE=uefi; USB=; FORWARDS=; diskset=0
        |  FROM=; isoset=0; memset=0; cpusset=0; archset=0; biosset=0
        |  CLOUD=; CLOUD_USER=; SSH_KEY=; askPass=0; passHash=; passPlain=; keys=; TPM=
        |  while [ ${d}# -gt 0 ]; do
        |    case "${d}1" in
        |      --iso|--disk|--mem|--cpus|--arch|--from|--cloud|--user|--ssh-key) [ ${d}# -ge 2 ] || die "${usage}" ;;
        |    esac
        |    case "${d}1" in
        |      --iso) ISO=${d}2; isoset=1; shift 2 ;;
        |      --disk) DISK=${d}2; diskset=1; shift 2 ;;
        |      --mem) MEM=${d}2; memset=1; shift 2 ;;
        |      --cpus) CPUS=${d}2; cpusset=1; shift 2 ;;
        |      --arch) ARCH=${d}2; archset=1; shift 2 ;;
        |      --from) FROM=${d}2; shift 2 ;;
        |      --cloud) CLOUD=${d}2; shift 2 ;;
        |      --user) CLOUD_USER=${d}2; shift 2 ;;
        |      --ssh-key) SSH_KEY=${d}2; shift 2 ;;
        |      --password) askPass=1; shift ;;
        |      --bios) FIRMWARE=bios; biosset=1; shift ;;
        |      --tpm) TPM=1; shift ;;
        |      --target-usb) USB=auto; shift
        |        case "${d}{1:-}" in [0-9]*|/dev/bus/usb/*) USB=${d}1; shift ;; esac ;;
        |      *) die "${unknownOpt}" ;;
        |    esac
        |  done
        |  # ひな形から: 種類・ファームウェア・ディスクはひな形のもの。メモリ・CPU・ISO は指定があればそれを使う
        |  if [ -n "${d}FROM" ]; then
        |    [ "${d}diskset" = 0 ] && [ -z "${d}USB" ] && [ "${d}archset" = 0 ] && [ "${d}biosset" = 0 ] || die "${fromConflict}"
        |    lock_tpl "${d}FROM"
        |    uMEM=${d}MEM; uCPUS=${d}CPUS; uISO=${d}ISO
        |    . "${d}t/template.conf" || exit 1
        |    [ "${d}memset" = 0 ] || MEM=${d}uMEM
        |    [ "${d}cpusset" = 0 ] || CPUS=${d}uCPUS
        |    if [ "${d}isoset" = 1 ]; then ISO=${d}uISO; elif [ -n "${d}ISO" ] && [ ! -f "${d}ISO" ]; then ISO=; fi
        |    DISK=from:${d}FROM
        |  fi
        |  # クラウド用のイメージから: 入る方法 (鍵・パスワード) を先に決める
        |  if [ -n "${d}CLOUD" ]; then
        |    [ "${d}isoset" = 0 ] && [ -z "${d}USB" ] && [ -z "${d}FROM" ] && [ "${d}biosset" = 0 ] || die "${cloudConflict}"
        |    [ -f "${d}CLOUD" ] || die "${cloudNoImage}"
        |    [ -n "${d}CLOUD_USER" ] || CLOUD_USER=user
        |    case "${d}CLOUD_USER" in [a-z]*) ;; *) die "${cloudBadUser}" ;; esac
        |    case "${d}CLOUD_USER" in *[!a-z0-9_-]*) die "${cloudBadUser}" ;; esac
        |    [ ${d}{#CLOUD_USER} -le 32 ] || die "${cloudBadUser}"
        |    if [ -n "${d}SSH_KEY" ] && [ ! -f "${d}SSH_KEY" ]; then die "${cloudKeyMissing}"; fi
        |    keys=${d}(cloud_keys | grep -E '^(ssh-|ecdsa-|sk-)')
        |    if [ "${d}askPass" = 1 ]; then
        |      [ -t 0 ] || die "${cloudPassTty}"
        |      printf '%s' "${cloudPassPrompt}"; stty -echo 2>/dev/null; IFS= read -r pass1; stty echo 2>/dev/null; echo
        |      printf '%s' "${cloudPassAgain}"; stty -echo 2>/dev/null; IFS= read -r pass2; stty echo 2>/dev/null; echo
        |      [ -n "${d}pass1" ] && [ "${d}pass1" = "${d}pass2" ] || die "${cloudPassMismatch}"
        |      # 設定ディスクに平文を置かないよう、できれば SHA-512 のハッシュにする
        |      if have openssl; then passHash=${d}(printf '%s' "${d}pass1" | openssl passwd -6 -stdin 2>/dev/null); fi
        |      [ -n "${d}passHash" ] || passPlain=${d}pass1
        |      pass1=; pass2=
        |    fi
        |    [ -n "${d}keys" ] || [ "${d}askPass" = 1 ] || die "${cloudNoLogin}"
        |    need mkfs.fat; need mcopy
        |    [ "${d}diskset" = 1 ] || DISK=16G
        |    isoname=${d}{CLOUD##*/}
        |  fi
        |  [ -n "${d}CLOUD" ] || isoname=
        |  if [ -n "${d}ISO" ]; then
        |    resolve_iso
        |    isoname=${d}{ISO##*/}
        |  fi
        |  if [ -z "${d}ARCH" ]; then
        |    case "${d}(printf '%s' "${d}isoname" | tr 'A-Z' 'a-z')" in
        |      *aarch64*|*arm64*) ARCH=aarch64 ;;
        |      *x86_64*|*amd64*|*x64*|*win*) ARCH=x86_64 ;;
        |      *) ARCH=aarch64; [ -n "${d}ISO" ] && echo "${archGuess}" ;;
        |    esac
        |  fi
        |  case "${d}ARCH" in aarch64|x86_64) ;; *) die "${archBad}" ;; esac
        |  [ "${d}ARCH" = aarch64 ] && [ "${d}FIRMWARE" = bios ] && die "${biosArm}"
        |  [ -z "${d}TPM" ] || have swtpm || die "${tpmNoSwtpm}"
        |  to_mb "${d}MEM" >/dev/null || die "${memBad}"
        |  validate_cpus
        |  # USB メモリへ入れるときは内蔵のディスクを作らない (インストーラが間違えてそちらへ入れないように)
        |  [ -n "${d}USB" ] && [ ${d}diskset = 0 ] && DISK=none
        |  [ -n "${d}USB" ] && need z2-disk
        |  need qemu-img
        |  mkdir -p "${d}VMS" || exit 1
        |  mkdir "${d}d" || exit 1
        |  if [ -n "${d}CLOUD" ]; then
        |    # イメージは写して使う (元のファイルを消しても動くように)。大きくするだけで小さくはしない
        |    partial=${d}d
        |    echo "${cloudConverting}"
        |    progress=; [ ! -t 1 ] || progress=-p
        |    qemu-img convert ${d}progress -O qcow2 -- "${d}CLOUD" "${d}d/disk.qcow2" || die "${diskFail}"
        |    current=${d}(qemu-img info --output=json -- "${d}d/disk.qcow2" | sed -n 's/^ *"virtual-size": *\([0-9]*\).*/\1/p' | head -n 1)
        |    wantMb=${d}(to_mb "${d}DISK") || die "${diskFail}"
        |    if [ -n "${d}current" ] && [ ${d}((wantMb * 1048576)) -gt "${d}current" ]; then
        |      qemu-img resize -q -- "${d}d/disk.qcow2" "${d}DISK" || die "${diskFail}"
        |    fi
        |    make_seed "${d}d/seed.img" || die "${cloudSeedFail}"
        |    if sshPort=${d}(free_ssh_port); then FORWARDS=tcp:${d}sshPort:22; else echo "${cloudNoPort}"; fi
        |  elif [ -n "${d}FROM" ]; then
        |    # ひな形を元にした差分だけのディスク。ひな形のディスクは読むだけで、書き込みはこちらに入る
        |    qemu-img create -q -f qcow2 -b "${d}t/disk.qcow2" -F qcow2 -- "${d}d/disk.qcow2" || { rm -rf "${d}d"; die "${diskFail}"; }
        |  elif [ "${d}DISK" != none ]; then
        |    qemu-img create -q -f qcow2 -- "${d}d/disk.qcow2" "${d}DISK" || { rm -rf "${d}d"; die "${diskFail}"; }
        |  fi
        |  if [ "${d}FIRMWARE" = uefi ]; then
        |    fw_paths
        |    [ -n "${d}CODE" ] && [ -n "${d}VARS" ] || { rm -rf "${d}d"; die "${noUefi}"; }
        |    # ひな形の UEFI の変数 (入れた OS の起動の登録) があれば引き継ぐ
        |    varsFrom=${d}VARS
        |    [ -z "${d}FROM" ] || [ ! -f "${d}t/uefi-vars.fd" ] || varsFrom=${d}t/uefi-vars.fd
        |    cp "${d}varsFrom" "${d}d/uefi-vars.fd" || { rm -rf "${d}d"; exit 1; }
        |  fi
        |  write_config || { rm -rf "${d}d"; exit 1; }
        |  partial=
        |  if [ -n "${d}CLOUD" ]; then
        |    echo "${created}: ${d}d  (${d}ARCH, ${memory} ${d}MEM, CPU ${d}CPUS, ${disk} ${d}DISK, ${d}isoname)"
        |    echo "${cloudReady}"
        |    ssh_hint
        |  else
        |    echo "${created}: ${d}d  (${d}ARCH, ${memory} ${d}MEM, CPU ${d}CPUS, ${disk} ${d}DISK${d}{isoname:+, ISO ${d}isoname})"
        |  fi
        |  echo "${startHint}"
        |}
        |
        |cmd_set() {
        |  lock_vm "${d}1"; load "${d}1"; shift
        |  [ ${d}# -gt 0 ] || die "${usage}"
        |  update_forwards=0; forwards=; update_watch=0; watches=; update_shares=0; shares=
        |  while [ ${d}# -gt 0 ]; do
        |    case "${d}1" in
        |      --mem|--cpus|--iso|--forward|--watch|--share) [ ${d}# -ge 2 ] || die "${usage}" ;;
        |    esac
        |    case "${d}1" in
        |      --mem) state_locked; MEM=${d}2; to_mb "${d}MEM" >/dev/null || die "${memBad}"; shift 2 ;;
        |      --cpus) state_locked; CPUS=${d}2; validate_cpus; shift 2 ;;
        |      --iso) state_locked; ISO=${d}2; resolve_iso; shift 2 ;;
        |      --no-iso) state_locked; ISO=; shift ;;
        |      --forward) add_forward "${d}2"; update_forwards=1; shift 2 ;;
        |      --clear-forwards) update_forwards=1; shift ;;
        |      --watch) add_watch "${d}2"; update_watch=1; shift 2 ;;
        |      --no-watch) update_watch=1; shift ;;
        |      --share) state_locked; add_share "${d}2"; update_shares=1; shift 2 ;;
        |      --tpm) state_locked; have swtpm || die "${tpmNoSwtpm}"; TPM=1; shift ;;
        |      --no-tpm) state_locked; TPM=; shift ;;
        |      --no-share) state_locked; update_shares=1; shift ;;
        |      *) die "${unknownOpt}" ;;
        |    esac
        |  done
        |  [ "${d}update_forwards" = 0 ] || FORWARDS=${d}forwards
        |  [ "${d}update_watch" = 0 ] || WATCH=${d}watches
        |  [ "${d}update_shares" = 0 ] || SHARES=${d}shares
        |  write_config || exit 1
        |  echo "${settingsSaved}"
        |}
        |
        |cmd_snapshot() {
        |  lock_vm "${d}1"; load "${d}1"; shift
        |  case "${d}1" in
        |    list) [ ${d}# -eq 1 ] || die "${usage}"; op=-l ;;
        |    create|restore|delete)
        |      [ ${d}# -eq 2 ] || die "${usage}"
        |      case "${d}2" in
        |        [A-Za-z_]*) case "${d}2" in *[!A-Za-z0-9._-]*) die "${snapshotTag}" ;; esac ;;
        |        *) die "${snapshotTag}" ;;
        |      esac
        |      [ ${d}{#2} -le 40 ] || die "${snapshotTag}"
        |      case "${d}1" in create) op=-c ;; restore) op=-a ;; delete) op=-d ;; esac ;;
        |    *) die "${usage}" ;;
        |  esac
        |  running && die "${snapshotRunning}"
        |  [ "${d}op" = -l ] || [ "${d}op" = -c ] || state_locked
        |  [ -f "${d}d/disk.qcow2" ] || die "${snapshotNoDisk}"
        |  need qemu-img
        |  if [ "${d}op" = -c ]; then
        |    snapshots=${d}(LC_ALL=C qemu-img snapshot -f qcow2 -l "${d}d/disk.qcow2") || exit 1
        |    if printf '%s\n' "${d}snapshots" | awk -v tag="${d}2" '${d}1 ~ /^[0-9]+${d}/ && ${d}2 == tag { found = 1 } END { exit !found }'; then
        |      die "${snapshotExists}"
        |    fi
        |  fi
        |  shift
        |  qemu-img snapshot -f qcow2 "${d}op" "${d}@" "${d}d/disk.qcow2"
        |}
        |
        |# QEMU の操作口 (monitor) へ 1 行送る。socat が無ければ python3
        |monitor() {
        |  if have socat; then printf '%s\n' "${d}1" | socat - "UNIX-CONNECT:${d}mon" >/dev/null 2>&1
        |  elif have python3; then python3 -c 'import socket,sys,time
        |s=socket.socket(socket.AF_UNIX); s.connect(sys.argv[1]); time.sleep(0.2); s.sendall((sys.argv[2]+"\n").encode()); time.sleep(0.3)' "${d}mon" "${d}1" 2>/dev/null
        |  else return 1; fi
        |}
        |
        |# 操作口に 1 行送って返事を出す (保存の進み具合・動いているかを見る)
        |monitor_ask() {
        |  if have socat; then printf '%s\n' "${d}1" | socat -t 2 - "UNIX-CONNECT:${d}mon" 2>/dev/null | tr -d '\r'
        |  elif have python3; then python3 -c 'import socket,sys,time
        |s=socket.socket(socket.AF_UNIX); s.connect(sys.argv[1]); time.sleep(0.2); s.sendall((sys.argv[2]+"\n").encode())
        |s.settimeout(1.0); out=b""
        |try:
        |    while True:
        |        b=s.recv(4096)
        |        if not b: break
        |        out+=b
        |except Exception: pass
        |sys.stdout.write(out.decode("utf-8","replace").replace("\r",""))' "${d}mon" "${d}1" 2>/dev/null
        |  else return 1; fi
        |}
        |# 「paused (inmigrate)」のようにかっこが付くときは、かっこの中が本当の状態
        |vm_status() { monitor_ask 'info status' | sed -n -e 's/^VM status: .*(\([a-z-]*\)).*/\1/p' -e 't' -e 's/^VM status: *\([a-z-]*\).*/\1/p' | head -n 1; }
        |# ファイルへの保存 (migrate file:) は QEMU 8.2 から
        |file_migration() {
        |  ver=${d}("${d}1" --version 2>/dev/null | sed -n 's/.*version \([0-9]*\)\.\([0-9]*\).*/\1 \2/p' | head -n 1)
        |  set -- ${d}ver
        |  [ -n "${d}1" ] && { [ "${d}1" -gt 8 ] || { [ "${d}1" = 8 ] && [ "${d}2" -ge 2 ]; }; }
        |}
        |# 保存がある間は、続きから動けなくなる変更 (メモリ・CPU・ISO・スナップショットを戻す) を断る
        |state_locked() { [ ! -f "${d}d/state.bin" ] || die "${stateLocked}"; }
        |
        |open_screen() {
        |  port=${d}(cat "${d}d/vnc.port" 2>/dev/null) || die "${noPort}"
        |  if have z2-vnc; then z2-vnc --no-password "127.0.0.1:${d}port" 9>&- >/dev/null 2>&1 || echo "${screen}: VNC 127.0.0.1:${d}port"
        |  else echo "${screen}: VNC 127.0.0.1:${d}port"; fi
        |}
        |
        |# --target-usb: z2-disk に VM 専用でつないでもらい、その操作が返した場所を使う。
        |usb_attach() {
        |  usb_detach || exit 1
        |  usbOwner=${d}(cd "${d}d" && pwd -P) || die "${usbFail}"
        |  usbTarget=${d}USB; [ "${d}usbTarget" != auto ] || usbTarget=
        |  upath=${d}(Z2DISK_VM_DIR="${d}usbOwner" z2-disk attach "${d}usbTarget" 9>&-) || die "${usbFail}"
        |  if [ -z "${d}upath" ] || [ ! -f "${d}upath/disk" ]; then usb_detach; die "${usbFail}"; fi
        |  echo "${usbAttached}"
        |}
        |usb_detach() {
        |  [ -n "${d}USB" ] || [ -f "${d}d/usb.attached" ] || return 0
        |  need z2-disk
        |  usbOwner=${d}(cd "${d}d" && pwd -P) || return 1
        |  Z2DISK_VM_DIR="${d}usbOwner" z2-disk detach 9>&-
        |}
        |
        |cmd_start() {
        |  lock_vm "${d}1"; load "${d}1"; shift
        |  useiso=1; screen=1; fresh=0; freshYes=0; isoGiven=0
        |  while [ ${d}# -gt 0 ]; do
        |    case "${d}1" in
        |      --no-iso) useiso=0; isoGiven=1 ;;
        |      --no-screen) screen=0 ;;
        |      --fresh) fresh=1 ;;
        |      --yes) freshYes=1 ;;
        |      *) die "${unknownOpt}" ;;
        |    esac; shift
        |  done
        |  if running; then echo "${running}"; [ ${d}screen = 1 ] && open_screen; exit 0; fi
        |  # 保存があれば続きから。--fresh なら確かめてから保存を捨てる
        |  restore=0
        |  if [ -f "${d}d/state.bin" ]; then
        |    if [ ${d}fresh = 1 ]; then
        |      if [ ${d}freshYes = 0 ]; then
        |        [ -t 0 ] || die "${freshNoTerminal}"
        |        printf '%s' "${freshConfirm}"
        |        read -r freshAnswer
        |        [ "${d}freshAnswer" = yes ] || die "${freshCancelled}"
        |      fi
        |      rm -f "${d}d/state.bin" "${d}d/state.conf"
        |    else
        |      S_MEM=; S_CPUS=; S_ISO=; S_USEISO=1; S_SHARES=; S_TPM=
        |      . "${d}d/state.conf" 2>/dev/null
        |      [ "${d}isoGiven" = 0 ] || [ "${d}useiso" = "${d}S_USEISO" ] || die "${stateMismatch}"
        |      useiso=${d}S_USEISO
        |      if [ "${d}S_MEM" != "${d}MEM" ] || [ "${d}S_CPUS" != "${d}CPUS" ] || [ "${d}S_SHARES" != "${d}SHARES" ] || [ "${d}S_TPM" != "${d}TPM" ]; then die "${stateMismatch}"; fi
        |      if [ "${d}useiso" = 1 ] && [ "${d}S_ISO" != "${d}ISO" ]; then die "${stateMismatch}"; fi
        |      restore=1
        |    fi
        |  fi

        |  runtime_paths
        |  q=qemu-system-${d}ARCH
        |  need "${d}q"
        |
        |  # 速い方式 (KVM) は ARM 版を ARM の端末で動かすときだけ
        |  if [ "${d}ARCH" = x86_64 ]; then accel="-accel tcg,thread=multi -cpu max"; how="${howX86}"
        |  elif [ "${d}(kvm_state)" = ok ]; then accel="-accel kvm -cpu host"; how="${howKvm}"
        |  else accel="-accel tcg,thread=multi -cpu max"; how="${howTcg}"; fi
        |
        |  mem=${d}(to_mb "${d}MEM") || die "${memBad}"
        |  validate_cpus
        |  net=${d}(network_options) || exit 1
        |  av=${d}(avail_mb)
        |  if [ -n "${d}av" ] && [ "${d}mem" -gt ${d}(( av * 3 / 4 )) ]; then echo "${memWarn}"; fi
        |
        |  qemu_escape "${d}d/serial.log"
        |  set -- -name "${d}NAME" -m "${d}mem" -smp "${d}CPUS" ${d}accel \
        |    -pidfile "${d}d/qemu.pid" -daemonize \
        |    -monitor "unix:${d}mon,server=on,wait=off" \
        |    -chardev "socket,id=s0,path=${d}ser,server=on,wait=off,logfile=${d}escaped" -serial chardev:s0 \
        |    -nic "${d}net" \
        |    -device qemu-xhci -device usb-kbd -device usb-tablet
        |  case "${d}ARCH" in
        |    aarch64)
        |      # ⚠ virtio-gpu-pci は別の部品。-pci だけ入って土台 (hw-display-virtio-gpu) が無いと、
        |      #   一覧には出るのに起動で落ちる (Arch の分割パッケージで実測)。土台が無ければ組み込みの ramfb
        |      gpu=ramfb
        |      if "${d}q" -device help 2>/dev/null | grep -q '"virtio-gpu-pci"'; then
        |        gpu=virtio-gpu-pci
        |        for m in /usr/lib/qemu /usr/lib64/qemu /usr/lib/aarch64-linux-gnu/qemu; do
        |          [ -f "${d}m/hw-display-virtio-gpu-pci.so" ] && ! [ -f "${d}m/hw-display-virtio-gpu.so" ] && gpu=ramfb
        |        done
        |      fi
        |      set -- "${d}@" -machine virt -device ${d}gpu -device virtio-scsi-pci,id=scsi ;;
        |    x86_64) set -- "${d}@" -machine q35 -vga std -device virtio-scsi-pci,id=scsi ;;
        |  esac
        |  if [ "${d}FIRMWARE" = uefi ]; then
        |    fw_paths
        |    [ -n "${d}CODE" ] || die "${noUefi}"
        |    qemu_escape "${d}d/uefi-vars.fd"
        |    set -- "${d}@" -drive "if=pflash,format=raw,readonly=on,file=${d}CODE" -drive "if=pflash,format=raw,file=${d}escaped"
        |  fi
        |  if [ -f "${d}d/disk.qcow2" ]; then
        |    qemu_escape "${d}d/disk.qcow2"
        |    set -- "${d}@" -drive "if=none,id=hd,file=${d}escaped,format=qcow2,discard=unmap" -device virtio-blk-pci,drive=hd,bootindex=0
        |  fi
        |  if [ ${d}useiso = 1 ] && [ -n "${d}ISO" ]; then
        |    [ -f "${d}ISO" ] || die "${isoMissing}"
        |    qemu_escape "${d}ISO"
        |    set -- "${d}@" -drive "if=none,id=cd,media=cdrom,readonly=on,file=${d}escaped" -device scsi-cd,bus=scsi.0,drive=cd,bootindex=1
        |  fi
        |  # 仮想の TPM 2.0: swtpm を起こし、QEMU はその制御口につなぐ。QEMU が終われば swtpm も終わる (--terminate)
        |  if [ -n "${d}TPM" ]; then
        |    have swtpm || die "${tpmNoSwtpm}"
        |    tpmSock=${d}run/${d}NAME.tpm
        |    case "${d}ARCH" in aarch64) tpmDev=tpm-tis-device ;; *) tpmDev=tpm-crb ;; esac
        |    set -- "${d}@" -chardev "socket,id=chrtpm,path=${d}tpmSock" -tpmdev emulator,id=tpm0,chardev=chrtpm -device "${d}tpmDev,tpmdev=tpm0"
        |  fi
        |  # cloud-init の設定ディスク (読むだけ)。最初の起動のあとも付けたままでよい (同じ instance-id は 2 度目を飛ばす)
        |  if [ -f "${d}d/seed.img" ]; then
        |    qemu_escape "${d}d/seed.img"
        |    set -- "${d}@" -drive "if=none,id=seed,format=raw,readonly=on,file=${d}escaped" -device virtio-blk-pci,drive=seed
        |  fi
        |  # 共有フォルダ (9p)。security_model=none: 持ち主・権限はスマホ側のまま (/sdcard は拡張属性を持てない)
        |  shareN=0
        |  while IFS= read -r line; do
        |    [ -n "${d}line" ] || continue
        |    shareTag=${d}{line%%:*}; rest=${d}{line#*:}; shareMode=${d}{rest%%:*}; sharePath=${d}{rest#*:}
        |    [ -d "${d}sharePath" ] || die "${shareMissing}"
        |    qemu_escape "${d}sharePath"
        |    ro=; [ "${d}shareMode" != ro ] || ro=,readonly=on
        |    set -- "${d}@" -fsdev "local,id=fs${d}shareN,path=${d}escaped,security_model=none${d}ro" -device "virtio-9p-pci,fsdev=fs${d}shareN,mount_tag=${d}shareTag"
        |    shareN=${d}((shareN + 1))
        |  done <<EOF_SHARES
        |${d}SHARES
        |EOF_SHARES
        |  # USB メモリは x86_64 では SATA、aarch64 (virt に SATA が無い) では USB のディスクとして見せる。起動の順は ISO の後
        |  if [ -n "${d}USB" ]; then
        |    usb_attach
        |    case "${d}ARCH" in
        |      x86_64) set -- "${d}@" -drive "if=none,id=usb,format=raw,file=${d}upath/disk" -device ide-hd,bus=ide.0,drive=usb,bootindex=2 ;;
        |      aarch64) set -- "${d}@" -drive "if=none,id=usb,format=raw,file=${d}upath/disk" -device usb-storage,drive=usb,bootindex=2 ;;
        |    esac
        |  fi
        |
        |  rm -f "${d}mon" "${d}ser"
        |  [ ${d}restore = 0 ] || set -- "${d}@" -incoming "file:${d}d/state.bin"
        |  echo "${d}useiso" > "${d}d/run.iso"
        |  : > "${d}d/serial.log"
        |  # 画面の番号は 10 から空いているものを探す (使用中なら QEMU が断るので次へ)
        |  n=10
        |  while [ ${d}n -lt 60 ]; do
        |    port=${d}((5900 + n))
        |    case "${d}net" in *,hostfwd=tcp:127.0.0.1:"${d}port"-:*) n=${d}((n + 1)); continue ;; esac
        |    [ -z "${d}TPM" ] || tpm_start
        |    if err=${d}("${d}q" "${d}@" -vnc "127.0.0.1:${d}n" 9>&- 2>&1); then break; fi
        |    [ -z "${d}TPM" ] || tpm_stop
        |    case "${d}err" in
        |      *"host forwarding rule"*) ;;
        |      *"in use"*|*"Address already"*) n=${d}((n + 1)); continue ;;
        |    esac
        |    [ -n "${d}err" ] && echo "${d}err" >&2
        |    [ -z "${d}TPM" ] || tpm_stop
        |    usb_detach
        |    die "${startFail}"
        |  done
        |  [ ${d}n -lt 60 ] || { usb_detach; die "${noDisplay}"; }
        |  echo "${d}port" > "${d}d/vnc.port"
        |  rm -f "${d}d/paused"
        |  if [ ${d}restore = 1 ]; then
        |    # 読み込みが終わる (inmigrate でなくなる) のを待って動かす。読み込み中の cont は捨てられるので、
        |    # 動き出したのを確かめるまで送り直す。保存は動き出してから消す
        |    echo "${restoring}"
        |    i=0; st=
        |    while [ "${d}i" -lt 600 ] && running; do
        |      st=${d}(vm_status)
        |      case "${d}st" in running) break ;; paused|postmigrate) monitor cont ;; esac
        |      sleep 1; i=${d}((i + 1))
        |    done
        |    case "${d}st" in
        |      running) rm -f "${d}d/state.bin" "${d}d/state.conf"; echo "${restored}" ;;
        |      *) running && kill "${d}pid" 2>/dev/null; rm -f "${d}d/qemu.pid"; usb_detach; die "${restoreFail}" ;;
        |    esac
        |  fi
        |  start_watch
        |  echo "${started}: ${d}how"
        |  echo "${screen}: VNC 127.0.0.1:${d}port  ${console}: z2-vm console ${d}NAME  ${stopWord}: z2-vm stop ${d}NAME"
        |  echo "${blackNote}"
        |  ssh_hint
        |  if [ -n "${d}SHARES" ]; then
        |    echo "${shareHint}"
        |    printf '%s\n' "${d}SHARES" | while IFS= read -r line; do
        |      [ -n "${d}line" ] || continue
        |      printf '  mkdir -p /mnt/%s && mount -t 9p -o trans=virtio,version=9p2000.L %s /mnt/%s\n' "${d}{line%%:*}" "${d}{line%%:*}" "${d}{line%%:*}"
        |    done
        |  fi
        |  [ ${d}screen = 1 ] && open_screen
        |  exit 0
        |}
        |
        |# 共有フォルダ: SHARES は 1 行に 1 つ「共有名:rw|ro:フォルダ」(フォルダを最後に置くので : や空白を含めてよい)
        |SHARE_NL='
        |'
        |add_share() {
        |  shareArg=${d}1; shareMode=rw; shareTag=
        |  case "${d}shareArg" in *"${d}SHARE_NL"*|'') die "${shareBad}" ;; esac
        |  case "${d}shareArg" in *:ro) shareMode=ro; shareArg=${d}{shareArg%:ro} ;; esac
        |  sharePath=${d}shareArg
        |  # 最後の : の後ろが共有名の形で、前がフォルダなら共有名とみなす (フォルダ名に : があっても読める)
        |  case "${d}shareArg" in
        |    *:*) last=${d}{shareArg##*:}; front=${d}{shareArg%:*}
        |         case "${d}last" in ''|*[!A-Za-z0-9_-]*) ;; *) if [ -d "${d}front" ]; then shareTag=${d}last; sharePath=${d}front; fi ;; esac ;;
        |  esac
        |  [ -d "${d}sharePath" ] || die "${shareNoDir}"
        |  sharePath=${d}(cd "${d}sharePath" && pwd -P) || die "${shareNoDir}"
        |  if [ -z "${d}shareTag" ]; then
        |    shareTag=${d}(printf '%s' "${d}{sharePath##*/}" | tr -c 'A-Za-z0-9_-' '_' | cut -c1-31)
        |    [ -n "${d}shareTag" ] || shareTag=share
        |  fi
        |  [ ${d}{#shareTag} -le 31 ] || die "${shareBad}"
        |  case "${d}SHARE_NL${d}shares${d}SHARE_NL" in *"${d}SHARE_NL${d}shareTag:"*) die "${shareDuplicate}" ;; esac
        |  shares=${d}{shares:+"${d}shares${d}SHARE_NL"}${d}shareTag:${d}shareMode:${d}sharePath
        |}
        |share_tags() {  # 一覧の表示用に共有名だけ並べる
        |  printf '%s\n' "${d}SHARES" | while IFS= read -r line; do [ -z "${d}line" ] || printf '%s ' "${d}{line%%:*}"; done
        |}
        |# 見張り: temp:<℃>:<動作> / battery:<%>:<動作>。動作は notify・pause・stop
        |add_watch() {
        |  case "${d}1" in temp:*:*|battery:*:*|mem:*:*) ;; *) die "${watchBad}" ;; esac
        |  wKind=${d}{1%%:*}; wRest=${d}{1#*:}; wValue=${d}{wRest%%:*}; wAction=${d}{wRest#*:}
        |  case "${d}wValue" in ''|*[!0-9]*) die "${watchBad}" ;; esac
        |  wValue=${d}{wValue#"${d}{wValue%%[!0]*}"}
        |  wMax=100; [ "${d}wKind" != mem ] || wMax=1048576
        |  [ -n "${d}wValue" ] && [ ${d}{#wValue} -le 7 ] && [ "${d}wValue" -le "${d}wMax" ] || die "${watchBad}"
        |  case "${d}wAction" in notify|pause|suspend|stop) ;; *) die "${watchBad}" ;; esac
        |  case " ${d}watches " in *" ${d}wKind:${d}wValue:"*) die "${watchDuplicate}" ;; esac
        |  watches=${d}{watches:+"${d}watches "}${d}wKind:${d}wValue:${d}wAction
        |}
        |# 起動した後、見張りがあれば裏で回す (QEMU が終われば見張りも終わる)
        |start_watch() {
        |  [ -n "${d}WATCH" ] && have z2-state || return 0
        |  setsid sh "${d}0" __watch "${d}NAME" </dev/null >"${d}d/watch.log" 2>&1 9>&- 8>&- &
        |}
        |watch_notify() {  # ${d}1 = 本文、${d}2 = resume なら「再開」のボタン
        |  have z2-notify || return 0
        |  if [ "${d}2" = resume ]; then
        |    z2-notify -h -n "z2vm-${d}NAME" -b "${resumeLabel}" "${watchTitle}" "${d}1"
        |  else
        |    z2-notify -h -n "z2vm-${d}NAME" "${watchTitle}" "${d}1"
        |  fi
        |}
        |watch_act() {  # ${d}1 = 理由の文、${d}2 = 動作
        |  case "${d}2" in
        |    notify) watch_notify "${d}1" ;;
        |    pause)
        |      if monitor stop; then : > "${d}d/paused"; watch_notify "${d}1 ${watchPaused}" resume
        |      else watch_notify "${d}1 ${watchPauseFail}"; fi ;;
        |    stop) watch_notify "${d}1 ${watchStopping}"; sh "${d}0" stop "${d}NAME" 9>&- 8>&- ;;
        |    suspend) watch_notify "${d}1 ${watchSuspending}"; sh "${d}0" suspend "${d}NAME" 9>&- 8>&- ;;
        |  esac
        |}
        |cmd_watch() {
        |  load "${d}1"; runtime_paths
        |  events=${d}{HOME:-/root}/.z2term/events.jsonl
        |  seen=${d}(wc -c < "${d}events" 2>/dev/null) || seen=0
        |  fired=; tick=0
        |  while running; do
        |    # 空きメモリは急に減るので 5 秒ごと。温度・電池はアプリに聞くので 30 秒ごと
        |    avail=${d}(avail_mb)
        |    if [ ${d}((tick % 6)) = 0 ]; then
        |      temp=${d}(z2-state temp 2>/dev/null); level=${d}(z2-state level 2>/dev/null); charging=${d}(z2-state charging 2>/dev/null)
        |    fi
        |    tick=${d}((tick + 1))
        |    for rule in ${d}WATCH; do
        |      kind=${d}{rule%%:*}; rest=${d}{rule#*:}; value=${d}{rest%%:*}; action=${d}{rest#*:}
        |      hit=0; again=0
        |      case "${d}kind" in
        |        temp)
        |          case "${d}temp" in ''|*[!0-9.]*) continue ;; esac
        |          awk -v t="${d}temp" -v v="${d}value" 'BEGIN { exit !(t + 0 >= v + 0) }' && hit=1
        |          awk -v t="${d}temp" -v v="${d}value" 'BEGIN { exit !(t + 0 <= v - 2) }' && again=1
        |          why="${watchHot}" ;;
        |        battery)
        |          case "${d}level" in ''|*[!0-9]*) continue ;; esac
        |          if [ "${d}charging" = false ] && [ "${d}level" -le "${d}value" ]; then hit=1; fi
        |          if [ "${d}charging" = true ] || [ "${d}level" -gt "${d}value" ]; then again=1; fi
        |          why="${watchLow}" ;;
        |        mem)
        |          case "${d}avail" in ''|*[!0-9]*) continue ;; esac
        |          if [ "${d}avail" -lt "${d}value" ]; then hit=1; fi
        |          if [ "${d}avail" -ge ${d}((value + 100)) ]; then again=1; fi
        |          why="${watchMemLow}" ;;
        |        *) continue ;;
        |      esac
        |      case " ${d}fired " in
        |        *" ${d}rule "*)  # 動いた後は、戻るまで見送る
        |          if [ "${d}again" = 1 ]; then fired=${d}(printf '%s\n' ${d}fired | grep -vxF "${d}rule" | tr '\n' ' '); fi
        |          continue ;;
        |      esac
        |      [ "${d}hit" = 1 ] || continue
        |      fired="${d}fired ${d}rule"
        |      watch_act "${d}why" "${d}action"
        |      running || break
        |    done
        |    # 通知の「再開」ボタン (z2-notify -b が events.jsonl に notify_action を書く)
        |    size=${d}(wc -c < "${d}events" 2>/dev/null) || size=0
        |    if [ "${d}size" -gt "${d}seen" ]; then
        |      if tail -c +"${d}((seen + 1))" "${d}events" | grep '"notify_action"' | grep -qF "\"name\":\"z2vm-${d}NAME\""; then
        |        monitor cont && rm -f "${d}d/paused"
        |      fi
        |      seen=${d}size
        |    elif [ "${d}size" -lt "${d}seen" ]; then seen=${d}size; fi
        |    sleep 5
        |  done
        |  rm -f "${d}d/paused"
        |}
        |# 状態の保存: 止めて (stop)、メモリの中身ごとファイルへ書き (migrate file:)、QEMU を終える。
        |# 再開は start が -incoming file: で読み込む。UEFI の変数 (raw) があるので savevm (qcow2 の中) は使えない
        |cmd_suspend() {
        |  lock_vm "${d}1"; load "${d}1"; runtime_paths
        |  running || die "${notRunning}"
        |  [ -z "${d}USB" ] || die "${suspendUsb}"
        |  file_migration "qemu-system-${d}ARCH" || die "${suspendOld}"
        |  have socat || have python3 || die "${monitorFail}"
        |  echo "${suspending}"
        |  rm -f "${d}d/state.tmp"
        |  monitor stop || die "${monitorFail}"
        |  path=${d}(printf '%s' "${d}d/state.tmp" | sed 's/[\\"]/\\&/g')
        |  # 断られたら (Error: …) 待たずに戻す。共有フォルダ (9p) を中でマウントしている間は QEMU が断る
        |  why=${d}(monitor_ask "migrate \"file:${d}path\"" | sed -n 's/.*\(Error: .*\)/\1/p' | head -n 1)
        |  # 進み具合を 1 秒ごとに見る (大きなメモリでも 30 分で打ち切る。返事が無いまま 10 回続いたらやめる)
        |  i=0; st=; none=0
        |  while [ -z "${d}why" ] && [ "${d}i" -lt 1800 ]; do
        |    st=${d}(monitor_ask 'info migrate' | sed -n 's/^Status:[[:space:]]*//p' | head -n 1)
        |    case "${d}st" in completed|failed|cancelled) break ;; '') none=${d}((none + 1)); [ "${d}none" -lt 10 ] || break ;; *) none=0 ;; esac
        |    kill -0 "${d}pid" 2>/dev/null || break
        |    sleep 1; i=${d}((i + 1))
        |  done
        |  if [ "${d}st" != completed ]; then
        |    monitor migrate_cancel
        |    [ -f "${d}d/paused" ] || monitor cont
        |    rm -f "${d}d/state.tmp"
        |    case "${d}why" in *VirtFS*) die "${suspendShare}" ;; '') ;; *) echo "${d}why" >&2 ;; esac
        |    die "${suspendFail}"
        |  fi
        |  # 再開のときに同じ形で起こせるよう、保存したときの設定を残す
        |  runIso=${d}(cat "${d}d/run.iso" 2>/dev/null) || runIso=1
        |  if ! {
        |    conf_setting S_MEM "${d}MEM" && conf_setting S_CPUS "${d}CPUS" &&
        |    conf_setting S_ISO "${d}ISO" && conf_setting S_USEISO "${d}runIso" &&
        |    conf_setting S_SHARES "${d}SHARES" && conf_setting S_TPM "${d}TPM"
        |  } > "${d}d/state.conf" || ! mv -f "${d}d/state.tmp" "${d}d/state.bin"; then
        |    rm -f "${d}d/state.tmp" "${d}d/state.conf"
        |    [ -f "${d}d/paused" ] || monitor cont
        |    die "${suspendFail}"
        |  fi
        |  monitor quit
        |  i=0; while kill -0 "${d}pid" 2>/dev/null && [ "${d}i" -lt 50 ]; do sleep 0.2; i=${d}((i + 1)); done
        |  if kill -0 "${d}pid" 2>/dev/null; then kill -9 "${d}pid"; fi
        |  rm -f "${d}d/qemu.pid" "${d}mon" "${d}ser" "${d}d/paused"
        |  size=${d}(du -h "${d}d/state.bin" 2>/dev/null | cut -f1)
        |  echo "${suspended}"
        |}
        |cmd_pause() {
        |  lock_vm "${d}1"; load "${d}1"; runtime_paths
        |  running || die "${notRunning}"
        |  monitor stop || die "${monitorFail}"
        |  : > "${d}d/paused"
        |  echo "${pausedNow}"
        |}
        |cmd_resume() {
        |  lock_vm "${d}1"; load "${d}1"; runtime_paths
        |  running || die "${notRunning}"
        |  monitor cont || die "${monitorFail}"
        |  rm -f "${d}d/paused"
        |  echo "${resumedNow}"
        |}
        |
        |cmd_stop() {
        |  lock_vm "${d}1"; load "${d}1"; force=0; [ "${d}2" = --force ] && force=1
        |  runtime_paths
        |  if ! running; then echo "${isStopped}"; rm -f "${d}d/qemu.pid"; usb_detach; return; fi
        |  if [ -f "${d}d/paused" ]; then monitor cont; rm -f "${d}d/paused"; fi
        |  if [ ${d}force = 0 ] && monitor system_powerdown; then
        |    echo "${powerdown}"
        |    i=0; while kill -0 "${d}pid" 2>/dev/null && [ ${d}i -lt 60 ]; do sleep 1; i=${d}((i + 1)); done
        |    if kill -0 "${d}pid" 2>/dev/null; then echo "${noResp}"; kill "${d}pid"; fi
        |  else
        |    kill "${d}pid"
        |  fi
        |  sleep 1; kill -0 "${d}pid" 2>/dev/null && kill -9 "${d}pid"
        |  i=0
        |  while kill -0 "${d}pid" 2>/dev/null && [ "${d}i" -lt 10 ]; do sleep 0.2; i=${d}((i + 1)); done
        |  if kill -0 "${d}pid" 2>/dev/null; then die "${usbStopPending}"; fi
        |  rm -f "${d}d/qemu.pid" "${d}mon" "${d}ser"
        |  usb_detach || exit 1
        |  echo "${stopped}"
        |}
        |
        |mounted_below() {
        |  Z2VM_DELETE_FOLDER="${d}1" awk '
        |    BEGIN {
        |      path = ENVIRON["Z2VM_DELETE_FOLDER"]
        |      for (i = 1; i <= length(path); i++) {
        |        c = substr(path, i, 1)
        |        escaped = escaped (c == "\\" ? "\\134" : c == " " ? "\\040" :
        |                             c == "\t" ? "\\011" : c == "\n" ? "\\012" : c)
        |      }
        |    }
        |    ${d}5 == escaped || index(${d}5, escaped "/") == 1 { print ${d}5; exit }
        |  ' /proc/self/mountinfo
        |}
        |check_delete() {
        |  [ ! -L "${d}d" ] || die "${deleteLink}"
        |  [ /proc/self/fd/9 -ef "${d}d/.lock" ] || die "${busy}"
        |  if running || [ -e "${d}d/usb.attached" ]; then die "${deleteBlocked}"; fi
        |  for reservation in /run/z2disk/.vm.*; do
        |    [ -f "${d}reservation" ] || continue
        |    if ! owner=${d}(cat -- "${d}reservation" 2>/dev/null); then
        |      [ ! -f "${d}reservation" ] && continue
        |      die "${deleteFailed}"
        |    fi
        |    [ "${d}owner" != "${d}d" ] || die "${deleteBlocked}"
        |  done
        |  mountedPath=${d}(mounted_below "${d}d") || die "${deleteFailed}"
        |  [ -z "${d}mountedPath" ] || die "${deleteMounted}"
        |}
        |cmd_delete() {
        |  NAME=${d}1; shift
        |  [ ${d}# -le 1 ] || die "${usage}"
        |  case "${d}{1:-}" in ''|--yes) ;; *) die "${unknownOpt}" ;; esac
        |  deleteYes=${d}{1:-}
        |  vm_dir "${d}NAME"
        |  cd -P "${d}VMS" || die "${deleteFailed}"
        |  VMS=${d}{PWD%/}
        |  d=${d}VMS/${d}NAME
        |  [ ! -L "${d}d" ] || die "${deleteLink}"
        |  lock_vm "${d}NAME"
        |  check_delete
        |  echo "${deleteConfirm}"
        |  printf '  %s\n' "${d}d"
        |  if [ "${d}deleteYes" != --yes ]; then
        |    [ -t 0 ] || die "${deleteNoTerminal}"
        |    printf '%s ' "${deletePrompt}"
        |    IFS= read -r confirmation && [ "${d}confirmation" = "${d}NAME" ] || die "${deleteCancelled}"
        |  fi
        |  check_delete
        |  # フォルダごと同じ場所で改名し、.lock を消す前に通常の起動経路から外す。
        |  staging=${d}(mktemp -d "${d}VMS/.z2-vm-delete.XXXXXXXX") || die "${deleteFailed}"
        |  if ! mv -- "${d}d" "${d}staging/vm"; then rmdir "${d}staging"; die "${deleteFailed}"; fi
        |  mountedPath=${d}(mounted_below "${d}staging") && [ -z "${d}mountedPath" ] || die "${deleteIncomplete}"
        |  rm -rf -- "${d}staging" || die "${deleteIncomplete}"
        |  echo "${deleted}"
        |}
        |
        |# 止めた仮想マシンを丸ごと複製する。ディスクはそのまま写す (内部のスナップショットとひな形の参照も残る)。
        |# ポート転送と USB メモリの指定は引き継がない (同時に動かすとぶつかる)
        |cmd_clone() {
        |  [ ${d}# -eq 2 ] || die "${usage}"
        |  new=${d}2; valid_name "${d}new"
        |  lock_vm "${d}1"; load "${d}1"
        |  running && die "${stopFirst}"
        |  nd=${d}VMS/${d}new
        |  if [ -e "${d}nd" ]; then name=${d}new; d=${d}nd; die "${exists}"; fi
        |  mkdir "${d}nd" || exit 1
        |  partial=${d}nd
        |  if [ -f "${d}d/disk.qcow2" ]; then
        |    echo "${cloneCopying}"
        |    cp -- "${d}d/disk.qcow2" "${d}nd/disk.qcow2" || die "${diskFail}"
        |  fi
        |  if [ -f "${d}d/uefi-vars.fd" ]; then cp -- "${d}d/uefi-vars.fd" "${d}nd/uefi-vars.fd" || exit 1; fi
        |  if [ -d "${d}d/tpm" ]; then cp -R -- "${d}d/tpm" "${d}nd/tpm" || exit 1; fi
        |  hadForwards=${d}FORWARDS; hadUsb=${d}USB
        |  FORWARDS=; USB=
        |  srcDir=${d}d; d=${d}nd
        |  write_config || exit 1
        |  partial=
        |  echo "${cloned}"
        |  [ -z "${d}hadForwards" ] || echo "${noForwardsNote}"
        |  [ -z "${d}hadUsb" ] || echo "${noUsbNote}"
        |}
        |
        |# ひな形を使っている仮想マシンの名前を並べる (ディスクの参照先がひな形のディスクと同じもの)
        |template_users() {
        |  for c in "${d}VMS"/*/vm.conf; do
        |    [ -f "${d}c" ] || continue
        |    vd=${d}{c%/vm.conf}
        |    [ -f "${d}vd/disk.qcow2" ] || continue
        |    backing=${d}(qemu-img info -U --output=json -- "${d}vd/disk.qcow2" 2>/dev/null |
        |      sed -n 's/^ *"backing-filename": "\(.*\)",\{0,1\}${d}/\1/p' | head -n 1)
        |    if [ -n "${d}backing" ] && [ "${d}backing" -ef "${d}1" ]; then printf '%s ' "${d}{vd##*/}"; fi
        |  done
        |}
        |template_create() {
        |  tname=${d}2; valid_name "${d}tname"
        |  lock_vm "${d}1"; load "${d}1"
        |  running && die "${stopFirst}"
        |  [ -f "${d}d/disk.qcow2" ] || die "${templateNoDisk}"
        |  need qemu-img
        |  mkdir -p "${d}TPL" || exit 1
        |  t=${d}TPL/${d}tname
        |  if ! mkdir "${d}t" 2>/dev/null; then [ -e "${d}t" ] && die "${templateExists}"; exit 1; fi
        |  partial=${d}t
        |  echo "${templateCopying}"
        |  # convert で写すと、ひな形は参照の無い 1 つのディスクになり、使っていない所も詰まる (内部のスナップショットは写らない)
        |  progress=; [ ! -t 1 ] || progress=-p
        |  qemu-img convert ${d}progress -O qcow2 -- "${d}d/disk.qcow2" "${d}t/disk.qcow2" || die "${diskFail}"
        |  chmod a-w "${d}t/disk.qcow2" 2>/dev/null
        |  if [ -f "${d}d/uefi-vars.fd" ]; then cp -- "${d}d/uefi-vars.fd" "${d}t/uefi-vars.fd" || exit 1; fi
        |  # template.conf を最後に置く (これがあるものだけをひな形として扱う)
        |  conf=${d}(mktemp "${d}t/.template.conf.XXXXXX") || exit 1
        |  {
        |    printf '%s\n' "${confHeader}" &&
        |    conf_setting ARCH "${d}ARCH" &&
        |    conf_setting MEM "${d}MEM" &&
        |    conf_setting CPUS "${d}CPUS" &&
        |    conf_setting ISO "${d}ISO" &&
        |    conf_setting FIRMWARE "${d}FIRMWARE"
        |  } > "${d}conf" && mv -f "${d}conf" "${d}t/template.conf" || exit 1
        |  partial=
        |  echo "${templateDone}"
        |}
        |template_list() {
        |  found=0
        |  for c in "${d}TPL"/*/template.conf; do
        |    [ -f "${d}c" ] || continue; found=1
        |    t=${d}{c%/template.conf}; n=${d}{t##*/}
        |    ARCH=; MEM=; CPUS=; . "${d}c"
        |    size=${d}(du -h "${d}t/disk.qcow2" 2>/dev/null | cut -f1)
        |    printf '%-16s %-8s %s %-5s CPU %-2s %s\n' "${d}n" "${d}ARCH" "${memory}" "${d}MEM" "${d}CPUS" "${d}size"
        |  done
        |  [ ${d}found = 1 ] || echo "${noTemplates}"
        |}
        |template_delete() {
        |  tname=${d}1; tyes=${d}{2:-}
        |  case "${d}tyes" in ''|--yes) ;; *) die "${unknownOpt}" ;; esac
        |  lock_tpl "${d}tname"
        |  need qemu-img
        |  users=${d}(template_users "${d}t/disk.qcow2")
        |  users=${d}{users% }
        |  [ -z "${d}users" ] || die "${templateInUse}"
        |  echo "${templateDeleteConfirm}"
        |  printf '  %s\n' "${d}t"
        |  if [ "${d}tyes" != --yes ]; then
        |    [ -t 0 ] || die "${deleteNoTerminal}"
        |    NAME=${d}tname
        |    printf '%s ' "${deletePrompt}"
        |    IFS= read -r confirmation && [ "${d}confirmation" = "${d}tname" ] || die "${deleteCancelled}"
        |  fi
        |  # 先に印を消して、ほかの操作からひな形として見えないようにする
        |  rm -f "${d}t/template.conf" && rm -rf -- "${d}t" || { d=${d}t; die "${deleteFailed}"; }
        |  echo "${templateDeleted}"
        |}
        |cmd_template() {
        |  case "${d}1" in
        |    list) [ ${d}# -eq 1 ] || die "${usage}"; template_list ;;
        |    create) [ ${d}# -eq 3 ] || die "${usage}"; template_create "${d}2" "${d}3" ;;
        |    delete) [ ${d}# -ge 2 ] && [ ${d}# -le 3 ] || die "${usage}"; template_delete "${d}2" "${d}3" ;;
        |    *) die "${usage}" ;;
        |  esac
        |}
        |
        |cmd_list() {
        |  found=0
        |  for c in "${d}VMS"/*/vm.conf; do
        |    [ -f "${d}c" ] || continue; found=1
        |    d=${d}{c%/vm.conf}; n=${d}{d##*/}
        |    ARCH=; MEM=; CPUS=; WATCH=; SHARES=; TPM=; . "${d}c"
        |    if ! running; then
        |      if [ -f "${d}d/state.bin" ]; then st="${stSaved}"; else st="${stStop}"; fi
        |    elif [ -f "${d}d/paused" ]; then st="${stPaused} (VNC 127.0.0.1:${d}(cat "${d}d/vnc.port" 2>/dev/null))"
        |    else st="${stRun} (VNC 127.0.0.1:${d}(cat "${d}d/vnc.port" 2>/dev/null))"; fi
        |    [ -z "${d}WATCH" ] || st="${d}st  ${watchWord}: ${d}WATCH"
        |    [ -z "${d}SHARES" ] || st="${d}st  ${shareWord}: ${d}(share_tags)"
        |    [ -z "${d}TPM" ] || st="${d}st  TPM"
        |    printf '%-16s %-8s %s %-5s CPU %-2s %s\n' "${d}n" "${d}ARCH" "${memory}" "${d}MEM" "${d}CPUS" "${d}st"
        |  done
        |  [ ${d}found = 1 ] || echo "${none}"
        |}
        |
        |cmd_console() {
        |  load "${d}1"
        |  running || die "${notRunning}"
        |  runtime_paths
        |  have socat || die "${noSocat}"
        |  echo "${consoleNote}"
        |  exec socat -,raw,echo=0,escape=0x1d "UNIX-CONNECT:${d}ser"
        |}
        |
        |cmd=${d}1; shift
        |case "${d}cmd" in
        |  new)     [ -n "${d}1" ] || die "${usage}"; cmd_new "${d}@" ;;
        |  set)     [ ${d}# -ge 2 ] || die "${usage}"; cmd_set "${d}@" ;;
        |  snapshot) [ ${d}# -ge 2 ] || die "${usage}"; cmd_snapshot "${d}@" ;;
        |  start)   [ -n "${d}1" ] || die "${usage}"; cmd_start "${d}@" ;;
        |  stop)    [ -n "${d}1" ] || die "${usage}"; cmd_stop "${d}@" ;;
        |  delete)  [ -n "${d}1" ] || die "${usage}"; cmd_delete "${d}@" ;;
        |  clone)   cmd_clone "${d}@" ;;
        |  template) [ ${d}# -ge 1 ] || die "${usage}"; cmd_template "${d}@" ;;
        |  list)    cmd_list ;;
        |  console) [ -n "${d}1" ] || die "${usage}"; cmd_console "${d}1" ;;
        |  screen)  [ -n "${d}1" ] || die "${usage}"; load "${d}1"; running || die "${notRunning}"; open_screen ;;
        |  check)   cmd_check ;;
        |  pause)   [ -n "${d}1" ] || die "${usage}"; cmd_pause "${d}1" ;;
        |  resume)  [ -n "${d}1" ] || die "${usage}"; cmd_resume "${d}1" ;;
        |  suspend) [ -n "${d}1" ] || die "${usage}"; cmd_suspend "${d}1" ;;
        |  __watch) cmd_watch "${d}1" ;;
        |  *) die "${unknownCmd}" ;;
        |esac
    """.trimMargin() + "\n"
}

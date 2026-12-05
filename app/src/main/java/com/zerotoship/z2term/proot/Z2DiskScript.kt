package com.zerotoship.z2term.proot

/**
 * `z2-disk` (1.1.38) — スマホに挿した USB メモリに ISO を書く・初期化する・中身を確かめる。
 *
 * USB メモリとのやり取りは同梱の `z2disk` (`cpp/z2disk/z2disk.c`) が行い、FUSE で `/run/z2disk/<名前>/` に
 * disk・p1… として見せる。書き込み・初期化・複製には Linux の道具 (dd・sfdisk・mkfs.*・7z・mcopy・wimlib) を使う。
 * 道具は Linux の OS のパッケージで、アプリには同梱しない。
 * FUSE は z2k が役をするので **z2k エンジンだけ**で使える (z2root では z2disk が nofuse を返し、案内を出す)。
 * 仕様は docs/ja/DESIGN-SPEC.md の z2-disk の項。
 *
 * ⚠ 文言だけを [CliText] で持ち替え、処理は 1 本 (他の言語の訳は proot/lang/ に名前 `disk.*` で置ける)。
 *   文言はシェルの "..." の中へそのまま入るので、`"`・バッククォート・`\\` を入れないこと。
 * ⚠ USB の許可の有無は `z2disk allowed` で聞く (`z2-usb list` の「許可済み」は言語で変わるので見ない)。
 */
fun z2DiskScript(lang: String): String {
    val d = '$'
    val t = CliText(lang)
    val help = t("disk.help",
        en = "Write a bootable ISO to a USB drive plugged into the phone, format it, or copy it.\nz2-disk list                           USB drives plugged in, and what is connected\nz2-disk write ISO [TARGET] [--verify] write a whole ISO (bootable Linux and similar) or disk image (.img, also .xz/.zst/.gz); --verify compares it afterwards\nz2-disk write ISO [TARGET] --persist    the same, and keep changes on the drive (Arch Linux, Ubuntu, Debian live)\nz2-disk make ISO [TARGET]              copy the files to make it bootable (Windows installation ISO, UEFI)\nz2-disk verify ISO [TARGET]            whether what is written matches the ISO\nz2-disk format [fat32|exfat|ntfs|ext4|btrfs|xfs|f2fs] [--gpt] [--label NAME] [TARGET]\n                                       format one partition (FAT32 and MBR by default)\nz2-disk backup IMAGE [SOURCE]          copy the whole disk to a new image file (always checked afterwards)\nz2-disk clone SOURCE TARGET            overwrite a disk of the same size and logical sector size (always checked afterwards)\nz2-disk erase [TARGET]                 erase the partition table\nz2-disk attach [TARGET] / detach [NAME] show it as disk, p1... in /run/z2disk/NAME/ (for your own tools)\nSOURCE and TARGET are numbers from z2-usb list, /dev/bus/usb/... paths, connected names (usb0) or file:DISK-IMAGE.\nWith one USB drive, an optional SOURCE or TARGET can be left out. Before erasing or overwriting a disk, it asks you to type yes (--yes skips this).\nWhile in use, the USB drive is taken from Android (it goes back when done). Needs the z2k engine.",
        ja = "スマホに挿した USB メモリにブート用の ISO を書く・初期化する・複製する。\nz2-disk list                           挿してある USB メモリと、つないでいるもの\nz2-disk write <ISO> [先] [--verify] ISO (Linux などの起動用) やディスクのイメージ (.img。.xz・.zst・.gz も) を丸ごと書く。--verify で書いた後に読み比べる\nz2-disk write <ISO> [先] --persist    同じく書き、変更を USB メモリに残せるようにする (Arch Linux・Ubuntu・Debian live)\nz2-disk make <ISO> [先]                ファイルをコピーして作る (Windows のインストール用 ISO。UEFI で起動)\nz2-disk verify <ISO> [先]              書かれている中身が ISO と同じか\nz2-disk format [fat32|exfat|ntfs|ext4|btrfs|xfs|f2fs] [--gpt] [--label 名前] [先]\n                                       パーティション 1 つに初期化 (既定は FAT32・MBR)\nz2-disk backup <イメージ> [元]              ディスク全体を新規イメージファイルに保存 (後で必ず照合)\nz2-disk clone <元> <先>                  容量と論理セクターサイズが同じディスクを上書き (後で必ず照合)\nz2-disk erase [先]                     パーティションの表を消す\nz2-disk attach [先] / detach [名前]    /run/z2disk/<名前>/ に disk・p1… として見せるだけ (普通の道具で扱う人向け)\n元・先には z2-usb list の番号・/dev/bus/usb/… のパス・つないだ名前 (usb0)・file:<ディスクの形のファイル> を指定できます。\nUSB メモリが 1 つだけなら [元]・[先] は省けます。消去や上書きの前には yes の入力が必要です (--yes で省く)。\n使っている間、その USB メモリは Android から外れます (終われば戻ります)。z2k エンジンで使えます。"
    )
    val mountHelp = t("disk.mountHelp",
        en = "z2-disk mount [TARGET] [pN]            open ext2/3/4 or NTFS files in /run/z2disk-mounts/NAME\nz2-disk unmount [NAME]                save changes, then give the drive back to Android",
        ja = "z2-disk mount [先] [pN]               ext2/3/4・NTFS の中身を /run/z2disk-mounts/<名前> で開く\nz2-disk unmount [名前]                変更を保存し、USB メモリを Android に返す"
    )
    val dryRunHelp = t("disk.dryRunHelp",
        en = "--dry-run previews write, make, format, backup, clone, or erase using the given source and target.",
        ja = "write・make・format・backup・clone・erase に --dry-run を付けると、元・先と処理内容を表示するだけで終わります。"
    )
    val dryRun = t("disk.dryRun",
        en = "Dry run",
        ja = "ドライラン"
    )
    val checksumHelp = t("disk.checksumHelp",
        en = "write and make accept --sha256 HASH. By default they look for the ISO in SHA256SUMS beside it.",
        ja = "write と make には --sha256 <値> を指定できます。省略すると ISO と同じ場所の SHA256SUMS で ISO の名前を探します。"
    )
    val checksumArgument = t("disk.checksumArgument",
        en = "--sha256 needs exactly 64 hexadecimal digits",
        ja = "--sha256 には16進数64桁を指定してください"
    )
    val checksumManifest = t("disk.checksumManifest",
        en = "cannot read a unique SHA-256 for ${d}iso from ${d}manifest",
        ja = "${d}manifest から ${d}iso の SHA-256 を一意に読み取れません"
    )
    val checksumChecking = t("disk.checksumChecking",
        en = "Checking the ISO SHA-256...",
        ja = "ISO の SHA-256 を照合しています…"
    )
    val checksumRead = t("disk.checksumRead",
        en = "cannot calculate the SHA-256 of ${d}iso",
        ja = "${d}iso の SHA-256 を計算できません"
    )
    val checksumMismatch = t("disk.checksumMismatch",
        en = "ISO SHA-256 mismatch. Expected ${d}expectedHash, found ${d}actualHash",
        ja = "ISO の SHA-256 が一致しません。指定値 ${d}expectedHash、計算値 ${d}actualHash"
    )
    val checksumChanged = t("disk.checksumChanged",
        en = "the ISO changed during this operation. Check the ISO and try again",
        ja = "処理中に ISO が変わりました。ISO を確認して再実行してください"
    )
    val copyRemaining = t("disk.copyRemaining",
        en = "remaining",
        ja = "残り"
    )
    val noUsb = t("disk.noUsb",
        en = "no USB device is plugged in (z2-usb list)",
        ja = "USB 機器が挿さっていません (z2-usb list)"
    )
    val manyUsb = t("disk.manyUsb",
        en = "${d}c USB devices are plugged in; give a number (z2-disk list)",
        ja = "USB 機器が ${d}c 個あります。番号を付けてください (z2-disk list)"
    )
    val noFile = t("disk.noFile",
        en = "file not found: ${d}f",
        ja = "ファイルがありません: ${d}f"
    )
    val notAttached = t("disk.notAttached",
        en = "${d}t is not connected (z2-disk list)",
        ja = "つないでいるものに ${d}t はありません (z2-disk list)"
    )
    val noNumber = t("disk.noNumber",
        en = "there is no USB device number ${d}t (z2-disk list)",
        ja = "番号 ${d}t の USB 機器がありません (z2-disk list)"
    )
    val askAllow = t("disk.askAllow",
        en = "Android will ask for permission. Tap Allow",
        ja = "Android の許可の画面が出ます。「許可」を押してください"
    )
    val notAllowed = t("disk.notAllowed",
        en = "permission was not given",
        ja = "許可されませんでした"
    )
    val inside = t("disk.inside",
        en = "inside:",
        ja = "中:"
    )
    val cantConfirm = t("disk.cantConfirm",
        en = "cannot ask for confirmation (not a terminal); add --yes if this is what you want",
        ja = "確認できません (端末ではありません)。よければ --yes を付けて"
    )
    val typeYes = t("disk.typeYes",
        en = "Everything on it will be erased. Type yes to continue: ",
        ja = "中身はすべて消えます。よければ yes と打ってください: "
    )
    val cancelled = t("disk.cancelled",
        en = "cancelled",
        ja = "やめました"
    )
    val comparing = t("disk.comparing",
        en = "Comparing (${d}sz)...",
        ja = "読み比べています (${d}sz)…"
    )
    val same = t("disk.same",
        en = "identical",
        ja = "同じです"
    )
    val differ = t("disk.differ",
        en = "some parts differ. Write it again or use another USB drive",
        ja = "違うところがあります。書き直すか、別の USB メモリを使ってください"
    )
    val noIso = t("disk.noIso",
        en = "ISO not found: ${d}iso",
        ja = "ISO がありません: ${d}iso"
    )
    val tooBig = t("disk.tooBig",
        en = "the ISO (${d}isz) is larger than the USB drive (${d}dsz)",
        ja = "ISO (${d}isz) が USB メモリ (${d}dsz) より大きいので書けません"
    )
    val windowsIso = t("disk.windowsIso",
        en = "this is a Windows installation ISO; written as is it will not boot. Use z2-disk make",
        ja = "これは Windows のインストール用の ISO で、丸ごと書いても起動しません。z2-disk make を使ってください"
    )
    val notHybrid = t("disk.notHybrid",
        en = "this ISO may not boot when written as is (it is not a hybrid ISO). If it does not boot, try z2-disk make",
        ja = "この ISO はそのまま起動できる形 (hybrid) ではないかもしれません。起動しなければ z2-disk make を試してください"
    )
    val writeConfirm = t("disk.writeConfirm",
        en = "${d}base will be written to this USB drive as a whole:",
        ja = "${d}base を次の USB メモリに丸ごと書きます:"
    )
    val writeFail = t("disk.writeFail",
        en = "could not write (if it was unplugged, the USB drive is only partly written)",
        ja = "書けませんでした (途中で抜いたなら、その USB メモリは中途半端な状態です)"
    )
    val wrote = t("disk.wrote",
        en = "Written (${d}sec s)",
        ja = "書きました (${d}sec 秒)"
    )
    val verifyNotify = t("disk.verifyNotify",
        en = "The comparison found differences",
        ja = "読み比べで違いが見つかりました"
    )
    val writeDone = t("disk.writeDone",
        en = "${d}base has been written",
        ja = "${d}base を書き終わりました"
    )
    val noTool = t("disk.noTool",
        en = "${d}1 not found; install the ${d}2 package of your Linux OS",
        ja = "${d}1 がありません。Linux の OS の ${d}2 のパッケージを入れてください"
    )
    val tableFail = t("disk.tableFail",
        en = "could not write the partition table: ${d}err",
        ja = "パーティションの表を書けませんでした: ${d}err"
    )
    val noPart = t("disk.noPart",
        en = "the partition does not appear",
        ja = "パーティションが見えません"
    )
    val fsFail = t("disk.fsFail",
        en = "could not format it as ${d}1",
        ja = "${d}1 にできませんでした"
    )
    val fsBad = t("disk.fsBad",
        en = "choose one of these formats: ${d}FORMATS",
        ja = "形式は ${d}FORMATS から選んでください"
    )
    val formatConfirm = t("disk.formatConfirm",
        en = "This USB drive will be formatted as ${d}FS:",
        ja = "次の USB メモリを ${d}FS で初期化します:"
    )
    val creatingTable = t("disk.creatingTable",
        en = "Creating the partition table...",
        ja = "パーティションの表を作っています…"
    )
    val creatingFs = t("disk.creatingFs",
        en = "Creating the ${d}1 filesystem...",
        ja = "${d}1 のファイルシステムを作っています…"
    )
    val formatted = t("disk.formatted",
        en = "Formatted (${d}FS${d}lbl)",
        ja = "初期化しました (${d}FS${d}lbl)"
    )
    val partUsage = t("disk.partUsage",
        en = "--part needs FORMAT:SIZE or FORMAT:SIZE:LABEL. Use a positive size such as 256M or 2G, or rest",
        ja = "--part には 形式:サイズ または 形式:サイズ:ラベル を指定してください。サイズは 256M や 2G のような正の値、または rest です"
    )
    val partRestLast = t("disk.partRestLast",
        en = "rest can only be used for the last partition",
        ja = "rest を使えるのは最後のパーティションだけです"
    )
    val partLimit = t("disk.partLimit",
        en = "${d}table supports up to ${d}limit partitions in z2-disk",
        ja = "z2-disk で ${d}table を使う場合、パーティションは ${d}limit 個までです"
    )
    val partMix = t("disk.partMix",
        en = "put each format and label inside --part and specify at most one target",
        ja = "形式とラベルはそれぞれ --part の中に書き、対象のディスクは 1 つまで指定してください"
    )
    val partConfirm = t("disk.partConfirm",
        en = "This disk will be repartitioned and formatted using the layout above",
        ja = "このディスクを上の構成で分割して初期化します"
    )
    val partLayoutFail = t("disk.partLayoutFail",
        en = "the partition layout cannot be applied to this disk (${d}err)",
        ja = "このディスクに指定の構成を作れません (${d}err)"
    )
    val partDone = t("disk.partDone",
        en = "Formatted ${d}PART_COUNT partitions (${d}table)",
        ja = "${d}PART_COUNT 個のパーティションを初期化しました (${d}table)"
    )
    val backupExists = t("disk.backupExists",
        en = "the backup path already exists: ${d}image",
        ja = "バックアップ先はすでにあります: ${d}image"
    )
    val backupFail = t("disk.backupFail",
        en = "could not save a complete backup to ${d}image",
        ja = "${d}image にバックアップを保存できませんでした"
    )
    val backupDone = t("disk.backupDone",
        en = "Backup saved: ${d}image",
        ja = "バックアップを保存しました: ${d}image"
    )
    val cloneSame = t("disk.cloneSame",
        en = "source and target are the same disk",
        ja = "コピー元とコピー先が同じディスクです"
    )
    val cloneSize = t("disk.cloneSize",
        en = "the target must have the same capacity and logical sector size as the source",
        ja = "コピー先はコピー元と同じ容量・論理セクターサイズが必要です"
    )
    val cloneConfirm = t("disk.cloneConfirm",
        en = "This disk will be overwritten with the contents of ${d}srcName:",
        ja = "${d}srcName の内容で次のディスクを上書きします:"
    )
    val cloned = t("disk.cloned",
        en = "Disk cloned",
        ja = "ディスクを複製しました"
    )
    val copyUsage = t("disk.copyUsage",
        en = "missing arguments for ${d}cmd (z2-disk --help)",
        ja = "${d}cmd の引数が足りません (z2-disk --help)"
    )
    val eraseConfirm = t("disk.eraseConfirm",
        en = "The partition table of this USB drive will be erased:",
        ja = "次の USB メモリのパーティションの表を消します:"
    )
    val eraseFail = t("disk.eraseFail",
        en = "could not erase it",
        ja = "消せませんでした"
    )
    val erased = t("disk.erased",
        en = "Erased",
        ja = "消しました"
    )
    val persistNo = t("disk.persistNo",
        en = "--persist works with Arch Linux, Ubuntu and Debian live ISOs (not compressed images); this is not one",
        ja = "--persist は Arch Linux・Ubuntu・Debian live の ISO だけで使えます (圧縮したイメージには使えません)。これは違います"
    )
    val persistSmall = t("disk.persistSmall",
        en = "no room is left for saving changes after the ISO (${d}fsz; at least 100 MB, preferably several GB)",
        ja = "ISO の後ろに変更を残す場所がありません (${d}fsz。100MB 以上、できれば数 GB)"
    )
    val persistOn = t("disk.persistOn",
        en = "Saving changes is on: ${d}fsz in ${d}pp (ext4, label ${d}plabel)",
        ja = "変更を残せるようにしました: ${d}pp に ${d}fsz (ext4・ラベル ${d}plabel)"
    )
    val persistUefi = t("disk.persistUefi",
        en = "Changes are kept when the PC starts the drive in UEFI mode",
        ja = "PC が UEFI で起動したときに残ります"
    )
    val persistBootText = t("disk.persistBootText",
        en = "While it starts, text scrolls by instead of the logo",
        ja = "起動の途中は、絵の代わりに文字が流れます"
    )
    val noFit = t("disk.noFit",
        en = "the ISO (${d}isz) does not fit on the USB drive (${d}dsz)",
        ja = "ISO (${d}isz) が USB メモリ (${d}dsz) より大きいので入りません"
    )
    val noSpace = t("disk.noSpace",
        en = "not enough room to unpack the ISO (${d}tmp has ${d}fsz free; about ${d}isz is needed)",
        ja = "一時的に ISO を広げる場所が足りません (${d}tmp の空き ${d}fsz・要る ${d}isz ほど)"
    )
    val makeConfirm = t("disk.makeConfirm",
        en = "The files of ${d}base will be copied to make this USB drive bootable (FAT32, UEFI):",
        ja = "${d}base の中身をコピーして、次の USB メモリを起動用にします (FAT32・UEFI):"
    )
    val unpacking = t("disk.unpacking",
        en = "Unpacking the ISO...",
        ja = "ISO を広げています…"
    )
    val unpackFail = t("disk.unpackFail",
        en = "could not unpack the ISO",
        ja = "ISO を広げられませんでした"
    )
    val wimNeed = t("disk.wimNeed",
        en = "install.wim is over 4GB and has to be split; install the wimlib package of your Linux OS",
        ja = "install.wim が 4GB を超えるので分ける必要があります。Linux の OS の wimlib のパッケージを入れてください"
    )
    val splitting = t("disk.splitting",
        en = "Splitting install.wim into parts under 4GB...",
        ja = "install.wim を 4GB 未満に分けています…"
    )
    val splitFail = t("disk.splitFail",
        en = "could not split install.wim",
        ja = "install.wim を分けられませんでした"
    )
    val bigFile = t("disk.bigFile",
        en = "a file over 4GB does not fit on FAT32: ${d}rel",
        ja = "4GB を超えるファイルがあり FAT32 に入りません: ${d}rel"
    )
    val copying = t("disk.copying",
        en = "Copying...",
        ja = "コピーしています…"
    )
    val copyFail = t("disk.copyFail",
        en = "could not copy the files",
        ja = "コピーできませんでした"
    )
    val noEfi = t("disk.noEfi",
        en = "there is no efi/boot, so it may not boot with UEFI",
        ja = "efi/boot が無いので、UEFI では起動しないかもしれません"
    )
    val made = t("disk.made",
        en = "Done",
        ja = "できました"
    )
    val makeDone = t("disk.makeDone",
        en = "The bootable USB drive from ${d}base is ready",
        ja = "${d}base の起動用 USB ができました"
    )
    val listUsb = t("disk.listUsb",
        en = "USB devices plugged in (z2-usb list):",
        ja = "挿してある USB 機器 (z2-usb list):"
    )
    val none = t("disk.none",
        en = "none",
        ja = "なし"
    )
    val listAttached = t("disk.listAttached",
        en = "Connected (${d}RUN):",
        ja = "つないでいるもの (${d}RUN):"
    )
    val showing = t("disk.showing",
        en = "Shown in ${d}D: disk (whole)${d}parts",
        ja = "${d}D に見せています: disk (全体)${d}parts"
    )
    val detachHint = t("disk.detachHint",
        en = "When done: z2-disk detach ${d}NAME",
        ja = "終わったら: z2-disk detach ${d}NAME"
    )
    val needName = t("disk.needName",
        en = "give a name (z2-disk list)",
        ja = "名前を付けてください (z2-disk list)"
    )
    val notConnected = t("disk.notConnected",
        en = "${d}n is not connected",
        ja = "${d}n はつないでいません"
    )
    val detached = t("disk.detached",
        en = "${d}n disconnected from z2-disk",
        ja = "${d}n を z2-disk から外しました"
    )
    val diskInUse = t("disk.diskInUse",
        en = "another z2-disk operation is using this disk. Try again when it finishes",
        ja = "このディスクは別の z2-disk の操作が使っています。終わってから再実行してください"
    )
    val vmDiskBusy = t("disk.vmDiskBusy",
        en = "${d}NAME is reserved by a z2-vm session. Stop that VM first",
        ja = "${d}NAME は z2-vm が使用中です。先にその仮想マシンを停止してください"
    )
    val androidTake = t("disk.androidTake",
        en = "Android is using this USB drive at ${d}androidPath. z2-disk takes it from Android while it works and gives it back afterwards. Files Android is still writing may be damaged",
        ja = "Android が USB メモリを ${d}androidPath で使っています。z2-disk が使う間は Android から外れ、終われば戻ります。Android で書き込み中のファイルがあると壊れることがあります"
    )
    val androidTakeAsk = t("disk.androidTakeAsk",
        en = "Type yes to take it from Android: ",
        ja = "Android から取り上げるなら yes と打ってください: "
    )
    val mountWaiting = t("disk.mountWaiting",
        en = "Waiting for the filesystem to mount (up to 60 seconds)...",
        ja = "マウントを待っています (最大 60 秒)…"
    )
    val usbInterfaceBusy = t("disk.usbInterfaceBusy",
        en = "another driver or application is using this USB drive",
        ja = "別のドライバーまたはアプリがこの USB メモリを使用中です"
    )
    val detachFailed = t("disk.detachFailed",
        en = "could not disconnect ${d}n. Close programs using it and try again",
        ja = "${d}n を外せません。使っているプログラムを閉じて再実行してください"
    )
    val androidWaiting = t("disk.androidWaiting",
        en = "Waiting for Android to mount the USB drive...",
        ja = "Android が USB メモリをマウントするのを待っています…"
    )
    val androidReturned = t("disk.androidReturned",
        en = "Android mounted the USB drive at ${d}androidPath",
        ja = "Android が USB メモリを ${d}androidPath にマウントしました"
    )
    val androidUnconfirmed = t("disk.androidUnconfirmed",
        en = "the drive was disconnected from z2-disk. Its mount in Android could not be confirmed",
        ja = "z2-disk からは外れました。Android 側のマウントは確認できませんでした"
    )
    val choosePartition = t("disk.choosePartition",
        en = "more than one partition; specify p1, p2, etc. (z2-disk list)",
        ja = "パーティションが複数あります。p1、p2 などを指定してください (z2-disk list)"
    )
    val unknownFs = t("disk.unknownFs",
        en = "cannot mount filesystem ${d}fstype; ext2, ext3, ext4 and NTFS are supported",
        ja = "形式 ${d}fstype は開けません。ext2、ext3、ext4、NTFS に対応しています"
    )
    val alreadyAttached = t("disk.alreadyAttached",
        en = "${d}NAME is already connected. Finish using it and detach it before trying again",
        ja = "${d}NAME は接続中です。使用を終えて detach で外してから再実行してください"
    )
    val mountedDisk = t("disk.mountedDisk",
        en = "${d}NAME is mounted; run z2-disk unmount ${d}NAME first",
        ja = "${d}NAME はマウント中です。先に z2-disk unmount ${d}NAME で外してください"
    )
    val notMounted = t("disk.notMounted",
        en = "no filesystem mounted by z2-disk for ${d}n",
        ja = "${d}n は z2-disk でマウントされていません"
    )
    val noMounted = t("disk.noMounted",
        en = "no filesystem mounted by z2-disk",
        ja = "z2-disk でマウントしたものはありません"
    )
    val mountDone = t("disk.mountDone",
        en = "Mounted ${d}NAME in ${d}mp. When done: z2-disk unmount ${d}NAME",
        ja = "${d}NAME を ${d}mp にマウントしました。終わったら z2-disk unmount ${d}NAME で外してください"
    )
    val mountFail = t("disk.mountFail",
        en = "cannot mount the filesystem",
        ja = "ファイルシステムをマウントできません"
    )
    val unmountFail = t("disk.unmountFail",
        en = "cannot finish unmounting ${d}n; close files and leave the mounted directory, then try again",
        ja = "${d}n を外し終えられません。ファイルを閉じ、マウント先の外に移動してから再実行してください"
    )
    val needLabel = t("disk.needLabel",
        en = "--label needs a name",
        ja = "--label には名前を"
    )
    val unknownOpt = t("disk.unknownOpt",
        en = "unknown option: ${d}1",
        ja = "知らない指定: ${d}1"
    )
    val tooMany = t("disk.tooMany",
        en = "too many arguments",
        ja = "引数が多すぎます"
    )
    val usage = t("disk.usage",
        en = "usage: z2-disk ${d}cmd ISO [TARGET] (z2-disk --help)",
        ja = "使い方: z2-disk ${d}cmd <ISO> [先] (z2-disk --help)"
    )
    val unknownCmd = t("disk.unknownCmd",
        en = "unknown command: ${d}cmd (z2-disk --help)",
        ja = "知らないコマンド: ${d}cmd (z2-disk --help)"
    )
    val eNoFuse = t("disk.eNoFuse",
        en = "z2-disk works with the z2k engine. Choose z2k in ⚙ › Linux environment › Execution engine, then use it in a new tab",
        ja = "z2-disk は z2k エンジンで使えます。⚙ › Linux 環境 › 実行エンジン で z2k を選び、新しいタブで使ってください"
    )
    val eOpen = t("disk.eOpen",
        en = "cannot open the USB device (${d}detail)",
        ja = "USB の機器を開けません (${d}detail)"
    )
    val eNotStorage = t("disk.eNotStorage",
        en = "use a USB drive that supports Bulk-Only (BOT)",
        ja = "Bulk-Only（BOT）に対応する USB ドライブを使ってください"
    )
    val eClaim = t("disk.eClaim",
        en = "cannot take the USB drive over from Android (${d}detail)",
        ja = "Android から USB メモリを外せません (${d}detail)"
    )
    val eNoAnswer = t("disk.eNoAnswer",
        en = "the USB drive does not answer (${d}code)",
        ja = "USB メモリが答えません (${d}code)"
    )
    val eBlock = t("disk.eBlock",
        en = "the USB drive uses a block size this cannot handle",
        ja = "USB メモリのブロックの大きさが扱えません"
    )
    val eFileSize = t("disk.eFileSize",
        en = "the size of the file is not a multiple of 512",
        ja = "ファイルの大きさが 512 の倍数ではありません"
    )
    val eMount = t("disk.eMount",
        en = "cannot show it as files (${d}detail)",
        ja = "ファイルとして見せられません (${d}detail)"
    )
    val partHelp = t("disk.partHelp",
        en = "z2-disk format --part FORMAT:SIZE[:LABEL] [--part ...] [--gpt] [TARGET]\nUse whole M, G or T (binary units). Use rest on the last partition for the remaining space. swap is also supported here.",
        ja = "z2-disk format --part 形式:サイズ[:ラベル] [--part ...] [--gpt] [先]\nサイズの単位は整数の M・G・T（2 進数単位）です。最後の区画に rest を指定すると残り容量を使います。形式に swap も指定できます。"
    )
    val header = "$help\n$mountHelp\n$dryRunHelp\n$checksumHelp\n$partHelp".lines().joinToString("\n") { "# $it" }
    return "#!/bin/sh\n$header\n" + """
        |case "${d}1" in
        |  ''|-h|--help|help) awk 'NR>1 && /^#/ { sub(/^# ?/, ""); print; next } NR>1 && NF { exit }' "${d}0"; exit 0 ;;
        |esac
        |
        |RUN=/run/z2disk
        |MOUNTS=/run/z2disk-mounts
        |VM_DIR=${d}{Z2DISK_VM_DIR:-}
        |BIN=${d}{Z2DISK_BIN:-z2disk}
        |YES=0; VERIFY=0; PERSIST=0; LABEL=; FS=fat32; GPT=0; DRY_RUN=0
        |SHA256=
        |PART_LAYOUT=; PART_COUNT=0; PART_REST=0; LABEL_GIVEN=0
        |PART_NEWLINE='
        |'
        |FORMATS='fat32, exfat, ntfs, ext4, btrfs, xfs, f2fs'
        |die() { echo "z2-disk: ${d}*" >&2; exit 1; }
        |have() { command -v "${d}1" >/dev/null 2>&1; }
        |need() { have "${d}1" || die "${noTool}"; }
        |gb() { awk -v b="${d}1" 'BEGIN { printf "%.1f GB", b / 1e9 }'; }
        |fsize() { stat -c %s "${d}1" 2>/dev/null || wc -c < "${d}1"; }
        |
        |# z2disk の失敗 (z2disk: 印[: 詳しく]) を利用者の言語の文に
        |fail_msg() {
        |  m=${d}{1#z2disk: }; code=${d}{m%%:*}; detail=${d}{m#"${d}code"}; detail=${d}{detail#: }
        |  case "${d}code" in
        |    nofuse) echo "${eNoFuse}" ;;
        |    open) echo "${eOpen}" ;;
        |    notstorage) echo "${eNotStorage}" ;;
        |    claim) echo "${eClaim}" ;;
        |    busy) echo "${usbInterfaceBusy}" ;;
        |    inquiry|capacity) echo "${eNoAnswer}" ;;
        |    blocksize) echo "${eBlock}" ;;
        |    filesize) echo "${eFileSize}" ;;
        |    mount) echo "${eMount}" ;;
        |    *) echo "${d}m" ;;
        |  esac
        |}
        |
        |# z2-usb list の行 (番号  VID:PID  状態  パス  名前) から
        |usb_lines() { have z2-usb && z2-usb list 2>/dev/null | grep '/dev/bus/usb/'; }
        |
        |# 先 → 元 (usb:/dev/bus/usb/… か file:…) か、つないだ名前
        |resolve() {
        |  t=${d}1
        |  if [ -z "${d}t" ]; then
        |    n=${d}(ls -d "${d}RUN"/*/ 2>/dev/null | wc -l)
        |    if [ "${d}n" = 1 ]; then t=${d}(basename "${d}(ls -d "${d}RUN"/*/)"); echo "name:${d}t"; return; fi
        |    c=${d}(usb_lines | wc -l)
        |    [ "${d}c" = 0 ] && die "${noUsb}"
        |    [ "${d}c" = 1 ] || die "${manyUsb}"
        |    t=1
        |  fi
        |  case "${d}t" in
        |    file:*) f=${d}{t#file:}; [ -f "${d}f" ] || die "${noFile}"; echo "file:${d}(cd "${d}(dirname "${d}f")" && pwd)/${d}(basename "${d}f")" ;;
        |    /dev/bus/usb/*) echo "usb:${d}t" ;;
        |    *[!0-9]*) [ -f "${d}RUN/${d}t/info" ] || die "${notAttached}"; echo "name:${d}t" ;;
        |    *) p=${d}(usb_lines | awk -v n="${d}t" '${d}1 == n { for (i = 1; i <= NF; i++) if (${d}i ~ /^\/dev\/bus\/usb\//) print ${d}i }')
        |       [ -n "${d}p" ] || die "${noNumber}"
        |       echo "usb:${d}p" ;;
        |  esac
        |}
        |
        |# 元をもうつないでいるなら、その名前
        |attached_name() {
        |  for i in "${d}RUN"/*/info; do
        |    [ -f "${d}i" ] || continue
        |    attachedSource=${d}(sed -n 's/^source=//p' "${d}i")
        |    if [ "${d}attachedSource" = "${d}1" ]; then
        |      basename "${d}(dirname "${d}i")"; return 0
        |    fi
        |    case "${d}attachedSource,${d}1" in
        |      file:*,file:*) [ "${d}{attachedSource#file:}" -ef "${d}{1#file:}" ] &&
        |        { basename "${d}(dirname "${d}i")"; return 0; } ;;
        |    esac
        |  done
        |  return 1
        |}
        |
        |# usbfs のデバイス番号を sysfs の経路に変える。ブロック機器の経路も同じ USB 配下に並ぶ。
        |usb_topology() {
        |  bus=${d}{1%/*}; bus=${d}{bus##*/}; address=${d}{1##*/}
        |  case "${d}bus/${d}address" in [0-9][0-9][0-9]/[0-9][0-9][0-9]) ;; *) return 1 ;; esac
        |  bus=${d}{bus#"${d}{bus%%[!0]*}"}; address=${d}{address#"${d}{address%%[!0]*}"}
        |  [ "${d}{bus:-0}" -gt 0 ] && [ "${d}{address:-0}" -ge 1 ] && [ "${d}address" -lt 128 ] || return 1
        |  readlink "/sys/dev/char/189:${d}(( (bus - 1) * 128 + address - 1 ))" 2>/dev/null
        |}
        |mount_at() {
        |  awk -v path="${d}1" '${d}5 == path { found = 1; exit } END { exit !found }' /proc/self/mountinfo
        |}
        |android_volume() {  # ${d}1 = USB の sysfs 経路、${d}2 = public ならファイラーにも出たものだけ
        |  awk '${d}5 ~ /^\/mnt\/media_rw\/[^/]+${d}/ { print ${d}3, ${d}5 }' /proc/self/mountinfo |
        |    while read -r block raw; do
        |      case "${d}(readlink "/sys/dev/block/${d}block" 2>/dev/null)" in
        |        "${d}1"/*)
        |          publicPath=/storage/${d}{raw##*/}
        |          if mount_at "${d}publicPath"; then printf '%s\n' "${d}publicPath"; break; fi
        |          if [ "${d}2" != public ]; then printf '%s\n' "${d}raw"; break; fi ;;
        |      esac
        |    done
        |}
        |# Android がマウント中なら、確かめてから取り上げる (書きかけを減らすため先に sync)。
        |# ⚠ 文言は標準エラーへ。z2-vm は z2-disk attach の標準出力をディスクの場所として読む
        |take_from_android() {
        |  usbLocation=${d}(usb_topology "${d}1") || return 0
        |  androidPath=${d}(android_volume "${d}usbLocation" any)
        |  [ -n "${d}androidPath" ] || return 0
        |  echo "⚠ ${androidTake}" >&2
        |  if [ "${d}YES" != 1 ]; then
        |    [ -t 0 ] || die "${cantConfirm}"
        |    printf '%s' "${androidTakeAsk}" >&2
        |    read -r takeAnswer
        |    [ "${d}takeAnswer" = yes ] || die "${cancelled}"
        |  fi
        |  sync
        |}
        |# Android が開ける形式 (FAT・exFAT・NTFS) の区画があるか。調べられなければ「ある」とみなす
        |android_fs() {
        |  have blkid || return 0
        |  for v in "${d}1"/p[0-9]* "${d}1"/disk; do
        |    [ -f "${d}v" ] || continue
        |    case "${d}(blkid -p -s TYPE -o value "${d}v" 2>/dev/null)" in vfat|exfat|ntfs) return 0 ;; esac
        |  done
        |  return 1
        |}
        |# 同じディスク (USB の機器・イメージのファイル) を使う z2-disk を 1 つにする。別のディスクの操作は並んで動ける。
        |# ロックは fd 7 (1 つめ)・6 (clone の 2 つめ)。子 (serve・マウントの道具) には渡さない
        |LOCKED=; LOCKS=0
        |lock_source() {
        |  case "${d}1" in
        |    file:*) key=${d}(stat -Lc '%d-%i' "${d}{1#file:}" 2>/dev/null) || key=${d}(printf '%s' "${d}1" | cksum | cut -d' ' -f1)
        |            key=file-${d}key ;;
        |    *) key=usb-${d}(printf '%s' "${d}1" | cksum | cut -d' ' -f1) ;;
        |  esac
        |  case " ${d}LOCKED " in *" ${d}key "*) return 0 ;; esac
        |  need flock util-linux
        |  mkdir -p "${d}RUN" 2>/dev/null
        |  if [ "${d}LOCKS" = 0 ]; then
        |    exec 7>"${d}RUN/.lock.${d}key"; flock -n 7 || die "${diskInUse}"
        |  else
        |    exec 6>"${d}RUN/.lock.${d}key"; flock -n 6 || die "${diskInUse}"
        |  fi
        |  LOCKS=${d}((LOCKS + 1)); LOCKED="${d}LOCKED ${d}key"
        |}
        |lock_name() {  # つないだ名前から元を引いてロックする
        |  lockedSource=${d}(sed -n 's/^source=//p' "${d}RUN/${d}1/info" 2>/dev/null)
        |  [ -z "${d}lockedSource" ] || lock_source "${d}lockedSource"
        |}
        |wait_android() {
        |  [ -x /system/bin/cmd ] || return 0
        |  if usbLocation=${d}(usb_topology "${d}1"); then
        |    echo "${androidWaiting}"
        |    attempt=0
        |    while [ "${d}attempt" -lt 10 ] && [ "${d}(usb_topology "${d}1")" = "${d}usbLocation" ]; do
        |      androidPath=${d}(android_volume "${d}usbLocation" public)
        |      if [ -n "${d}androidPath" ]; then echo "${androidReturned}"; return 0; fi
        |      sleep 1
        |      attempt=${d}((attempt + 1))
        |    done
        |  fi
        |  echo "z2-disk: ${androidUnconfirmed}" >&2
        |}
        |
        |# USB の許可が無ければ求めて待つ。許可の有無はアプリに直接聞く (z2-usb list の文言は言語で変わる)
        |# ⚠ sh に局所変数は無い。呼び出し元 (attach) の r・p を壊さないよう、ここの名前は ap・arc にする
        |ensure_allowed() {
        |  ap=${d}1
        |  "${d}BIN" allowed "${d}ap" 2>/dev/null; arc=${d}?
        |  [ "${d}arc" = 0 ] && return 0
        |  [ "${d}arc" = 13 ] || return 0
        |  echo "${askAllow}" >&2
        |  z2-usb allow "${d}ap" >/dev/null 2>&1
        |  i=0
        |  while [ ${d}i -lt 60 ]; do
        |    "${d}BIN" allowed "${d}ap" 2>/dev/null && return 0
        |    sleep 1; i=${d}((i + 1))
        |  done
        |  die "${notAllowed}"
        |}
        |
        |NAME=; TEMP=0; srcTemp=0; backupTemp=; doneMessage=; doneNotify=
        |# 元をつなぐ → NAME (D=/run/z2disk/NAME)。もともとつないでいなければ TEMP=1 (終わったら外す)
        |attach() {
        |  resolved=${d}(resolve "${d}1") || exit 1
        |  attach_resolved "${d}resolved"
        |}
        |attach_resolved() {
        |  r=${d}1
        |  case "${d}r" in
        |    name:*) NAME=${d}{r#name:}; lock_name "${d}NAME" ;;
        |    *)
        |      lock_source "${d}r"
        |      if NAME=${d}(attached_name "${d}r"); then :; else
        |        case "${d}r" in
        |          usb:*)
        |            ensure_allowed "${d}{r#usb:}"
        |            take_from_android "${d}{r#usb:}"
        |            pre=usb ;;
        |          *) pre=img ;;
        |        esac
        |        i=0
        |        while :; do
        |          slot=${d}pre${d}i
        |          if [ ! -f "${d}RUN/.vm.${d}slot" ] && [ ! -d "${d}MOUNTS/.${d}slot" ]; then
        |            if mkdir "${d}RUN/${d}slot" 2>/dev/null; then break; fi
        |            [ -d "${d}RUN/${d}slot" ] || exit 1
        |          fi
        |          i=${d}((i + 1))
        |        done
        |        NAME=${d}slot
        |        out=${d}("${d}BIN" serve "${d}r" "${d}RUN/${d}NAME" 6>&- 7>&- 2>&1)
        |        [ "${d}out" = ready ] || { rmdir "${d}RUN/${d}NAME" 2>/dev/null; die "${d}(fail_msg "${d}out")"; }
        |        TEMP=1
        |      fi ;;
        |  esac
        |  D=${d}RUN/${d}NAME
        |  require_unmounted
        |  [ ! -f "${d}RUN/.vm.${d}NAME" ] || die "${vmDiskBusy}"
        |}
        |require_unmounted() {
        |  [ ! -d "${d}MOUNTS/.${d}NAME" ] || die "${mountedDisk}"
        |}
        |detach_name() {
        |  n=${d}1
        |  rawDisk=${d}RUN/${d}n
        |  releasedSource=${d}(sed -n 's/^source=//p' "${d}rawDisk/info" 2>/dev/null)
        |  waitAndroid=0
        |  case "${d}releasedSource" in usb:*) [ "${d}2" != wait ] || ! android_fs "${d}rawDisk" || waitAndroid=1 ;; esac
        |  if [ -f "${d}rawDisk/disk" ] || mount_at "${d}rawDisk"; then
        |    sync
        |    if ! umount "${d}rawDisk"; then echo "z2-disk: ${detachFailed}" >&2; return 1; fi
        |  fi
        |  if [ -d "${d}rawDisk" ]; then
        |    rmdir "${d}rawDisk" || { echo "z2-disk: ${detachFailed}" >&2; return 1; }
        |  fi
        |  rm -f "${d}RUN/.vm.${d}n" || return 1
        |  if [ "${d}waitAndroid" = 1 ]; then wait_android "${d}{releasedSource#usb:}"; fi
        |}
        |release_temporary() {
        |  releaseStatus=0
        |  [ "${d}TEMP" != 1 ] || detach_name "${d}NAME" "${d}1" || releaseStatus=1
        |  [ "${d}srcTemp" != 1 ] || detach_name "${d}srcName" "${d}1" || releaseStatus=1
        |  TEMP=0; srcTemp=0
        |  return "${d}releaseStatus"
        |}
        |cleanup() {
        |  [ -z "${d}backupTemp" ] || rm -f -- "${d}backupTemp"
        |  release_temporary ""
        |}
        |trap 'cleanup' EXIT
        |trap 'exit 130' INT TERM HUP
        |
        |info() { sed -n "s/^${d}1=//p" "${d}D/info"; }
        |describe() {
        |  printf '  %s %s  %s' "${d}(info vendor | sed 's/ *${d}//')" "${d}(info product | sed 's/ *${d}//')" "${d}(gb "${d}(info size)")"
        |  parts=${d}(sed -n 's/^\(p[0-9]*\)=.*+\(.*\)${d}/\1 \2/p' "${d}D/info")
        |  if [ -n "${d}parts" ]; then
        |    printf '  (%s' "${inside}"
        |    echo "${d}parts" | while read -r p s; do printf ' %s %s' "${d}p" "${d}(gb "${d}s")"; done
        |    printf ')'
        |  fi
        |  echo
        |}
        |confirm() {
        |  echo "${d}1"
        |  describe
        |  [ "${d}YES" = 1 ] && return 0
        |  [ -t 0 ] || die "${cantConfirm}"
        |  printf '%s' "${typeYes}"
        |  read -r a
        |  [ "${d}a" = yes ] || die "${cancelled}"
        |}
        |notify() { have z2-notify && z2-notify "z2-disk" "${d}1" >/dev/null 2>&1; }
        |
        |# ISO の中を見る: hybrid (そのまま起動できる) / windows / plain
        |iso_kind() {
        |  if [ "${d}(dd if="${d}1" bs=1 skip=510 count=2 2>/dev/null | od -An -tx1 | tr -d ' ')" = 55aa ]; then echo hybrid; return; fi
        |  if have 7z && 7z l "${d}1" 2>/dev/null | grep -qiE 'sources[/\\]install\.(wim|esd)|sources[/\\]boot\.wim'; then echo windows; return; fi
        |  # ISO9660 の印 (32769 バイト目の CD001) が無いものはディスクのイメージ (.img)。hybrid の注意は ISO にだけ出す
        |  if [ "${d}(dd if="${d}1" bs=1 skip=32769 count=5 2>/dev/null)" = CD001 ]; then echo plain; else echo image; fi
        |}
        |
        |# 圧縮したイメージ (1.1.89): 先頭の印で見分け、展開しながら書く・読み比べる。空 = 圧縮していない
        |img_codec() {
        |  case "${d}(dd if="${d}1" bs=6 count=1 2>/dev/null | od -An -tx1 | tr -d ' \n')" in
        |    fd377a585a00) echo xz ;;
        |    28b52ffd*) echo zstd ;;
        |    1f8b*) echo gzip ;;
        |  esac
        |}
        |codec_tools() {
        |  case "${d}codec" in
        |    xz) need xz xz ;;
        |    zstd) need zstd zstd ;;
        |    gzip) need gzip gzip ;;
        |  esac
        |}
        |unpack() {
        |  case "${d}codec" in
        |    xz) xz -dc -- "${d}1" ;;
        |    zstd) zstd -dcq -- "${d}1" ;;
        |    gzip) gzip -dc -- "${d}1" ;;
        |    *) cat -- "${d}1" ;;
        |  esac
        |}
        |unpacked_size() {  # 分かるときだけ展開後のバイト数 (gzip は 4GB を超えると正しく出ないので聞かない)
        |  case "${d}codec" in
        |    xz) xz --robot -l -- "${d}1" 2>/dev/null | awk '${d}1 == "totals" { print ${d}5 }' ;;
        |    zstd) zstd -lv -- "${d}1" 2>/dev/null | sed -n 's/.*Decompressed Size:.*(\([0-9][0-9]*\) B).*/\1/p' | head -1 ;;
        |    gzip) ;;
        |    *) fsize "${d}1" ;;
        |  esac
        |}
        |# 展開して先へ。展開の失敗 (壊れた圧縮) は dd からは見えないので印のファイルで渡す
        |unpack_to() {  # ${d}1 = 元・${d}2 = 先・${d}3 = 総バイト数 (分からなければ 0)
        |  bad=${d}{TMPDIR:-/tmp}/z2disk-unpack.${d}${d}; rm -f "${d}bad"
        |  { unpack "${d}1" || : > "${d}bad"; } | copy_progress - "${d}2" "${d}3" || { rm -f "${d}bad"; return 1; }
        |  [ ! -e "${d}bad" ] || { rm -f "${d}bad"; return 1; }
        |}
        |dd_copy() {  # ${d}1 = 元 (- は標準入力)、残りは dd に渡す
        |  src=${d}1; shift
        |  if [ "${d}src" = - ]; then dd iflag=fullblock "${d}@"; else dd if="${d}src" "${d}@"; fi
        |}
        |
        |copy_progress() {  # ${d}1 = 元・${d}2 = 先・${d}3 = 総バイト数
        |  if ! dd --help 2>&1 | grep -q status=; then
        |    dd_copy "${d}1" of="${d}2" bs=4M conv=fsync,notrunc
        |    return
        |  fi
        |  if ! printf 'a\rb\nc\n' | awk 'BEGIN { RS = "[\r\n]" } END { exit (NR != 3) }'; then
        |    dd_copy "${d}1" of="${d}2" bs=4M conv=fsync,notrunc status=progress
        |    return
        |  fi
        |  tty=0; [ ! -t 2 ] || tty=1
        |  # sh のパイプは末尾の終了値だけを返す。dd の値は別の行で渡す。
        |  (
        |    LC_ALL=C; export LC_ALL; dd_copy "${d}1" of="${d}2" bs=4M conv=fsync,notrunc status=progress
        |    printf '\nz2-disk dd exit %s\n' "${d}?"
        |  ) 2>&1 | LC_ALL=C awk -v total="${d}3" -v tty="${d}tty" -v remaining="${copyRemaining}" '
        |    BEGIN { RS = "[\r\n]"; status = 1 }
        |    /^z2-disk dd exit [0-9]+${d}/ { status = ${d}4; next }
        |    !length { next }
        |    {
        |      if (${d}1 > 0 && ${d}1 < total && ${d}0 ~ /^[0-9]+ bytes? / &&
        |          match(${d}0, /, [0-9]+([.][0-9]+)? s,/)) {
        |        elapsed = substr(${d}0, RSTART + 2, RLENGTH - 5)
        |        if (elapsed > 0) {
        |          eta = int((total - ${d}1) * elapsed / ${d}1 + 0.999)
        |          ${d}0 = sprintf("%s (%d%%, %s %02d:%02d:%02d)", ${d}0, 100 * ${d}1 / total,
        |                       remaining, eta / 3600, (eta % 3600) / 60, eta % 60)
        |          if (tty) { printf "\r%s\033[K", ${d}0; active = 1; fflush(); next }
        |        }
        |      }
        |      if (active) { printf "\n"; active = 0 }
        |      print
        |      fflush()
        |    }
        |    END { if (active) printf "\n"; exit status }
        |  ' >&2
        |}
        |
        |manifest_hash() {
        |  Z2DISK_ISO_NAME="${d}{iso##*/}" LC_ALL=C awk '
        |    BEGIN {
        |      name = ENVIRON["Z2DISK_ISO_NAME"]
        |      for (i = 1; i <= length(name); i++) {
        |        c = substr(name, i, 1)
        |        escaped = escaped (c == "\\" ? "\\\\" : c == "\n" ? "\\n" : c == "\r" ? "\\r" : c)
        |      }
        |    }
        |    {
        |      sub(/\r${d}/, "")
        |      if (substr(${d}0, 1, 1) == "#") next
        |      if (match(${d}0, /^\\?SHA256 \(/)) {
        |        tagged = substr(${d}0, RLENGTH + 1)
        |        base = substr(${d}0, 1, 1) == "\\" ? escaped : name
        |        sub(/^\.\//, "", tagged)
        |        prefix = base ") = "
        |        if (index(tagged, prefix) != 1) next
        |        hash = substr(tagged, length(prefix) + 1)
        |      } else {
        |        sep = match(${d}0, /[ \t]/)
        |        if (!sep) next
        |        hash = substr(${d}0, 1, sep - 1)
        |        marked = sub(/^\\/, "", hash)
        |        file = substr(${d}0, sep + 1)
        |        sub(/^[ *]/, "", file)
        |        sub(/^\.\//, "", file)
        |        if (file != (marked ? escaped : name)) next
        |      }
        |      hash = tolower(hash)
        |      if (length(hash) != 64 || hash !~ /^[0-9a-f]+${d}/ || (found && result != hash)) exit 2
        |      found = 1; result = hash
        |    }
        |    END { if (found) print result }
        |  ' < "${d}manifest"
        |}
        |
        |iso_stamp() { stat -Lc '%d:%i:%s:%y:%z' "${d}iso"; }
        |iso_stamp_matches() { [ -z "${d}stamp" ] || [ "${d}(iso_stamp)" = "${d}stamp" ]; }
        |prepare_iso() {
        |  iso=${d}1; [ -f "${d}iso" ] || die "${noIso}"
        |  expectedHash=${d}SHA256; manifest=; stamp=
        |  if [ -z "${d}expectedHash" ]; then
        |    manifest=${d}(dirname "${d}iso")/SHA256SUMS
        |    if [ -e "${d}manifest" ] || [ -L "${d}manifest" ]; then
        |      [ -f "${d}manifest" ] && expectedHash=${d}(manifest_hash) || die "${checksumManifest}"
        |    fi
        |  fi
        |  if [ "${d}DRY_RUN" = 1 ] || [ -z "${d}expectedHash" ]; then return; fi
        |  need sha256sum coreutils
        |  stamp=${d}(iso_stamp) || die "${checksumRead}"
        |  echo "${checksumChecking}"
        |  actualHash=${d}(sha256sum < "${d}iso") || die "${checksumRead}"
        |  actualHash=${d}{actualHash%% *}
        |  iso_stamp_matches || die "${checksumChanged}"
        |  [ "${d}actualHash" = "${d}expectedHash" ] || die "${checksumMismatch}"
        |  printf '✅ SHA-256\n'
        |}
        |
        |cmd_verify() {  # ${d}1 = ISO かイメージ (D はつないだ後)
        |  codec=${d}(img_codec "${d}1")
        |  if [ -z "${d}codec" ]; then
        |    size=${d}(fsize "${d}1"); sz=${d}(gb "${d}size")
        |    echo "${comparing}"
        |    if cmp -n "${d}size" "${d}1" "${d}D/disk"; then echo "✅ ${same}"; return 0; fi
        |    echo "❌ ${differ}" >&2
        |    return 1
        |  fi
        |  codec_tools
        |  size=${d}(unpacked_size "${d}1"); if [ -n "${d}size" ]; then sz=${d}(gb "${d}size"); else sz=${d}codec; fi
        |  echo "${comparing}"
        |  # 展開した中身が先に尽きる (EOF on -) = ディスクの先頭がイメージと同じ。GNU diffutils 3.12 は '-' と引用符で囲む
        |  bad=${d}{TMPDIR:-/tmp}/z2disk-unpack.${d}${d}; rm -f "${d}bad"
        |  out=${d}( { unpack "${d}1" || : > "${d}bad"; } | LC_ALL=C cmp - "${d}D/disk" 2>&1 ); rc=${d}?
        |  if [ ! -e "${d}bad" ] && { [ "${d}rc" = 0 ] || case "${d}out" in *'EOF on -'*|*"EOF on '-'"*|*'EOF on ‘-’'*) true ;; *) false ;; esac; }; then
        |    echo "✅ ${same}"; return 0
        |  fi
        |  rm -f "${d}bad"
        |  echo "❌ ${differ}" >&2
        |  return 1
        |}

        |same_disk_data() {
        |  sz=${d}(gb "${d}3")
        |  echo "${comparing}"
        |  # cmp は FUSE ファイル同士を短いブロックで読むので、ディスク全体では SHA-256 を比較する。
        |  sourceHash=${d}(sha256sum < "${d}1") && targetHash=${d}(sha256sum < "${d}2") &&
        |    [ "${d}sourceHash" = "${d}targetHash" ]
        |}

        |# 一覧の名前や番号を表示用の場所に変える。USB を接続する道は通らない。
        |preview_disk() {
        |  planned=${d}(disk_source "${d}1") && [ -n "${d}planned" ] || exit 1
        |  case "${d}1" in
        |    name:*) printf '%s (%s)\n' "${d}{1#name:}" "${d}{planned#usb:}" ;;
        |    *) printf '%s\n' "${d}{planned#usb:}" ;;
        |  esac
        |}
        |preview_selector() {
        |  plannedSelector=${d}(resolve "${d}1") || exit 1
        |  preview_disk "${d}plannedSelector"
        |}
        |preview_header() { printf '%s (%s)\n' "${dryRun}" "${d}cmd"; }
        |preview_copy() {
        |  preview_header
        |  printf '  %s → %s\n' "${d}1" "${d}2"
        |  case "${d}cmd" in
        |    make) printf '  FAT32, MBR, UEFI\n' ;;
        |    write) [ "${d}VERIFY" = 0 ] || printf '  --verify\n' ;;
        |  esac
        |  if [ "${d}cmd" = write ] && [ "${d}PERSIST" = 1 ]; then printf '  --persist\n'; fi
        |}
        |preview_iso() {
        |  plannedTarget=${d}(preview_selector "${d}2") || exit 1
        |  preview_copy "${d}1" "${d}plannedTarget"
        |  [ -z "${d}codec" ] || printf '  %s\n' "${d}codec"
        |  if [ -n "${d}expectedHash" ]; then
        |    if [ -n "${d}manifest" ]; then printf '  SHA-256 (%s) %s\n' "${d}manifest" "${d}expectedHash"
        |    else printf '  --sha256 %s\n' "${d}expectedHash"; fi
        |  fi
        |}
        |
        |cmd_backup() {
        |  case "${d}1" in /*) image=${d}1 ;; *) image=${d}PWD/${d}1 ;; esac
        |  [ ! -e "${d}image" ] && [ ! -L "${d}image" ] || die "${backupExists}"
        |  if [ "${d}DRY_RUN" = 1 ]; then
        |    plannedSource=${d}(preview_selector "${d}2") || exit 1
        |    preview_copy "${d}plannedSource" "${d}image"
        |    return
        |  fi
        |  [ "${d}VERIFY" != 1 ] || need sha256sum coreutils
        |  backupTemp=${d}(mktemp "${d}{image%/*}/.z2disk.XXXXXXXX") || die "${backupFail}"
        |  attach "${d}2"
        |  backupSize=${d}(info size)
        |  copy_progress "${d}D/disk" "${d}backupTemp" "${d}backupSize" || die "${backupFail}"
        |  [ "${d}(fsize "${d}backupTemp")" -eq "${d}backupSize" ] || die "${backupFail}"
        |  if [ "${d}VERIFY" = 1 ]; then
        |    same_disk_data "${d}D/disk" "${d}backupTemp" "${d}backupSize" || die "${backupFail}"
        |  fi
        |  # 同じフォルダで付け替え、先に同じ名前を使った処理や既存ファイルを上書きしない。
        |  mv -nT -- "${d}backupTemp" "${d}image" || die "${backupFail}"
        |  [ ! -e "${d}backupTemp" ] || die "${backupExists}"
        |  backupTemp=
        |  doneMessage="${backupDone}"
        |}

        |disk_source() {
        |  case "${d}1" in
        |    name:*) sed -n 's/^source=//p' "${d}RUN/${d}{1#name:}/info" ;;
        |    *) printf '%s\n' "${d}1" ;;
        |  esac
        |}
        |cmd_clone() {
        |  [ "${d}DRY_RUN" = 1 ] || [ "${d}VERIFY" != 1 ] || need sha256sum coreutils
        |  # どちらの番号も、USB を Android から外す前に解決する。
        |  srcResolved=${d}(resolve "${d}1") && dstResolved=${d}(resolve "${d}2") || exit 1
        |  srcSource=${d}(disk_source "${d}srcResolved") && dstSource=${d}(disk_source "${d}dstResolved") || exit 1
        |  [ -n "${d}srcSource" ] && [ -n "${d}dstSource" ] || exit 1
        |  [ "${d}srcSource" != "${d}dstSource" ] || die "${cloneSame}"
        |  case "${d}srcSource" in
        |    file:*) case "${d}dstSource" in
        |      file:*) [ ! "${d}{srcSource#file:}" -ef "${d}{dstSource#file:}" ] || die "${cloneSame}" ;;
        |    esac ;;
        |  esac
        |  if [ "${d}DRY_RUN" = 1 ]; then
        |    plannedSource=${d}(preview_disk "${d}srcResolved") && plannedTarget=${d}(preview_disk "${d}dstResolved") || exit 1
        |    preview_copy "${d}plannedSource" "${d}plannedTarget"
        |    return
        |  fi
        |  attach_resolved "${d}srcResolved"
        |  srcName=${d}NAME; srcTemp=${d}TEMP; srcDisk=${d}D/disk
        |  TEMP=0
        |  cloneSize=${d}(info size); cloneBlock=${d}(info block)
        |  attach_resolved "${d}dstResolved"
        |  [ "${d}cloneSize" -gt 0 ] && [ "${d}(info size)" = "${d}cloneSize" ] &&
        |    [ -n "${d}cloneBlock" ] && [ "${d}(info block)" = "${d}cloneBlock" ] || die "${cloneSize}"
        |  printf '  %s → %s\n' "${d}1" "${d}2"
        |  confirm "${cloneConfirm}"
        |  copy_progress "${d}srcDisk" "${d}D/disk" "${d}cloneSize" || die "${writeFail}"
        |  if [ "${d}VERIFY" = 1 ]; then
        |    same_disk_data "${d}srcDisk" "${d}D/disk" "${d}cloneSize" || die "${differ}"
        |    echo "✅ ${same}"
        |  fi
        |  doneMessage="${cloned}"
        |}
        |
        |cmd_write() {
        |  prepare_iso "${d}1"
        |  codec=${d}(img_codec "${d}iso")
        |  [ -z "${d}codec" ] || [ "${d}PERSIST" = 0 ] || die "${persistNo}"
        |  if [ "${d}DRY_RUN" = 1 ]; then preview_iso "${d}iso" "${d}2"; return; fi
        |  codec_tools
        |  attach "${d}2"
        |  size=${d}(unpacked_size "${d}iso"); dsize=${d}(info size); dsz=${d}(gb "${d}dsize"); base=${d}(basename "${d}iso")
        |  if [ -n "${d}size" ]; then isz=${d}(gb "${d}size"); [ "${d}size" -le "${d}dsize" ] || die "${tooBig}"; fi
        |  if [ -z "${d}codec" ]; then
        |    k=${d}(iso_kind "${d}iso")
        |    [ "${d}k" = windows ] && die "${windowsIso}"
        |    [ "${d}k" = plain ] && echo "⚠ ${notHybrid}"
        |  fi
        |  [ "${d}PERSIST" = 1 ] && persist_check "${d}iso"
        |  confirm "${writeConfirm}"
        |  iso_stamp_matches || die "${checksumChanged}"
        |  start=${d}(date +%s)
        |  if [ -z "${d}codec" ]; then copy_progress "${d}iso" "${d}D/disk" "${d}size" || die "${writeFail}"
        |  else unpack_to "${d}iso" "${d}D/disk" "${d}{size:-0}" || die "${writeFail}"; fi
        |  iso_stamp_matches || die "${checksumChanged}"
        |  sec=${d}(( ${d}(date +%s) - start ))
        |  if [ "${d}VERIFY" = 1 ]; then cmd_verify "${d}iso" || { notify "${verifyNotify}"; exit 1; }; fi
        |  [ "${d}PERSIST" = 1 ] && persist_on
        |  doneMessage="${wrote}"; doneNotify="${writeDone}"
        |}
        |
        |# --persist (Arch Linux・archiso): ISO の後ろの空きに ext4 (ラベル Z2PERSIST) を足し、EFI の領域 (FAT) の起動の設定
        |# (loader/entries/*.conf の archisobasedir= のある options) に cow_label=Z2PERSIST を足す。archiso の hooks/archiso は
        |# cow_label があると /dev/disk/by-label/<ラベル> を変更の置き場にする (cow_persistent の既定が P = 残す)。
        |# BIOS の起動の設定 (syslinux) は ISO9660 の中なので触らない = 残るのは UEFI で起動したときだけ。
        |# ⚠ 読み比べ (verify) は足す前に行う。後で z2-disk verify すると、EFI の領域 (ISO の範囲の中) を書き換えた分が違いとして出る
        |# Ubuntu (casper・1.1.89): ラベル writable の ext4 と、起動の引数 persistent。
        |# Debian live (live-boot・1.1.89): ラベル persistence の ext4 とその中の persistence.conf (/ union)、起動の引数 persistence。
        |# どちらも引数が無いと保存の場所を使わないので、ISO9660 の中の起動の設定 (grub.cfg・isolinux) の /casper/vmlinuz / boot=live の行の
        |# (24.04 の grub.cfg には boot=casper が無いので /casper/vmlinuz の行で見る) quiet splash (12 バイト) を、同じ長さの "persistent  " / "persistence " に書き換える (長さを変えなければ ISO9660 は壊れない)。
        |# 場所は書く前に ISO から数える (書いた後のディスクの同じ位置)。BIOS と UEFI のどちらで起動しても残る
        |persist_check() {  # $1 = ISO。書く前に種類・空き・書き換える場所を見る
        |  pkind=${d}(LC_ALL=C grep -a -o -m1 -E 'archisobasedir=|boot=casper|/casper/vmlinuz|boot=live' "${d}1" 2>/dev/null | head -1)
        |  need sfdisk util-linux; need mkfs.ext4 e2fsprogs
        |  case "${d}pkind" in
        |    archisobasedir=) pkind=arch; plabel=Z2PERSIST; need mcopy mtools ;;
        |    boot=casper|/casper/vmlinuz) pkind=ubuntu; pre=/casper/vmlinuz; plabel=writable; pword='persistent  ' ;;
        |    boot=live) pkind=debian; pre=boot=live; plabel=persistence; pword='persistence '; need debugfs e2fsprogs ;;
        |    *) die "${persistNo}" ;;
        |  esac
        |  if [ "${d}pkind" != arch ]; then
        |    poffsets=${d}(LC_ALL=C grep -a -b -o -E "${d}pre[^[:cntrl:]]*quiet splash" "${d}1" 2>/dev/null |
        |      LC_ALL=C awk '{ i = index(${d}0, ":"); print substr(${d}0, 1, i - 1) + length(${d}0) - i - 12 }')
        |    [ -n "${d}poffsets" ] || die "${persistNo}"
        |  fi
        |  [ ${d}(( dsize - size )) -ge 104857600 ] || { fsz=${d}(gb "${d}(( dsize - size ))"); die "${persistSmall}"; }
        |}
        |persist_on() {
        |  # 今あるパーティションの終わりの次の 1MiB の境目から最後まで (セクタは 512 バイト)
        |  last=${d}(sfdisk -d "${d}D/disk" 2>/dev/null | sed -n 's/.*start= *\([0-9]*\), *size= *\([0-9]*\).*/\1 \2/p' | awk '{ e = ${d}1 + ${d}2; if (e > m) m = e } END { print m + 0 }')
        |  esp=
        |  if [ "${d}pkind" = arch ]; then
        |    esp=${d}(sfdisk -d "${d}D/disk" 2>/dev/null | grep -E 'type= *(ef|C12A7328-F81F-11D2-BA4B-00A0C93EC93B)' | head -1 | sed -n 's/^[^:]*[^0-9]\([0-9][0-9]*\) *:.*/\1/p')
        |    [ -n "${d}esp" ] || die "${persistNo}"
        |  fi
        |  [ "${d}last" -gt 0 ] || die "${persistNo}"
        |  start=${d}(( (last + 2047) / 2048 * 2048 ))
        |  fsz=${d}(gb "${d}(( dsize - start * 512 ))")
        |  [ ${d}(( dsize - start * 512 )) -ge 104857600 ] || die "${persistSmall}"
        |  before=${d}(ls "${d}D" | grep '^p[0-9]')
        |  # GPT の ISO (Ubuntu など) は予備の表と「使える範囲の終わり」が ISO の末尾にあり、その先に足せない (1.1.89)。
        |  # 予備の表をディスクの末尾へ移してから足す。種類は MBR でも GPT でも通る別名 L (MBR では 83)
        |  if sfdisk -d "${d}D/disk" 2>/dev/null | grep -q '^label: *gpt'; then
        |    err=${d}(sfdisk -q --relocate gpt-bak-std "${d}D/disk" 2>&1 >/dev/null) || die "${tableFail}"
        |  fi
        |  err=${d}(printf 'start=%s, type=L\n' "${d}start" | sfdisk -q -a --no-reread "${d}D/disk" 2>&1 >/dev/null) || die "${tableFail}"
        |  # 新しくできた pN (MBR の 1 番目が種類 0 の ISO もあるので、数えずに増えたものを見る)
        |  pp=; i=0
        |  while [ -z "${d}pp" ] && [ ${d}i -lt 20 ]; do
        |    for x in ${d}(ls "${d}D" | grep '^p[0-9]'); do printf '%s\n' "${d}before" | grep -qx "${d}x" || pp=${d}x; done
        |    [ -n "${d}pp" ] || sleep 0.2; i=${d}((i + 1))
        |  done
        |  [ -n "${d}pp" ] || die "${noPart}"
        |  # inode の表はここで 0 で埋め切る (1.1.94)。z2disk の FUSE は 0 埋めを USB メモリに任せられないので、既定だと
        |  # 埋めないまま「済み」の印も付かず、PC の Linux が起動のたびに裏で埋め続ける (117GB で約 2GB)。遅い USB メモリでは
        |  # それが履歴などの小さな書き込みを待たせ、プロンプトの戻りが遅くなる。ジャーナルは埋めなくてよい (jbd2 は古い中身を読まない)
        |  set -- ext4; echo "${creatingFs}"
        |  mkfs.ext4 -q -F -E lazy_itable_init=0 -L "${d}plabel" "${d}D/${d}pp" >/dev/null || die "${fsFail}"
        |  if [ "${d}pkind" != arch ]; then
        |    for o in ${d}poffsets; do
        |      printf '%s' "${d}pword" | dd of="${d}D/disk" bs=1 seek="${d}o" conv=notrunc 2>/dev/null || die "${writeFail}"
        |    done
        |    if [ "${d}pkind" = debian ]; then
        |      t=${d}{TMPDIR:-/tmp}/z2disk-persistence.${d}${d}
        |      printf '/ union\n' > "${d}t"
        |      debugfs -w -R "write ${d}t persistence.conf" "${d}D/${d}pp" >/dev/null 2>&1 || { rm -f "${d}t"; die "${writeFail}"; }
        |      rm -f "${d}t"
        |    fi
        |    sync
        |    echo "${persistOn}"
        |    echo "${persistBootText}"
        |    return
        |  fi
        |  # 起動の設定 (FAT) の options に足す
        |  t=${d}{TMPDIR:-/tmp}/z2disk-entry.${d}${d}; k=0
        |  for e in ${d}(MTOOLS_SKIP_CHECK=1 mdir -b -i "${d}D/p${d}esp" ::/loader/entries 2>/dev/null); do
        |    case "${d}e" in *.conf) ;; *) continue ;; esac
        |    MTOOLS_SKIP_CHECK=1 mtype -i "${d}D/p${d}esp" "${d}e" > "${d}t" 2>/dev/null || continue
        |    grep -q '^options.*archisobasedir=' "${d}t" || continue
        |    grep -q 'cow_label=' "${d}t" || sed -i 's/^\(options.*[^ ]\) *${d}/\1 cow_label=Z2PERSIST/' "${d}t"
        |    MTOOLS_SKIP_CHECK=1 mcopy -o -i "${d}D/p${d}esp" "${d}t" "${d}e" || { rm -f "${d}t"; die "${writeFail}"; }
        |    k=${d}((k + 1))
        |  done
        |  rm -f "${d}t"
        |  [ ${d}k -gt 0 ] || die "${persistNo}"
        |  sync
        |  echo "${persistOn}"
        |  echo "${persistUefi}"
        |}
        |
        |run_table() {
        |  if [ "${d}fsBlock" != 512 ]; then set -- --sector-size "${d}fsBlock" "${d}@"; fi
        |  # 前の表 (ISO を書いた後の GPT など) への注意は出さない。失敗したときだけ出す
        |  err=${d}(printf '%s\n' "${d}tableInput" | sfdisk -q --wipe always --wipe-partitions always "${d}@" "${d}D/disk" 2>&1 >/dev/null)
        |}
        |wait_partition() {
        |  tries=0
        |  while [ ! -e "${d}1" ] && [ "${d}tries" -lt 20 ]; do sleep 0.2; tries=${d}((tries + 1)); done
        |  [ -e "${d}1" ] || die "${noPart}"
        |}
        |format_tools() {
        |  need sfdisk util-linux
        |  case "${d}1" in
        |    fat32) need mkfs.fat dosfstools ;;
        |    exfat) need mkfs.exfat exfatprogs ;;
        |    ntfs)  need mkfs.ntfs 'ntfs-3g / ntfsprogs' ;;
        |    ext4)  need mkfs.ext4 e2fsprogs ;;
        |    btrfs) need mkfs.btrfs btrfs-progs ;;
        |    xfs)   need mkfs.xfs xfsprogs ;;
        |    f2fs)  need mkfs.f2fs f2fs-tools ;;
        |    swap)  need mkswap util-linux ;;
        |    *) die "${fsBad}" ;;
        |  esac
        |}
        |partition_type() {
        |  case "${d}1" in
        |    fat32) mbrType=c ;;
        |    exfat|ntfs) mbrType=7 ;;
        |    swap) mbrType=82 ;;
        |    *) mbrType=83 ;;
        |  esac
        |  case "${d}mbrType" in
        |    c|7) gptType=EBD0A0A2-B9E5-4433-87C0-68B6B72699C7 ;;  # Microsoft Basic Data
        |    82) gptType=0657FD6D-A4AB-43C4-84E5-0933C84B4F4F ;;  # Linux swap
        |    *) gptType=0FC63DAF-8483-4772-8E79-3D69D8477DE4 ;;  # Linux filesystem
        |  esac
        |}
        |format_partition() {  # ${d}1 = 形式、${d}2 = 名前、${d}3 = 区画のパス
        |  sectorOverride=
        |  [ "${d}fsBlock" = 512 ] || sectorOverride=${d}fsBlock
        |  echo "${creatingFs}"
        |  part=${d}3
        |  case "${d}1" in
        |    fat32) mkfs.fat -F 32 -S "${d}fsBlock" ${d}{2:+-n "${d}(printf '%s' "${d}2" | tr 'a-z' 'A-Z' | cut -c1-11)"} "${d}part" ;;
        |    exfat) mkfs.exfat ${d}{sectorOverride:+-s "${d}sectorOverride"} ${d}{2:+-L "${d}(printf '%s' "${d}2" | cut -c1-15)"} "${d}part" ;;
        |    ntfs)  mkfs.ntfs -Q -F -s "${d}fsBlock" ${d}{2:+-L "${d}2"} "${d}part" ;;
        |    ext4)  mkfs.ext4 -q -F -E nodiscard ${d}{sectorOverride:+-b "${d}sectorOverride"} ${d}{2:+-L "${d}2"} "${d}part" ;;
        |    btrfs) mkfs.btrfs -f -K ${d}{2:+-L "${d}2"} "${d}part" ;;
        |    xfs)   mkfs.xfs -f -K -s size="${d}fsBlock" ${d}{2:+-L "${d}2"} "${d}part" ;;
        |    f2fs)  mkfs.f2fs -f -t 0 ${d}{sectorOverride:+-w "${d}sectorOverride"} ${d}{2:+-l "${d}2"} "${d}part" ;;
        |    swap)  mkswap ${d}{2:+-L "${d}2"} "${d}part" ;;
        |    *) die "${fsBad}" ;;
        |  esac >/dev/null || die "${fsFail}"
        |}
        |mk_fs() {  # 既定の区画 1 つ (format と make)
        |  fsBlock=${d}(info block)
        |  [ -n "${d}fsBlock" ] || die "${eBlock}"
        |  partition_type "${d}1"
        |  if [ "${d}GPT" = 1 ]; then
        |    tableInput=${d}(printf 'label: gpt\n,,%s\n' "${d}gptType")
        |  else
        |    tableInput=${d}(printf 'label: dos\n,,%s,*\n' "${d}mbrType")
        |  fi
        |  echo "${creatingTable}"
        |  run_table || die "${tableFail}"
        |  wait_partition "${d}D/p1"
        |  format_partition "${d}1" "${d}2" "${d}D/p1"
        |}
        |
        |parse_partition() {
        |  case "${d}1" in *"${d}PART_NEWLINE"*) die "${partUsage}" ;; *:*) ;; *) die "${partUsage}" ;; esac
        |  partFs=${d}{1%%:*}
        |  case "${d}partFs" in fat32|exfat|ntfs|ext4|btrfs|xfs|f2fs|swap) ;; *) die "${partUsage}" ;; esac
        |  partFields=${d}{1#*:}
        |  partSize=${d}{partFields%%:*}
        |  partLabel=
        |  case "${d}partFields" in *:*) partLabel=${d}{partFields#*:} ;; esac
        |  case "${d}partSize" in
        |    rest) partBytes=0; return ;;
        |    *M) multiplier=1048576 ;;
        |    *G) multiplier=1073741824 ;;
        |    *T) multiplier=1099511627776 ;;
        |    *) die "${partUsage}" ;;
        |  esac
        |  amount=${d}{partSize%?}
        |  case "${d}amount" in ''|*[!0-9]*) die "${partUsage}" ;; esac
        |  amount=${d}{amount#"${d}{amount%%[!0]*}"}
        |  [ -n "${d}amount" ] && [ "${d}amount" -le "${d}((9223372036854775807 / multiplier))" ] 2>/dev/null || die "${partUsage}"
        |  partBytes=${d}((amount * multiplier))
        |}
        |add_partition() {
        |  [ "${d}PART_REST" = 0 ] || die "${partRestLast}"
        |  parse_partition "${d}1"
        |  if [ "${d}partBytes" = 0 ]; then PART_REST=1; fi
        |  PART_LAYOUT="${d}{PART_LAYOUT:+${d}PART_LAYOUT${d}PART_NEWLINE}${d}1"
        |  PART_COUNT=${d}((PART_COUNT + 1))
        |}
        |describe_partitions() {
        |  partNumber=0
        |  while IFS= read -r spec; do
        |    parse_partition "${d}spec"
        |    partNumber=${d}((partNumber + 1))
        |    printf '  p%s  %s  %s' "${d}partNumber" "${d}partFs" "${d}partSize"
        |    if [ -n "${d}partLabel" ]; then printf '  (%s)' "${d}partLabel"; fi
        |    printf '\n'
        |  done <<EOF
        |${d}PART_LAYOUT
        |EOF
        |}
        |partition_table_input() {
        |  if [ "${d}GPT" = 1 ]; then printf 'label: gpt\n'; else printf 'label: dos\n'; fi
        |  startSector=${d}((1048576 / fsBlock))
        |  while IFS= read -r spec; do
        |    parse_partition "${d}spec"
        |    partition_type "${d}partFs"
        |    type=${d}mbrType; [ "${d}GPT" = 0 ] || type=${d}gptType
        |    if [ "${d}partBytes" = 0 ]; then
        |      printf 'start=%s, type=%s\n' "${d}startSector" "${d}type"
        |    else
        |      # セクター数で渡す。単位付きの指定だと sfdisk が収まる大きさに縮めることがある。
        |      sectors=${d}((partBytes / fsBlock))
        |      printf 'start=%s, size=%s, type=%s\n' "${d}startSector" "${d}sectors" "${d}type"
        |      startSector=${d}((startSector + sectors))
        |    fi
        |  done <<EOF
        |${d}PART_LAYOUT
        |EOF
        |}
        |format_layout() {
        |  if [ "${d}GPT" = 1 ]; then table=GPT; limit=16; else table=MBR; limit=4; fi  # z2disk.c の MAXPART
        |  [ "${d}PART_COUNT" -le "${d}limit" ] || die "${partLimit}"
        |  if [ "${d}DRY_RUN" = 1 ]; then
        |    plannedTarget=${d}(preview_selector "${d}1") || exit 1
        |    preview_header
        |    printf '  %s (%s)\n' "${d}plannedTarget" "${d}table"
        |    describe_partitions
        |    return
        |  fi
        |  while IFS= read -r spec; do
        |    parse_partition "${d}spec"
        |    format_tools "${d}partFs"
        |  done <<EOF
        |${d}PART_LAYOUT
        |EOF
        |  attach "${d}1"
        |  fsBlock=${d}(info block)
        |  case "${d}fsBlock" in 512|1024|2048|4096) ;; *) die "${eBlock}" ;; esac
        |  tableInput=${d}(partition_table_input) || exit 1
        |  run_table --no-act || die "${partLayoutFail}"
        |  printf '  %s\n' "${d}table"
        |  describe_partitions
        |  confirm "${partConfirm}"
        |  echo "${creatingTable}"
        |  run_table || die "${tableFail}"
        |  partNumber=0
        |  while IFS= read -r spec; do
        |    parse_partition "${d}spec"
        |    partNumber=${d}((partNumber + 1))
        |    section=${d}D/p${d}partNumber
        |    wait_partition "${d}section"
        |    printf '  p%s\n' "${d}partNumber"
        |    format_partition "${d}partFs" "${d}partLabel" "${d}section"
        |  done <<EOF
        |${d}PART_LAYOUT
        |EOF
        |  sync
        |  doneMessage="${partDone}"
        |}
        |
        |cmd_format() {
        |  if [ "${d}DRY_RUN" = 1 ]; then
        |    plannedTarget=${d}(preview_selector "${d}1") || exit 1
        |    if [ "${d}GPT" = 1 ]; then table=GPT; else table=MBR; fi
        |    preview_header
        |    printf '  %s (%s, %s)\n' "${d}plannedTarget" "${d}FS" "${d}table"
        |    if [ -n "${d}LABEL" ]; then printf '  --label %s\n' "${d}LABEL"; fi
        |    return
        |  fi
        |  format_tools "${d}FS"
        |  attach "${d}1"
        |  confirm "${formatConfirm}"
        |  mk_fs "${d}FS" "${d}LABEL"
        |  sync
        |  lbl=${d}{LABEL:+ ${d}LABEL}
        |  doneMessage="${formatted}"
        |}
        |
        |cmd_erase() {
        |  if [ "${d}DRY_RUN" = 1 ]; then
        |    plannedTarget=${d}(preview_selector "${d}1") || exit 1
        |    preview_header
        |    printf '  %s\n' "${d}plannedTarget"
        |    return
        |  fi
        |  attach "${d}1"
        |  confirm "${eraseConfirm}"
        |  dsize=${d}(info size)
        |  dd if=/dev/zero of="${d}D/disk" bs=1M count=1 conv=fsync,notrunc status=none || die "${eraseFail}"
        |  dd if=/dev/zero of="${d}D/disk" bs=1M count=1 seek=${d}(( dsize / 1048576 - 1 )) conv=fsync,notrunc status=none
        |  doneMessage="${erased}"
        |}
        |
        |# Windows のインストール用 ISO: FAT32 にして中身を写す。4GB を超える install.wim は分ける (UEFI で起動する)
        |cmd_make() {
        |  prepare_iso "${d}1"
        |  if [ "${d}DRY_RUN" = 1 ]; then preview_iso "${d}iso" "${d}2"; return; fi
        |  need 7z 7zip
        |  need mcopy mtools
        |  format_tools fat32
        |  attach "${d}2"
        |  size=${d}(fsize "${d}iso"); dsize=${d}(info size); isz=${d}(gb "${d}size"); dsz=${d}(gb "${d}dsize"); base=${d}(basename "${d}iso")
        |  [ "${d}size" -lt "${d}dsize" ] || die "${noFit}"
        |  tmp=${d}{Z2DISK_TMP:-${d}HOME/.cache/z2disk-make}
        |  mkdir -p "${d}tmp" || exit 1
        |  free=${d}(df -Pk "${d}tmp" | awk 'NR == 2 { print ${d}4 * 1024 }'); fsz=${d}(gb "${d}free")
        |  [ "${d}free" -gt ${d}(( size + 536870912 )) ] || die "${noSpace}"
        |  label=${d}(7z l "${d}iso" 2>/dev/null | sed -n 's/^Comment = //p;s/^Volume Label = //p' | head -1)
        |  confirm "${makeConfirm}"
        |  iso_stamp_matches || die "${checksumChanged}"
        |  rm -rf "${d}tmp/iso"; mkdir -p "${d}tmp/iso"
        |  echo "${unpacking}"
        |  unpackProgress=-bd; [ ! -t 2 ] || unpackProgress=-bsp2
        |  7z x -y "${d}unpackProgress" -o"${d}tmp/iso" "${d}iso" >/dev/null || { rm -rf "${d}tmp/iso"; die "${unpackFail}"; }
        |  iso_stamp_matches || { rm -rf "${d}tmp/iso"; die "${checksumChanged}"; }
        |  for w in "${d}tmp"/iso/sources/install.wim "${d}tmp"/iso/sources/INSTALL.WIM; do
        |    [ -f "${d}w" ] || continue
        |    if [ "${d}(fsize "${d}w")" -ge 4294967295 ]; then
        |      have wimlib-imagex || { rm -rf "${d}tmp/iso"; die "${wimNeed}"; }
        |      echo "${splitting}"
        |      wimlib-imagex split "${d}w" "${d}{w%.*}.swm" 3800 >/dev/null || { rm -rf "${d}tmp/iso"; die "${splitFail}"; }
        |      rm -f "${d}w"
        |    fi
        |  done
        |  big=${d}(find "${d}tmp/iso" -type f -size +4194303k | head -1); rel=${d}{big#${d}tmp/iso/}
        |  [ -z "${d}big" ] || { rm -rf "${d}tmp/iso"; die "${bigFile}"; }
        |  mk_fs fat32 "${d}{label:-BOOT}"
        |  echo "${copying}"
        |  MTOOLS_SKIP_CHECK=1 mcopy -s -Q -i "${d}D/p1" "${d}tmp"/iso/* ::/ || { rm -rf "${d}tmp/iso"; die "${copyFail}"; }
        |  rm -rf "${d}tmp/iso"
        |  sync
        |  [ -n "${d}(MTOOLS_SKIP_CHECK=1 mdir -b -i "${d}D/p1" ::/efi/boot 2>/dev/null)" ] || echo "⚠ ${noEfi}"
        |  doneMessage="${made}"; doneNotify="${makeDone}"
        |}
        |
        |cmd_list() {
        |  echo "${listUsb}"
        |  if [ -n "${d}(usb_lines)" ]; then usb_lines | sed 's/^/  /'; else echo "  ${none}"; fi
        |  any=0
        |  for i in "${d}RUN"/*/info; do
        |    [ -f "${d}i" ] || continue
        |    [ ${d}any = 0 ] && echo "${listAttached}"; any=1
        |    D=${d}(dirname "${d}i")
        |    printf '  %-6s' "${d}(basename "${d}D")"; describe
        |  done
        |}
        |
        |cmd_attach() {
        |  attach "${d}1"
        |  if [ -n "${d}VM_DIR" ]; then
        |    [ "${d}TEMP" = 1 ] || die "${alreadyAttached}"
        |    printf '%s\n' "${d}VM_DIR" > "${d}RUN/.vm.${d}NAME" || die "${mountFail}"
        |    TEMP=0
        |    printf '%s\n' "${d}D"
        |    return
        |  fi
        |  TEMP=0
        |  parts=${d}(ls "${d}D" | grep '^p[0-9]' | sed 's/^/, /' | tr -d '\n')
        |  echo "${showing}"
        |  echo "${detachHint}"
        |}
        |cmd_detach() {
        |  n=${d}1
        |  if [ -n "${d}VM_DIR" ]; then
        |    for reservation in "${d}RUN"/.vm.*; do
        |      [ -f "${d}reservation" ] || continue
        |      if [ "${d}(cat "${d}reservation")" = "${d}VM_DIR" ]; then n=${d}{reservation##*/.vm.}; break; fi
        |    done
        |    if [ -z "${d}n" ]; then
        |      [ -f "${d}VM_DIR/usb.attached" ] || return 0
        |      legacyPath=${d}(cat "${d}VM_DIR/usb.attached")
        |      case "${d}legacyPath" in "${d}RUN"/*) n=${d}{legacyPath##*/} ;; *) die "${notConnected}" ;; esac
        |      if [ ! -d "${d}RUN/${d}n" ]; then rm -f "${d}VM_DIR/usb.attached"; return; fi
        |    fi
        |  fi
        |  if [ -z "${d}n" ]; then
        |    c=${d}(ls -d "${d}RUN"/*/ 2>/dev/null | wc -l)
        |    [ "${d}c" = 1 ] || die "${needName}"
        |    n=${d}(basename "${d}(ls -d "${d}RUN"/*/)")
        |  fi
        |  case "${d}n" in usb[0-9]*|img[0-9]*) ;; *) die "${notConnected}" ;; esac
        |  case "${d}{n#???}" in *[!0-9]*) die "${notConnected}" ;; esac
        |  [ -d "${d}RUN/${d}n" ] || [ -f "${d}RUN/.vm.${d}n" ] || die "${notConnected}"
        |  NAME=${d}n
        |  lock_name "${d}n"
        |  require_unmounted
        |  if [ -f "${d}RUN/.vm.${d}n" ]; then
        |    [ -n "${d}VM_DIR" ] && [ "${d}(cat "${d}RUN/.vm.${d}n")" = "${d}VM_DIR" ] || die "${vmDiskBusy}"
        |  fi
        |  # 古い記録は予約へ移す。解除が失敗しても同じ VM が再試行できる。
        |  if [ -n "${d}VM_DIR" ] && [ -f "${d}VM_DIR/usb.attached" ]; then
        |    printf '%s\n' "${d}VM_DIR" > "${d}RUN/.vm.${d}n" || die "${detachFailed}"
        |    rm -f "${d}VM_DIR/usb.attached" || die "${detachFailed}"
        |  fi
        |  detach_name "${d}n" wait || exit 1
        |  echo "${detached}"
        |}
        |
        |mount_active() { findmnt -n --mountpoint "${d}1" >/dev/null 2>&1; }
        |need_mount_driver() {
        |  have "${d}1" && return
        |  if have pacman; then printf '  pacman -S %s\n' "${d}1" >&2; fi
        |  need "${d}1" "${d}1"
        |}
        |
        |cmd_mount() {
        |  need blkid util-linux
        |  need findmnt util-linux
        |  need setsid util-linux
        |  attach "${d}1"
        |  # 既存の attach は別の道具が使っている可能性がある。
        |  [ "${d}TEMP" = 1 ] || die "${alreadyAttached}"
        |  partition=${d}2
        |  if [ -z "${d}partition" ]; then
        |    set -- "${d}D"/p[0-9]*
        |    if [ "${d}#" -gt 1 ]; then
        |      for candidate do printf '  %s\n' "${d}{candidate##*/}" >&2; done
        |      die "${choosePartition}"
        |    fi
        |    if [ -f "${d}1" ]; then partition=${d}{1##*/}; else partition=disk; fi
        |  else
        |    case "${d}partition" in p[0-9]*) ;; *) die "${noPart}" ;; esac
        |    case "${d}{partition#p}" in *[!0-9]*) die "${noPart}" ;; esac
        |  fi
        |  volume=${d}D/${d}partition
        |  [ -f "${d}volume" ] || die "${noPart}"
        |  fstype=${d}(blkid -p -s TYPE -o value "${d}volume") || fstype='?'
        |  case "${d}fstype" in
        |    ext2|ext3|ext4) need_mount_driver fuse2fs; set -- fuse2fs -f "${d}volume" ;;
        |    ntfs) need_mount_driver ntfs-3g; set -- ntfs-3g -o no_detach,norecover "${d}volume" ;;
        |    *) die "${unknownFs}" ;;
        |  esac
        |  mp=${d}MOUNTS/${d}NAME
        |  state=${d}MOUNTS/.${d}NAME
        |  mkdir -p -m 700 "${d}MOUNTS" && mkdir -m 700 "${d}mp" || die "${mountFail}"
        |  mkdir -m 700 "${d}state" || { rmdir "${d}mp"; die "${mountFail}"; }
        |  exec 8>"${d}state/lifetime"
        |  flock -x 8 || {
        |    rm -f "${d}state/lifetime"
        |    rmdir "${d}state" "${d}mp"
        |    die "${mountFail}"
        |  }
        |  # 上側の処理が終わるまで、元の USB は外さない。子にはコマンド全体のロックを渡さない。
        |  TEMP=0
        |  # 子は自分のプロセスグループの番号 (= setsid 後の自分の pid) を pid に書く。間に合わないときにまとめて止める
        |  setsid sh -c '
        |    status=${d}1; shift
        |    echo ${d}${d} > "${d}status.pid"
        |    "${d}@"
        |    printf "%s\n" "${d}?" > "${d}status"
        |  ' sh "${d}state/status" "${d}@" "${d}mp" </dev/null >"${d}state/log" 2>&1 6>&- 7>&- &
        |  exec 8>&-
        |  # 遅い USB で NTFS を開くときなどに備えて 60 秒 (0.25 秒 × 240) 待つ。3 秒を過ぎたら待っていることを出す
        |  attempt=0
        |  while [ "${d}attempt" -lt 240 ]; do
        |    if mount_active "${d}mp" && [ -d "${d}mp/." ]; then echo "${mountDone}"; return; fi
        |    if [ -f "${d}state/status" ]; then
        |      cmd_unmount "${d}NAME" >/dev/null
        |      die "${mountFail}"
        |    fi
        |    [ "${d}attempt" != 12 ] || echo "${mountWaiting}"
        |    sleep 0.25
        |    attempt=${d}((attempt + 1))
        |  done
        |  # 間に合わなかった: 道具を止めて片付ける (後からマウントされて残るのを防ぐ)
        |  driverGroup=${d}(cat "${d}state/status.pid" 2>/dev/null)
        |  case "${d}driverGroup" in ''|*[!0-9]*) ;; *) kill -s TERM -- "-${d}driverGroup" 2>/dev/null ;; esac
        |  cmd_unmount "${d}NAME" >/dev/null
        |  die "${mountFail}"
        |}
        |
        |cmd_unmount() {
        |  need findmnt util-linux
        |  n=${d}1
        |  if [ -z "${d}n" ]; then
        |    set -- "${d}MOUNTS"/.usb[0-9]* "${d}MOUNTS"/.img[0-9]*
        |    for entry do
        |      [ -d "${d}entry" ] || continue
        |      [ -z "${d}n" ] || die "${needName}"
        |      n=${d}{entry##*/.}
        |    done
        |    [ -n "${d}n" ] || die "${noMounted}"
        |  fi
        |  case "${d}n" in */*|.*) die "${notMounted}" ;; esac
        |  state=${d}MOUNTS/.${d}n
        |  mp=${d}MOUNTS/${d}n
        |  [ -d "${d}state" ] || die "${notMounted}"
        |  lock_name "${d}n"
        |  case "${d}(pwd -P)" in "${d}mp"|"${d}mp"/*) die "${unmountFail}" ;; esac
        |  if mount_active "${d}mp"; then umount "${d}mp" || die "${unmountFail}"; fi
        |  flock -w 10 "${d}state/lifetime" true || die "${unmountFail}"
        |  if mount_active "${d}mp"; then umount "${d}mp" || die "${unmountFail}"; fi
        |  if mount_active "${d}RUN/${d}n"; then
        |    sync "${d}RUN/${d}n/disk" && detach_name "${d}n" wait || die "${unmountFail}"
        |  fi
        |  rmdir "${d}mp" 2>/dev/null
        |  status=${d}(cat "${d}state/status" 2>/dev/null)
        |  if [ "${d}status" != 0 ]; then cat "${d}state/log" >&2; fi
        |  rm -f "${d}state/lifetime" "${d}state/status" "${d}state/status.pid" "${d}state/log"
        |  rmdir "${d}state"
        |  echo "${detached}"
        |  [ "${d}status" = 0 ]
        |}
        |
        |cmd=${d}1; shift
        |a1=; a2=; na=0
        |while [ ${d}# -gt 0 ]; do
        |  case "${d}1" in
        |    --yes|-y) YES=1 ;;
        |    --dry-run) case "${d}cmd" in write|make|format|backup|clone|erase) DRY_RUN=1 ;; *) die "${unknownOpt}" ;; esac ;;
        |    # 読み比べ (1.1.90): write は --verify のときだけ。backup・clone はいつも照合する (省く指定は 1.1.90 で無くした)
        |    --verify) [ "${d}cmd" = write ] || die "${unknownOpt}"; VERIFY=1 ;;
        |    --sha256)
        |      case "${d}cmd" in write|make) ;; *) die "${unknownOpt}" ;; esac
        |      [ ${d}# -ge 2 ] && [ "${d}{#2}" = 64 ] || die "${checksumArgument}"
        |      case "${d}2" in *[!0123456789abcdefABCDEF]*) die "${checksumArgument}" ;; esac
        |      SHA256=${d}(printf '%s' "${d}2" | tr ABCDEF abcdef); shift ;;
        |    --persist) PERSIST=1 ;;
        |    --gpt) [ "${d}cmd" = format ] || die "${unknownOpt}"; GPT=1 ;;
        |    --part)
        |      [ "${d}cmd" = format ] || die "${unknownOpt}"
        |      [ ${d}# -ge 2 ] || die "${partUsage}"
        |      add_partition "${d}2"; shift ;;
        |    --label)
        |      [ ${d}# -ge 2 ] || die "${needLabel}"
        |      case "${d}2" in --dry-run|--sha256|--part) die "${needLabel}" ;; esac
        |      LABEL=${d}2; LABEL_GIVEN=1; shift ;;
        |    -*) die "${unknownOpt}" ;;
        |    *) na=${d}((na + 1)); case ${d}na in 1) a1=${d}1 ;; 2) a2=${d}1 ;; *) die "${tooMany}" ;; esac ;;
        |  esac
        |  shift
        |done
        |case "${d}cmd" in backup|clone) VERIFY=1 ;; esac
        |# 同じディスクの操作は lock_source で 1 つにする (別のディスクの操作は並んで動ける)
        |[ "${d}DRY_RUN" = 1 ] || mkdir -p "${d}RUN" 2>/dev/null
        |case "${d}cmd" in
        |  list) cmd_list ;;
        |  write)  [ -n "${d}a1" ] || die "${usage}"; cmd_write "${d}a1" "${d}a2" ;;
        |  make)   [ -n "${d}a1" ] || die "${usage}"; cmd_make "${d}a1" "${d}a2" ;;
        |  verify) [ -n "${d}a1" ] || die "${usage}"; attach "${d}a2"; cmd_verify "${d}a1" ;;
        |  backup) [ -n "${d}a1" ] || die "${copyUsage}"; cmd_backup "${d}a1" "${d}a2" ;;
        |  clone)  [ -n "${d}a1" ] && [ -n "${d}a2" ] || die "${copyUsage}"; cmd_clone "${d}a1" "${d}a2" ;;
        |  format)
        |    if [ "${d}PART_COUNT" -gt 0 ]; then
        |      [ "${d}LABEL_GIVEN" = 0 ] && [ "${d}na" -le 1 ] || die "${partMix}"
        |      case "${d}a1" in fat32|exfat|ntfs|ext4|btrfs|xfs|f2fs|swap) die "${partMix}" ;; esac
        |      format_layout "${d}a1"
        |    else
        |      case "${d}a1" in
        |        fat32|exfat|ntfs|ext4|btrfs|xfs|f2fs) FS=${d}a1; a1=${d}a2 ;;
        |        *) [ "${d}na" -lt 2 ] || die "${fsBad}" ;;
        |      esac
        |      cmd_format "${d}a1"
        |    fi ;;
        |  erase)  cmd_erase "${d}a1" ;;
        |  attach) cmd_attach "${d}a1" ;;
        |  detach) cmd_detach "${d}a1" ;;
        |  mount) cmd_mount "${d}a1" "${d}a2" ;;
        |  unmount) [ "${d}na" -le 1 ] || die "${tooMany}"; cmd_unmount "${d}a1" ;;
        |  *) die "${unknownCmd}" ;;
        |esac
        |cmdResult=${d}?
        |[ "${d}cmdResult" = 0 ] || exit "${d}cmdResult"
        |release_temporary wait || exit 1
        |if [ -n "${d}doneMessage" ]; then echo "${d}doneMessage"; fi
        |if [ -n "${d}doneNotify" ]; then notify "${d}doneNotify"; fi
        |exit 0
    """.trimMargin() + "\n"
}

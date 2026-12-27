package com.zerotoship.z2term.proot.lang

import com.zerotoship.z2term.proot.ASK_TRIES
import com.zerotoship.z2term.proot.CliLanguage
import com.zerotoship.z2term.proot.GuiScriptStrings
import com.zerotoship.z2term.proot.SshdScriptStrings
import com.zerotoship.z2term.proot.Z2ApiMsg
import com.zerotoship.z2term.proot.rssNotificationAction

/**
 * Русский (`ru`) の、**端末に出る文言**。
 *
 * 英語と日本語は文言を使う場所に書いてあり、ここには持たない。ここにあるのは
 * その言語の訳だけで、**無い文言は英語で出る**（壊れはしない）。
 * 書き方と、訳の埋まり具合の確かめ方は [CliLanguage] を参照。
 *
 * 用語: вкладка (タブ) / нажать (タップ) / нажать и удерживать (長押し) / смахнуть・свайп (フリック) / файл / папка /
 * Настройки (設定) / буфер обмена / макрос / плитка (タイル) / боковая панель (エッジパネル) /
 * фоновый сервер (常駐サーバー)。呼びかけは вы (小文字)。
 * ⚠ **引用符は «» を使う** — シェルスクリプトの中に入るので、' だと引用符とぶつかる。
 */
internal object CliRu : CliLanguage {

    override val code: String = "ru"

    // --- z2-* の文言 (メッセージ集 Z2ApiMsg を上書きしたもの。下の ApiMsgRu) ---

    override fun apiMsg(d: String): Z2ApiMsg = ApiMsgRu(d)

    // --- GUI (z2gui) / sshd が echo する文言 ---

    override fun gui(): GuiScriptStrings = GuiScriptStrings(
            installing = "📦 Установка набора GUI",
            cleanInstalling = "🧹 Чистая переустановка набора GUI",
            noPackageManager = "❌ Не найден поддерживаемый менеджер пакетов (apk/apt-get/pacman).",
            invalidGeometry = "❌ Неверное разрешение",
            noXvnc = "❌ Нет Xvnc/Xtigervnc (tigervnc не установлен)",
            alreadyRunning = "✅ GUI уже запущен",
            startingXvnc = "▶ Запуск",
            xvncFailed = "❌ Не удалось запустить Xvnc. Журнал:",
            ready = "✅ GUI готов. Подключитесь из вкладки GUI в z2term.",
            running = "✅ GUI работает",
            stopped = "⏹ GUI остановлен",
            stoppedMsg = "⏹ Остановлено",
            usage = "Использование: z2gui [start [WxH] [clean] | stop | status | install | clean | check]",
            installFailed = "❌ Не удалось установить набор GUI (Xvnc / openbox / D-Bus).",
            installFailedHint = "   Проверьте сеть. Для починки можно выполнить в терминале z2gui clean.",
            audioInstalling = "🔊 Звук GUI: установка PulseAudio",
            audioNoPulse = "⚠️ Звук GUI: нет pulseaudio, продолжаем без звука",
            audioNoPactl = "⚠️ Звук GUI: нет pactl, продолжаем без звука",
            audioStartFailed = "⚠️ Звук GUI: PulseAudio не запустился",
            audioReady = "🔊 Звук GUI: z2sink.monitor →",
            menuApps = "Приложения",
            menuWindows = "Окна",
            menuDesktops = "Виртуальные рабочие столы",
            menuPreviousDesktop = "Предыдущий рабочий стол",
            menuNextDesktop = "Следующий рабочий стол",
            menuReload = "Перезагрузить меню"
        )

    override fun sshd(): SshdScriptStrings = SshdScriptStrings(
            invalidPort = "❌ Неверный номер порта",
            configOk = "настройка sshd(dropbear) в порядке",
            installingDropbear = "📦 dropbear не установлен — установка…",
            dropbearInstallFailed = "❌ Не удалось установить dropbear. Проверьте сеть и имена пакетов.",
            privilegedPortWarn = "⚠️ Привилегированный порт; proot (без root), скорее всего, не сможет его занять (выберите 1024+).",
            lanExposeWarn = "⚠️ Режим с доступом из LAN/WAN: вход только по ключу, используйте надёжный ключ.",
            noAuthorizedKeys = "⛔ ~/.ssh/authorized_keys пуст. Запуск с доступом из LAN отменён.",
            noAuthorizedKeysHint = "   Зарегистрируйте свой открытый ключ в ~/.ssh/authorized_keys и попробуйте снова.",
            loopbackBind = "🔒 только loopback. Чтобы открыть доступ из LAN, передайте --lan или задайте Z2_SSHD_LAN=1.",
            foregroundStart = "▶ dropbear на переднем плане (Ctrl-C — остановить)",
            listeningLan = "✅ dropbear слушает (root, вход только по ключу)",
            listeningLoopback = "✅ dropbear слушает (root, вход только по ключу, loopback)",
            startupFailed = "❌ Не удалось запустить dropbear. Журнал:",
            deviceIp = "ip-устройства",
            authKeysHint = "ℹ ~/.ssh/authorized_keys пуст. Чтобы подключиться, зарегистрируйте открытый ключ клиента.",
            authKeysExample = "   например, cat /tmp/id_ed25519.pub >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys"
        )

    // --- 声で操作の言葉の表 (voice.sh の bundled_words。下の VOICE_WORDS) ---

    override val voiceWords: String = VOICE_WORDS

    // --- スクリプトの中の文言 (t("名前", en = …, ja = …) の名前で引く) ---

    override val texts: Map<String, String> by lazy {
        mapOf(
            "keyring.usage" to "использование: z2-pacman-keyring   один раз готовит связку ключей pacman (Arch; иначе или если уже готово — ничего не делает)",
            "keyring.msgStart" to "🔑 Подготовка связки ключей pacman (только в первый раз, без сети). Это займёт немного времени…",
            "keyring.msgOk" to "✅ Связка ключей готова. Теперь можно устанавливать пакеты.",
            "keyring.msgInitFail" to "❌ pacman-key --init не удался. Будет повторено при следующем открытии этой вкладки.",
            "keyring.msgNoKeyrings" to "❌ В /usr/share/pacman/keyrings не найдено встроенных связок ключей.",
            "keyring.msgPopulateFail" to "❌ pacman-key --populate не удался. Будет повторено при следующем открытии этой вкладки.",
            "action.description" to "Именованные макросы действий Android. Включите z2term Android actions командой z2-key permission.\nsave проверяет и заменяет описание; screen=current записывает экран.\nrun ждёт завершения; start возвращает ID выполнения. Прерывание run останавливает это выполнение.\nОдно выполнение за раз, 64 исходные инструкции, 0–300 секунд (0 = без ограничения). Уведомление и stop отменяют оставшиеся шаги.\nКоординаты по умолчанию относятся к приложению на переднем плане и требуют того же размера и ориентации экрана. Ручные жесты: до 3 секунд; записанные касания: до 30 секунд.\nИз жеста панели используйте start; в макросе оболочки или команде z2-when — run.\nХранятся в /root/.z2term/actions/NAME.actions (общая домашняя папка). z2-macro actions — псевдоним.",
            "action.conditionHelp" to "В условиях также можно использовать ui СЕЛЕКТОР (элемент есть на экране), color X,Y=ИМЯ|#RRGGBB (точка экрана в px; нужен screen=) и command SHELL (код выхода 0; остаток читается как shell, поэтому этот член последний).\n| означает ИЛИ и связывает слабее запятой (И). wait-until МС УСЛОВИЕ / wait-while МС УСЛОВИЕ проверяют каждые 250 мс; 0 ждёт до собственного лимита макроса. Истечение времени завершает запуск с ошибкой.\nЭкранные члены читают целевое приложение (или переднее) без разрешений для отдельных приложений.",
            "action.watchHelp" to "watch УСЛОВИЕ call ИМЯ проверяет условие каждые 300 мс до конца своего блока (на верхнем уровне — всего макроса). Когда оно выполняется, запускается ИМЯ, затем макрос продолжается; ожидающий шаг прерывается и отправляется заново, остальные шаги сначала завершаются. В условиях watch нельзя использовать command.\nrun-output SHELL запускает команду, а затем выполняет напечатанные ею шаги (после проверки; без заголовков, call, run-output и watch). Ненулевой код выхода завершает запуск с ошибкой.",
            "action.humanHelp" to "human=1..20 (on — 5, off или 0 — нет; больше — сильнее) делает касания, свайпы, перетаскивания и ожидания менее механическими: небольшие смещения, изогнутые свайпы с плавным началом и концом и немного разное время. Кнопка ~ на панели остановки переключает режим во время работы.",
            "action.loopHelp" to "repeat until УСЛОВИЕ ... end (или repeat N until УСЛОВИЕ) проверяет условие перед каждым проходом и выходит, когда оно выполнено; break сразу выходит из самого внутреннего repeat.\ntext~=ЧАСТЬ / desc~=ЧАСТЬ совпадают, если текст или описание содержат ЧАСТЬ (click, wait-ui и условия ui).",
            "action.inputHelp" to "tap ui СЕЛЕКТОР нажимает пальцем в центр элемента (для экранов, где click не работает); поля ввода ищутся по подсказке.\ntype ТЕКСТ заменяет содержимое поля с фокусом (пусто — очистить); enter нажимает клавишу ввода. Поля паролей не принимаются. version=2.",
            "action.tryHelp" to "try ... else ... end: если шаг внутри не удался (элемент не найден, истекло время wait-ui/wait-until, оболочка вернула не 0, ошибка в вызванном макросе), остальное пропускается и выполняются шаги else; без else выполнение продолжается после end. Остановка, пауза, лимит времени, лимит команд, а также заблокированный или повёрнутый экран не перехватываются. version=2.",
            "action.argsHelp" to "call ИМЯ ЗНАЧЕНИЕ ... передаёт до 9 значений (без пробелов). В вызванном макросе \$1–\$9 и \$# (число) заменяются вне частей оболочки; шаги оболочки получают значения как собственные \$1 .... Каждый вызов проверяется со своими значениями до запуска. z2-action run ИМЯ ЗНАЧЕНИЕ ... передаёт значения первому макросу.",
            "action.varHelp" to "set ИМЯ ЗНАЧЕНИЕ / add ИМЯ ЧИСЛО задают или увеличивают переменную (буквы, цифры, _; до 32). Переменные в каждом запуске начинаются пустыми (незаданная = 0) и общие с вызванными макросами. Условия: var ИМЯ=ЗНАЧЕНИЕ, var ИМЯ<ЧИСЛО, var ИМЯ>ЧИСЛО (>= <= !=). Шаги оболочки видят их как \$Z2_VAR_ИМЯ.",
            "action.varUseHelp" to "\$ИМЯ подставляет текущее значение переменной вместо числа: координаты и время в tap, long-press, swipe, double-tap, pinch-in/pinch-out, swipe-two, drag и scroll, wait МС, repeat \$ИМЯ (0..10000), add ИМЯ \$ДРУГАЯ и var ИМЯ<\$ДРУГАЯ. Значение читается, когда шаг выполняется; незаданное имя или значение, которое не является числом, приводит к ошибке в этот момент. type-var ИМЯ вводит значение переменной в поле с фокусом. В тексте type, значениях set, селекторах и тексте оболочки \$ остаётся как есть.",
            "action.calcHelp" to "calc ИМЯ = ВЫРАЖЕНИЕ считает с + - * /, скобками, числами (и дробными) и \$ИМЯ и кладёт результат в переменную ИМЯ. Умножение и деление выполняются раньше сложения и вычитания. Счёт точный десятичный (0.1 + 0.2 даёт 0.3); деление и результат округляются до 6 знаков после запятой. Деление на 0, незаданная переменная или значение, которое не является числом, приводят к ошибке шага. Справа в условии var тоже можно писать выражение: if var foo>\$bar - 40 (при = только выражение с \$ИМЯ или начинающееся с calc; остальное сравнивается как текст). Для большего (sin, случайные числа…) используйте run-output.",
            "action.readColorsHelp" to "read-colors ИМЯ X,Y ... читает до 32 точек (px; нужен screen=) с одного снимка и кладёт их в переменную ИМЯ как RRGGBB через пробел, в записанном порядке. Условия цвета делают снимок на каждый терм (около секунды каждый), поэтому для многих точек используйте это. Шаги оболочки читают её как \$Z2_VAR_ИМЯ.",
            "action.controlHelp" to "version=2 добавляет repeat N|forever ... end, if УСЛОВИЕ ... else ... end и call ИМЯ.\nУсловия используют ключи z2-state или foreground=ПАКЕТ; запятая означает И, ! отрицает член.\nНедоступное состояние условия приводит к ошибке выполнения. Вызовы проверяются и фиксируются до выполнения.\n64 исходные инструкции на описание; 10000 выполненных инструкций на выполнение. Действуют тайм-ауты корня и дочерних макросов.",
            "action.pauseHelp" to "pause [RUN_ID] ставит выполнение на паузу; текущий шаг будет повторён с начала. Опускание шторки уведомлений тоже ставит на паузу.\nresume [RUN_ID] продолжает, когда экран, отличный от z2term, устойчиво стоит на переднем плане (до 5 секунд; иначе остаётся на паузе). Отвечает после этого: state running и код выхода 0 либо paused и ненулевой код. Ограничение времени на паузе не идёт.",
            "action.uiHelp" to "version=2 также поддерживает click СЕЛЕКТОР, long-click СЕЛЕКТОР и wait-ui МС СЕЛЕКТОР.\nСелекторы: text=Продолжить, desc=Другие параметры, id=org.example.app:id/next. Точное совпадение; кавычки вокруг пробелов не нужны.\nСначала задайте target или launch. wait-ui ищет каждые 250ms в течение 1–30000ms; несколько совпадений — ошибка.\nДействия отправляются один раз; для следующего экрана используйте wait-ui. Поля ввода и паролей исключаются.\ninspect ПАКЕТ возвращает в JSON видимые тексты, описания и ID целевого приложения в фокусе.",
            "dev.grant" to "z2-dev: нужно разрешение, которое может выдать только adb, один раз (оно сохраняется при обновлениях). Подключите adb с ПК или через z2adb connect и выполните:",
            "dev.restart" to "Перезагрузите телефон, чтобы изменение вступило в силу.",
            "dev.unsupported" to "z2-dev: нужен Android 12 или новее.",
            "dev.help" to """
        z2-dev - переключатели из параметров разработчика Android (нужно разовое разрешение; запустите любой, чтобы увидеть, как его выдать).

          z2-dev awake on | off       не выключать экран во время зарядки
          z2-dev anim 0 | 0.5 | 1     скорость анимации (0 = нет, 1 = обычная, до 10 = медленная)
          z2-dev childlimit on | off  ограничение Android на дочерние процессы; off не даёт останавливать программы (Android 12+, перезагрузка)
          z2-dev freeform on | off    окна произвольной формы (перезагрузка)
          z2-dev status               текущее состояние в JSON

        Отладка по Wi-Fi и USB: z2adb wifi on | off, z2adb usb on | off
    """.trimIndent(),
            "adb.mNoPm" to "z2adb: не найден поддерживаемый менеджер пакетов (apk/apt-get/pacman).",
            "adb.mInstalling" to "z2adb: установка клиента adb (${d}ADB_PKG) через ${d}PM ...",
            "adb.mInstallFail" to "z2adb: не удалось установить adb. Установите его вручную и попробуйте снова.",
            "adb.mHaveAdb" to "z2adb: adb уже установлен.",
            "adb.mNeedWireless" to "z2adb: если сопряжение не удаётся, включите Настройки > Для разработчиков > Отладка по Wi-Fi (Android 11+).",
            "adb.mPairPort" to "Порт сопряжения (Подключить устройство с помощью кода): ",
            "adb.mConnPort" to "Порт подключения (показан в разделе «Отладка по Wi-Fi»): ",
            "adb.mWifiOn" to "z2adb: отладка по Wi-Fi включена. Порт каждый раз меняется; он указан в разделе «Настройки > Для разработчиков > Отладка по Wi-Fi».",
            "adb.mWifiOff" to "z2adb: отладка по Wi-Fi выключена.",
            "adb.mUsbOn" to "z2adb: отладка по USB включена.",
            "adb.mUsbOff" to "z2adb: отладка по USB выключена.",
            "adb.mWifiReverted" to "z2adb: Android отменил изменение. Подключитесь к Wi-Fi и, если Android спросит, разрешить ли отладку в этой сети, разрешите и повторите попытку.",
            "adb.mWifiGrant" to "z2adb: нужно разрешение, которое может выдать только adb, один раз (оно сохраняется при обновлениях). Подключите adb с ПК или через z2adb connect и выполните:",
            "adb.mWifiDeveloper" to "z2adb: параметры разработчика выключены. Сначала включите их в настройках Android.",
            "adb.mWifiUnsupported" to "z2adb: для отладки по Wi-Fi нужен Android 11 или новее.",
            "adb.usageText" to """
        z2adb - подключается к adb этого устройства через отладку по Wi-Fi (self-adb, без ПК).

        Требуется: включите Настройки > Для разработчиков > Отладка по Wi-Fi (Android 11+).

          z2adb setup                устанавливает клиент adb (apk/apt-get/pacman, определяется сам)
          z2adb pair  <port> [code]  сопряжение (порт сопряжения + 6-значный код из настроек)
          z2adb connect <port>       подключение (порт из раздела «Отладка по Wi-Fi»)
          z2adb status               показывает "adb devices -l"
          z2adb wifi on | off        включить / выключить отладку по Wi-Fi (нужно разовое разрешение; запустите, чтобы увидеть, как его выдать)
          z2adb usb on | off         включить / выключить отладку по USB (то же разрешение)
          z2adb <что угодно ещё>     передаётся прямо в adb (shell, logcat, install, ...)

        Хост по умолчанию — 127.0.0.1; чтобы сменить, передайте host:port (или задайте Z2ADB_HOST).
        Пример:  z2adb pair 37115 123456  ->  z2adb connect 40123  ->  z2adb shell
    """.trimIndent(),
            "audio.description" to "Воспроизводит на Android звук локальной команды Linux, не открывая GUI.\ninstall: устанавливает PulseAudio в текущую систему Linux (скачивает пакеты).\nrun КОМАНДА [АРГ...]: подключает звук, выполняет команду, затем останавливает её звуковой сервер.\nЧтобы включить звук для нескольких команд, запустите оболочку. Файлы настроек не перезаписываются.\nНужны вкладка локального терминала и проигрыватель, совместимый с PulseAudio. SSH не поддерживается.",
            "audio.missing" to "Нет звуковых инструментов. Выполните: z2-audio install",
            "audio.failed" to "Не удалось подключить звук; команда не запущена.",
            "conn.help" to "z2-conn list                       … подключения (индекс / id / вид / имя / адрес / входы, TSV)\nz2-conn open <подключение> [вход] … открывает; без входа — первый (ssh / serial / files)\n    ssh       SSH в новой вкладке (печатает id вкладки, его можно передать в z2-session send)\n    sftp      экран файлов\n    сервис  FTP / SMB / WebDAV, добавленные к подключению, открывают экран файлов, VNC / RDP — вкладку экрана\n              (по имени, номеру или виду, напр. z2-conn open дом vnc)\nz2-conn add ssh <имя> пользователь@хост[:порт] [--password-stdin | --key ФАЙЛ_КЛЮЧА [--passphrase-stdin]] [--init КОМАНДА]\nz2-conn add webdav <имя> URL [--user ПОЛЬЗОВАТЕЛЬ] [--password-stdin]\nz2-conn add smb <имя> host[:port][/ресурс] [--user ПОЛЬЗОВАТЕЛЬ] [--password-stdin] [--domain ДОМЕН]\nz2-conn add serial <имя> [--baud N]     … USB; устройство запоминается при первом подключении\nz2-conn add serial-tcp <имя> host:port\nz2-conn remove <подключение>       … удаляет из списка (без подтверждения)\n\n<подключение> — индекс из list, id или имя.\nПароли никогда не пишутся в командной строке: --password-stdin читает одну строку со стандартного ввода\n(в терминале спрашивается без эха). С обеими опциями -stdin сначала идёт строка пароля.\nПроброс портов, промежуточные хосты и сервисы добавляются в приложении (📜 -> Подключения -> Изменить).\ne.g. z2-conn add ssh дом me@192.168.0.10 --key ~/.ssh/id_ed25519\n     z2-when wifi:connect run 'z2-conn open дом'",
            "conn.usage" to "использование: z2-conn list | open <подключение> [вход] | add <вид> <имя> [адрес] [опции] | remove <подключение>",
            "conn.none" to "z2-conn: подключений ещё нет (добавьте через 'z2-conn add' или в приложении: 📜 -> Подключения).",
            "conn.noSecretArg" to "z2-conn: секреты не принимаются в командной строке; используйте --password-stdin / --passphrase-stdin / --key ФАЙЛ",
            "conn.cannotRead" to "z2-conn: не удаётся прочитать файл ключа:",
            "conn.emptySecret" to "z2-conn: со стандартного ввода ничего не прочитано для",
            "conn.askPassword" to "Пароль",
            "conn.askPassphrase" to "Парольная фраза ключа",
            "vm.help" to "Запускает виртуальную машину на телефоне (QEMU). Её экран открывается во вкладке z2-vnc.\nz2-vm new NAME [--iso ISO] [--disk 32G|none] [--mem 1G] [--cpus 4] [--arch aarch64|x86_64] [--bios] [--target-usb [N]]\nz2-vm start NAME [--no-iso] [--no-screen]   запустить и открыть экран (сообщает, используется KVM или медленная эмуляция)\nz2-vm stop NAME [--force]                   нажать кнопку питания (--force сразу отключает питание)\nz2-vm list                                  виртуальные машины и работают ли они\nz2-vm console NAME                          подключиться к последовательной консоли (Ctrl+] — выход)\nz2-vm screen NAME                           снова открыть экран\nz2-vm check                                 может ли это устройство использовать KVM\nФайлы лежат в ~/vms/ИМЯ/ (vm.conf, disk.qcow2, переменные UEFI, serial.log).\nKVM ускоряет только гостей aarch64 (тот же тип процессора, что у телефона); x86_64 всегда идёт через медленную эмуляцию.\nQEMU берётся из пакетов системы Linux (Arch: pacman -S qemu-system-aarch64 qemu-img edk2-aarch64).\n--target-usb [N] делает флешку, подключённую к телефону, диском ВМ, чтобы установить на неё систему (z2-disk, движок z2k). Потом z2-vm start NAME --no-iso загружается с неё.",
            "vm.usbAttached" to "Флешка стала диском виртуальной машины: ${d}upath (z2-vm stop вернёт её в Android)",
            "vm.usbFail" to "Не удалось подсоединить флешку (z2-disk attach)",
            "vm.usbStopPending" to "Виртуальная машина ещё останавливается. Повторите z2-vm stop, чтобы завершить остановку.",
            "vm.badName" to "имя — до 40 латинских букв, цифр, . _ - и не начинается с .: ${d}1",
            "vm.noVm" to "нет виртуальной машины с именем ${d}1 (z2-vm list)",
            "vm.kvmArch" to "KVM не проверяется на этом процессоре (${d}(uname -m))",
            "vm.kvmNoDev" to "/dev/kvm нет (у устройства или системы нет KVM, либо нужен root)",
            "vm.kvmNoPerm" to "/dev/kvm есть, но открыть его нельзя (нужен root)",
            "vm.chkKvmOk" to "KVM: доступен (гости aarch64 работают быстро)",
            "vm.chkKvmNo" to "KVM: недоступен",
            "vm.chkTcg" to "     виртуальные машины работают в медленной эмуляции (TCG)",
            "vm.found" to "есть",
            "vm.missing" to "нет",
            "vm.freeMem" to "Свободная память",
            "vm.exists" to "${d}name уже существует (${d}d)",
            "vm.unknownOpt" to "неизвестный параметр: ${d}1",
            "vm.isoNotFound" to "ISO не найден",
            "vm.archGuess" to "по имени ISO не понять тип процессора; используется aarch64 (если неверно: --arch x86_64)",
            "vm.archBad" to "--arch должен быть aarch64 или x86_64",
            "vm.biosArm" to "aarch64 поддерживает только UEFI (--bios — для x86_64)",
            "vm.memBad" to "--mem принимает размер вроде 1G или 768M",
            "vm.cpusBad" to "--cpus принимает число",
            "vm.noTool" to "${d}1 не найден; установите его из пакетов вашей системы Linux",
            "vm.diskFail" to "не удалось создать диск",
            "vm.noUefi" to "нет прошивки UEFI для ${d}ARCH (Arch: edk2-aarch64 / edk2-ovmf, Debian/Ubuntu: qemu-efi-aarch64 / ovmf)",
            "vm.created" to "Создана",
            "vm.memory" to "память",
            "vm.disk" to "диск",
            "vm.startHint" to "Запуск: z2-vm start ${d}name",
            "vm.confHeader" to "# Настройки z2-vm (можно править; действуют со следующего запуска)",
            "vm.noPort" to "порт экрана неизвестен",
            "vm.screen" to "Экран",
            "vm.running" to "${d}NAME уже работает",
            "vm.howKvm" to "KVM (быстро)",
            "vm.howTcg" to "TCG (медленная эмуляция; KVM: ${d}(kvm_state))",
            "vm.howX86" to "TCG (x86_64 всегда идёт через медленную эмуляцию)",
            "vm.memWarn" to "⚠ память ${d}MEM велика для свободной памяти (${d}av МБ); Android может остановить z2term",
            "vm.isoMissing" to "ISO не найден: ${d}ISO (исправьте ISO в vm.conf или используйте --no-iso)",
            "vm.startFail" to "не удалось запустить",
            "vm.noDisplay" to "нет свободного номера экрана",
            "vm.started" to "${d}NAME запущена",
            "vm.console" to "Консоль",
            "vm.stopWord" to "Остановить",
            "vm.blackNote" to "Экран остаётся чёрным, пока гостевая система на нём не рисует (некоторые выводят загрузку только в последовательную консоль). Ход: z2-vm console ${d}NAME",
            "vm.isStopped" to "${d}NAME остановлена",
            "vm.powerdown" to "Нажата кнопка питания ${d}NAME; ждём остановки до 60 секунд",
            "vm.noResp" to "Не останавливается, поэтому питание отключается (гостевая система не реагирует на кнопку питания)",
            "vm.stopped" to "${d}NAME остановлена",
            "vm.none" to "Виртуальных машин пока нет (z2-vm new ИМЯ)",
            "vm.stRun" to "работает",
            "vm.stStop" to "остановлена",
            "vm.notRunning" to "${d}NAME остановлена (z2-vm start ${d}NAME)",
            "vm.noSocat" to "socat не найден; установите его из пакетов вашей системы Linux. Только вывод: tail -f ${d}d/serial.log",
            "vm.consoleNote" to "Последовательная консоль. Выход — Ctrl+]",
            "vm.deleteHelp" to "z2-vm delete NAME [--yes]   удалить остановленную виртуальную машину и файлы в её каталоге",
            "vm.deleteBlocked" to "Перед удалением остановите ${d}NAME и освободите её USB-накопитель, если он подключён (z2-vm stop ${d}NAME).",
            "vm.deleteLink" to "Виртуальную машину нельзя удалить через символическую ссылку.",
            "vm.deleteMounted" to "Перед удалением размонтируйте файловую систему в каталоге виртуальной машины (${d}mountedPath).",
            "vm.deleteConfirm" to "Виртуальная машина ${d}NAME и все файлы в этом каталоге будут удалены безвозвратно.",
            "vm.deletePrompt" to "Для подтверждения введите ${d}NAME.",
            "vm.deleteNoTerminal" to "Для подтверждения нужен терминал. Укажите --yes, чтобы подтвердить удаление без запроса.",
            "vm.deleteCancelled" to "Удаление отменено.",
            "vm.deleteFailed" to "Не удалось удалить каталог виртуальной машины: ${d}d",
            "vm.deleteIncomplete" to "Не удалось завершить удаление ${d}NAME. Оставшиеся файлы находятся в ${d}staging.",
            "vm.deleted" to "${d}NAME удалена.",
            "vm.stopFirst" to "Сначала остановите ${d}NAME (z2-vm stop ${d}NAME).",
            "vm.cloneCopying" to "Копирование диска (большой диск копируется долго)...",
            "vm.cloned" to "${d}new создана как копия ${d}NAME.",
            "vm.noForwardsNote" to "Перенаправление портов не скопировано. Задайте его: z2-vm set ${d}new --forward ХОСТ:ГОСТЬ.",
            "vm.noUsbNote" to "Настройка USB-накопителя (--target-usb) не скопирована.",
            "vm.templateHelp" to "z2-vm clone NAME NEW          полностью скопировать остановленную ВМ (перенаправление портов и USB-накопитель не копируются)\nz2-vm template create NAME TEMPLATE | list | delete TEMPLATE [--yes]\nz2-vm new NEW --from TEMPLATE [--mem SIZE] [--cpus N] [--iso ISO]   создать ВМ, диск которой хранит только изменения относительно шаблона\nШаблон — это замороженная копия диска ВМ в ~/vms/.templates/. Исходной ВМ можно пользоваться дальше.",
            "vm.templateNoDisk" to "У ${d}NAME нет внутреннего диска, поэтому её нельзя сделать шаблоном.",
            "vm.templateExists" to "Шаблон ${d}tname уже существует.",
            "vm.noTemplate" to "Шаблона ${d}1 нет (z2-vm template list).",
            "vm.templateCopying" to "Копирование диска в шаблон...",
            "vm.templateDone" to "Шаблон ${d}tname создан. Создавайте из него ВМ командой z2-vm new ИМЯ --from ${d}tname.",
            "vm.templateInUse" to "Ещё есть ВМ, созданные из шаблона ${d}tname: ${d}users. Сначала удалите их.",
            "vm.templateDeleteConfirm" to "Будут безвозвратно удалены шаблон ${d}tname и файлы в этой папке:",
            "vm.templateDeleted" to "Шаблон ${d}tname удалён.",
            "vm.noTemplates" to "Шаблонов нет.",
            "vm.fromConflict" to "--from нельзя сочетать с --disk, --arch, --bios или --target-usb.",
            "vm.watchHelp" to "z2-vm set NAME --watch temp:C:ACTION | battery:PERCENT:ACTION | mem:MB:ACTION ... | --no-watch\nСледить за телефоном, пока работает ВМ (по умолчанию выключено). ACTION: notify (только уведомить), pause (приостановить и уведомить), suspend (сохранить, остановить и уведомить), stop (выключить и уведомить).\nmem — свободная память телефона. Аккумулятор проверяется только без зарядки. Каждое правило срабатывает один раз и снова — после остывания на 2 градуса, восстановления заряда или освобождения ещё 100 МБ.\nz2-vm pause NAME / z2-vm resume NAME   приостановить и продолжить вручную",
            "vm.watchBad" to "Неверное правило наблюдения: ${d}1 (например temp:45:pause, battery:20:notify или mem:500:suspend; действия: notify, pause, suspend, stop).",
            "vm.watchDuplicate" to "Одно и то же наблюдение указано дважды: ${d}1",
            "vm.watchTitle" to "Виртуальная машина ${d}NAME",
            "vm.watchHot" to "Температура телефона ${d}temp °C (порог: ${d}value °C).",
            "vm.watchLow" to "Заряд аккумулятора ${d}level% (порог: ${d}value%).",
            "vm.watchPaused" to "${d}NAME приостановлена. Нажмите «Продолжить» или выполните z2-vm resume ${d}NAME.",
            "vm.watchPauseFail" to "Не удалось приостановить ${d}NAME (нужен socat или python3).",
            "vm.watchStopping" to "Выключение ${d}NAME.",
            "vm.resumeLabel" to "Продолжить",
            "vm.pausedNow" to "${d}NAME приостановлена (продолжить: z2-vm resume ${d}NAME).",
            "vm.resumedNow" to "${d}NAME продолжает работу.",
            "vm.stPaused" to "приостановлена",
            "vm.watchWord" to "наблюдение",
            "vm.monitorFail" to "Нет связи с монитором ${d}NAME (нужен socat или python3).",
            "vm.suspendHelp" to "z2-vm suspend NAME   сохранить состояние (вместе с памятью) в файл и остановить; z2-vm start продолжит с него (z2-vm start NAME --fresh [--yes] начнёт заново)",
            "vm.suspending" to "Сохранение состояния ${d}NAME...",
            "vm.suspended" to "${d}NAME сохранена и остановлена (${d}size). z2-vm start ${d}NAME продолжит отсюда.",
            "vm.suspendFail" to "Не удалось сохранить состояние ${d}NAME; она продолжает работать.",
            "vm.suspendShare" to "${d}NAME нельзя сохранить, пока внутри подключена общая папка. Отключите её в ВМ (sudo umount /mnt/ИМЯ) и повторите попытку. ВМ продолжает работать.",
            "vm.suspendUsb" to "ВМ с USB-накопителем нельзя сохранить (накопитель может измениться, пока она остановлена).",
            "vm.suspendOld" to "Для сохранения состояния нужен QEMU 8.2 или новее.",
            "vm.restoring" to "Продолжение ${d}NAME с сохранённого состояния...",
            "vm.restored" to "${d}NAME продолжила работу с сохранённого состояния.",
            "vm.restoreFail" to "Не удалось продолжить ${d}NAME с сохранённого состояния (оно сохранено). z2-vm start ${d}NAME --fresh начнёт заново.",
            "vm.stateMismatch" to "Память, процессоры, ISO, общие папки или TPM у ${d}NAME отличаются от сохранённых. Верните их или начните заново: z2-vm start ${d}NAME --fresh.",
            "vm.stateLocked" to "У ${d}NAME есть сохранённое состояние. Память, процессоры, ISO, общие папки, TPM и снимки нельзя менять, пока она не продолжит работу (z2-vm start ${d}NAME) или состояние не будет отброшено (--fresh).",
            "vm.freshConfirm" to "Сохранённое состояние ${d}NAME будет отброшено, и она запустится заново. Введите yes, чтобы продолжить: ",
            "vm.freshNoTerminal" to "Для подтверждения нужен терминал. Укажите --yes вместе с --fresh.",
            "vm.freshCancelled" to "Отменено.",
            "vm.stSaved" to "сохранена (продолжит при запуске)",
            "vm.watchMemLow" to "Свободно памяти: ${d}avail МБ (порог: ${d}value МБ).",
            "vm.watchSuspending" to "${d}NAME сохраняется и останавливается.",
            "vm.shareHelp" to "z2-vm set NAME --share FOLDER[:SHARE][:ro] ... | --no-share   открыть папку телефона для ВМ (9p; гостевой Linux). SHARE по умолчанию — имя папки, :ro — только чтение. Действует со следующего запуска",
            "vm.shareBad" to "Неверная общая папка: ${d}1 (например /sdcard/Download, ~/work:src или /sdcard/DCIM:photos:ro)",
            "vm.shareNoDir" to "Папка не найдена: ${d}sharePath",
            "vm.shareDuplicate" to "Имя общей папки ${d}shareTag указано дважды",
            "vm.shareMissing" to "Общая папка пропала: ${d}sharePath (z2-vm set ${d}NAME --no-share убирает общие папки)",
            "vm.shareHint" to "Общие папки: выполните это в Linux внутри ВМ, чтобы смонтировать их",
            "vm.shareWord" to "общие папки",
            "vm.cloudHelp" to "z2-vm new NAME --cloud IMAGE [--disk SIZE] [--mem SIZE] [--cpus N] [--arch aarch64|x86_64] [--user NAME] [--ssh-key FILE.pub] [--password]   создать ВМ из облачного образа (cloud-init; пользователь и SSH-ключи настраиваются при первой загрузке, SSH перенаправляется со свободного порта)",
            "vm.cloudConflict" to "--cloud нельзя сочетать с --iso, --target-usb, --from или --bios.",
            "vm.cloudNoImage" to "Образ не найден: ${d}CLOUD",
            "vm.cloudBadUser" to "Неверное имя пользователя: ${d}CLOUD_USER (начинается со строчной буквы; далее строчные буквы, цифры, _ и -)",
            "vm.cloudKeyMissing" to "Файл открытого ключа не найден: ${d}SSH_KEY",
            "vm.cloudNoLogin" to "Войти будет нечем. Создайте ключ (ssh-keygen -t ed25519) или укажите --ssh-key или --password.",
            "vm.cloudPassTty" to "Для ввода пароля нужен терминал.",
            "vm.cloudPassPrompt" to "Пароль для ${d}CLOUD_USER: ",
            "vm.cloudPassAgain" to "Ещё раз: ",
            "vm.cloudPassMismatch" to "Пароли не совпадают.",
            "vm.cloudConverting" to "Копирование образа...",
            "vm.cloudSeedFail" to "Не удалось создать диск cloud-init (нужны mkfs.fat и mcopy: dosfstools, mtools).",
            "vm.cloudNoPort" to "Свободный порт для SSH не найден. Добавьте его: z2-vm set ${d}name --forward ПОРТ:22.",
            "vm.cloudReady" to "При первом запуске cloud-init создаст пользователя ${d}CLOUD_USER (это займёт несколько минут).",
            "vm.cloudSshHint" to "SSH: ssh -p ${d}sshPort ${d}CLOUD_USER@127.0.0.1",
            "vm.tpmHelp" to "z2-vm new NAME ... --tpm / z2-vm set NAME --tpm | --no-tpm   добавить ВМ виртуальный TPM 2.0 (swtpm; нужен Windows 11). Его содержимое хранится в папке ВМ (tpm/)",
            "vm.tpmNoSwtpm" to "swtpm не установлен. Установите его из пакетов вашего Linux (Arch: pacman -S swtpm).",
            "vm.tpmFail" to "Не удалось запустить виртуальный TPM (см. ${d}d/tpm.log).",
            "vm.usage" to "использование: z2-vm new|set|start|stop|list|snapshot|delete|clone|template|pause|resume|console|screen|check (z2-vm --help)",
            "vm.manageHelp" to "z2-vm set NAME [--mem SIZE] [--cpus N] [--iso ISO | --no-iso] [--forward [tcp:|udp:]HOST:GUEST ... | --clear-forwards]\nИзменения вступят в силу при следующем запуске. --forward заменяет правила: порт доступен только на 127.0.0.1 (по умолчанию TCP).\nz2-vm snapshot NAME list | create TAG | restore TAG | delete TAG\nСнимки сохраняют только внутренний диск. Сначала остановите виртуальную машину.",
            "vm.busy" to "Для ${d}1 уже выполняется другая операция",
            "vm.badForward" to "Укажите --forward [tcp:|udp:]ХОСТ:ГОСТЬ с портами от 1 до 65535: ${d}1",
            "vm.duplicateForward" to "Порт хоста уже используется в другом правиле: ${d}proto:${d}hostPort",
            "vm.settingsSaved" to "Настройки ${d}NAME обновлены и вступят в силу при следующем запуске.",
            "vm.snapshotRunning" to "Остановите ${d}NAME, чтобы работать со снимками диска (z2-vm stop ${d}NAME)",
            "vm.snapshotNoDisk" to "У ${d}NAME нет внутреннего диска (disk.qcow2)",
            "vm.snapshotTag" to "Метка начинается с латинской буквы или _ и содержит до 40 латинских букв, цифр и знаков . _ -",
            "vm.snapshotExists" to "Снимок с такой меткой уже существует: ${d}2",
            "vm.unknownCmd" to "неизвестная команда: ${d}cmd (z2-vm --help)",
            "disk.help" to "Записывает загрузочный ISO на флешку, подключённую к телефону, форматирует её или проверяет содержимое.\nz2-disk list                           подключённые флешки и то, что подсоединено\nz2-disk write ISO [TARGET] [--verify] записать ISO (загрузочный Linux и т. п.) или образ диска (.img, также .xz/.zst/.gz) целиком; --verify сравнивает после записи\nz2-disk write ISO [TARGET] --persist    то же самое и сохранять изменения на флешке (Arch Linux, Ubuntu, Debian live)\nz2-disk make ISO [TARGET]              скопировать файлы, чтобы сделать её загрузочной (установочный ISO Windows, UEFI)\nz2-disk verify ISO [TARGET]            совпадает ли записанное с ISO\nz2-disk format [fat32|exfat|ntfs|ext4|btrfs|xfs|f2fs] [--gpt] [--label NAME] [TARGET]\n                                       форматирует один раздел (по умолчанию FAT32 и MBR)\nz2-disk backup IMAGE [SOURCE]          сохраняет весь диск в новый файл образа (всегда проверяется после)\nz2-disk clone SOURCE TARGET            перезаписывает диск той же ёмкости и с тем же размером логического сектора (всегда проверяется после)\nz2-disk erase [TARGET]                 стереть таблицу разделов\nz2-disk attach [TARGET] / detach [NAME] показать её как disk, p1... в /run/z2disk/NAME/ (для своих инструментов)\nTARGET — номер из z2-usb list, путь /dev/bus/usb/..., подсоединённое имя (usb0) или file:ОБРАЗ-ДИСКА.\nЕсли флешка одна, его можно не указывать. Перед стиранием показываются имя и размер, и нужно ввести yes (--yes пропускает это).\nПока она используется, флешка отключена от Android (потом возвращается). Нужен движок z2k.",
            "disk.persistNo" to "--persist работает с ISO Arch Linux, Ubuntu и Debian live (не со сжатыми образами); это не из них",
            "disk.persistSmall" to "После ISO не остаётся места для изменений (${d}fsz; нужно не меньше 100 МБ, лучше несколько ГБ)",
            "disk.persistOn" to "Сохранение изменений включено: ${d}fsz в ${d}pp (ext4, метка ${d}plabel)",
            "disk.persistUefi" to "Изменения сохраняются, когда ПК загружает флешку в режиме UEFI",
            "disk.persistBootText" to "При загрузке вместо логотипа будет идти текст",
            "disk.noUsb" to "USB-устройства не подключены (z2-usb list)",
            "disk.manyUsb" to "Подключено USB-устройств: ${d}c; укажите номер (z2-disk list)",
            "disk.noFile" to "Файл не найден: ${d}f",
            "disk.notAttached" to "${d}t не подсоединено (z2-disk list)",
            "disk.noNumber" to "Нет USB-устройства с номером ${d}t (z2-disk list)",
            "disk.askAllow" to "Android запросит разрешение. Нажмите Разрешить",
            "disk.notAllowed" to "Разрешение не получено",
            "disk.inside" to "внутри:",
            "disk.cantConfirm" to "Нельзя запросить подтверждение (это не терминал); добавьте --yes, если вы этого хотите",
            "disk.typeYes" to "Всё содержимое будет стёрто. Введите yes, чтобы продолжить: ",
            "disk.cancelled" to "Отменено",
            "disk.comparing" to "Сравнение (${d}sz)...",
            "disk.same" to "совпадает",
            "disk.differ" to "Некоторые части различаются. Запишите заново или используйте другую флешку",
            "disk.noIso" to "ISO не найден: ${d}iso",
            "disk.tooBig" to "ISO (${d}isz) больше флешки (${d}dsz)",
            "disk.windowsIso" to "Это установочный ISO Windows; записанный как есть, он не загрузится. Используйте z2-disk make",
            "disk.notHybrid" to "Этот ISO может не загрузиться, если записать его как есть (это не гибридный ISO). Если не загрузится, попробуйте z2-disk make",
            "disk.writeConfirm" to "${d}base будет целиком записан на эту флешку:",
            "disk.writeFail" to "Не удалось записать (если её отключили, флешка записана лишь частично)",
            "disk.wrote" to "Записано (${d}sec с)",
            "disk.verifyNotify" to "Сравнение нашло различия",
            "disk.writeDone" to "${d}base записан",
            "disk.noTool" to "${d}1 не найден; установите пакет ${d}2 вашей системы Linux",
            "disk.tableFail" to "Не удалось записать таблицу разделов: ${d}err",
            "disk.noPart" to "Раздел не появляется",
            "disk.fsFail" to "Не удалось отформатировать в ${d}1",
            "disk.fsBad" to "Выберите один из форматов: ${d}FORMATS",
            "disk.partHelp" to "z2-disk format --part FORMAT:SIZE[:LABEL] [--part ...] [--gpt] [TARGET]\nИспользуйте целые числа с M, G или T (двоичные единицы). rest выделяет оставшееся место последнему разделу. Здесь также поддерживается swap.",
            "disk.partUsage" to "Для --part требуется ФОРМАТ:РАЗМЕР или ФОРМАТ:РАЗМЕР:МЕТКА. Укажите положительный размер, например 256M или 2G, либо rest.",
            "disk.partRestLast" to "rest можно указать только для последнего раздела.",
            "disk.partLimit" to "${d}table поддерживает до ${d}limit разделов в z2-disk.",
            "disk.partMix" to "Указывайте формат и метку внутри каждого --part, а также не более одного целевого диска.",
            "disk.partConfirm" to "Диск будет переразмечен и отформатирован по указанной выше схеме.",
            "disk.partLayoutFail" to "Невозможно применить эту разметку к диску (${d}err).",
            "disk.partDone" to "Отформатировано разделов: ${d}PART_COUNT (${d}table).",
            "disk.backupExists" to "Путь для резервной копии уже существует: ${d}image",
            "disk.backupFail" to "Не удалось сохранить полную резервную копию в ${d}image",
            "disk.backupDone" to "Резервная копия сохранена: ${d}image",
            "disk.cloneSame" to "Источник и назначение — один и тот же диск",
            "disk.cloneSize" to "Ёмкость и размер логического сектора целевого диска должны совпадать с исходным",
            "disk.cloneConfirm" to "Этот диск будет перезаписан содержимым ${d}srcName:",
            "disk.cloned" to "Диск клонирован",
            "disk.copyUsage" to "Недостаточно аргументов для ${d}cmd (z2-disk --help)",
            "disk.formatConfirm" to "Эта флешка будет отформатирована в ${d}FS:",
            "disk.formatted" to "Отформатировано (${d}FS${d}lbl)",
            "disk.eraseConfirm" to "Таблица разделов этой флешки будет стёрта:",
            "disk.eraseFail" to "Не удалось стереть",
            "disk.erased" to "Стёрто",
            "disk.noFit" to "ISO (${d}isz) не помещается на флешку (${d}dsz)",
            "disk.noSpace" to "Недостаточно места, чтобы распаковать ISO (в ${d}tmp свободно ${d}fsz; нужно около ${d}isz)",
            "disk.makeConfirm" to "Файлы ${d}base будут скопированы, чтобы сделать эту флешку загрузочной (FAT32, UEFI):",
            "disk.unpacking" to "Распаковка ISO...",
            "disk.unpackFail" to "Не удалось распаковать ISO",
            "disk.wimNeed" to "install.wim больше 4GB, его нужно разделить; установите пакет wimlib вашей системы Linux",
            "disk.splitting" to "Деление install.wim на части меньше 4GB...",
            "disk.splitFail" to "Не удалось разделить install.wim",
            "disk.bigFile" to "Файл больше 4GB не помещается в FAT32: ${d}rel",
            "disk.copying" to "Копирование...",
            "disk.copyFail" to "Не удалось скопировать файлы",
            "disk.noEfi" to "Нет efi/boot, поэтому с UEFI она может не загрузиться",
            "disk.made" to "Готово",
            "disk.makeDone" to "Загрузочная флешка из ${d}base готова",
            "disk.listUsb" to "Подключённые USB-устройства (z2-usb list):",
            "disk.none" to "нет",
            "disk.listAttached" to "Подсоединено (${d}RUN):",
            "disk.showing" to "Показано в ${d}D: disk (целиком)${d}parts",
            "disk.detachHint" to "Когда закончите: z2-disk detach ${d}NAME",
            "disk.needName" to "Укажите имя (z2-disk list)",
            "disk.notConnected" to "${d}n не подсоединено",
            "disk.detached" to "${d}n отключён от z2-disk",
            "disk.diskInUse" to "Этот диск использует другая операция z2-disk. Повторите, когда она завершится.",
            "disk.vmDiskBusy" to "${d}NAME зарезервирован сеансом z2-vm. Сначала остановите эту виртуальную машину.",
            "disk.androidTake" to "Android использует этот USB-накопитель в ${d}androidPath. На время работы z2-disk забирает его у Android и потом возвращает. Файлы, которые Android сейчас записывает, могут повредиться.",
            "disk.androidTakeAsk" to "Введите yes, чтобы забрать его у Android: ",
            "disk.mountWaiting" to "Ожидание монтирования файловой системы (до 60 секунд)...",
            "disk.usbInterfaceBusy" to "Этот USB-накопитель использует другой драйвер или приложение.",
            "disk.detachFailed" to "Не удалось отключить ${d}n. Закройте использующие его программы и повторите попытку.",
            "disk.androidWaiting" to "Ожидание монтирования USB-накопителя в Android…",
            "disk.androidReturned" to "Android смонтировал USB-накопитель в ${d}androidPath.",
            "disk.androidUnconfirmed" to "Накопитель отключён от z2-disk. Не удалось подтвердить его монтирование в Android.",
            "disk.mountHelp" to "z2-disk mount [TARGET] [pN]            открыть ext2/3/4 или NTFS в /run/z2disk-mounts/NAME\nz2-disk unmount [NAME]                сохранить изменения и вернуть накопитель Android",
            "disk.dryRunHelp" to "--dry-run показывает, что сделают write, make, format, backup, clone или erase с указанными источником и назначением.",
            "disk.dryRun" to "Пробный запуск",
            "disk.checksumHelp" to "write и make принимают --sha256 HASH. По умолчанию они ищут ISO в файле SHA256SUMS в той же папке.",
            "disk.checksumArgument" to "Для --sha256 нужны ровно 64 шестнадцатеричные цифры",
            "disk.checksumManifest" to "Не удалось прочитать однозначный SHA-256 для ${d}iso из ${d}manifest",
            "disk.checksumChecking" to "Проверяется SHA-256 образа ISO…",
            "disk.checksumRead" to "Не удалось вычислить SHA-256 для ${d}iso",
            "disk.checksumMismatch" to "SHA-256 образа ISO не совпадает. Ожидалось ${d}expectedHash, получено ${d}actualHash",
            "disk.checksumChanged" to "ISO изменился во время операции. Проверьте образ и повторите попытку.",
            "disk.copyRemaining" to "осталось",
            "disk.creatingTable" to "Создаётся таблица разделов…",
            "disk.creatingFs" to "Создаётся файловая система ${d}1…",
            "disk.choosePartition" to "Найдено несколько разделов. Укажите p1, p2 и т. д. (z2-disk list).",
            "disk.unknownFs" to "Не удалось смонтировать ${d}fstype. Поддерживаются ext2, ext3, ext4 и NTFS.",
            "disk.alreadyAttached" to "${d}NAME уже подключён. Завершите работу с ним, отключите его через detach и повторите попытку.",
            "disk.mountedDisk" to "${d}NAME смонтирован. Сначала выполните z2-disk unmount ${d}NAME.",
            "disk.notMounted" to "Для ${d}n нет файловой системы, смонтированной через z2-disk.",
            "disk.noMounted" to "Через z2-disk не смонтировано ни одной файловой системы.",
            "disk.mountDone" to "${d}NAME смонтирован в ${d}mp. Когда закончите: z2-disk unmount ${d}NAME",
            "disk.mountFail" to "Не удалось смонтировать файловую систему.",
            "disk.unmountFail" to "Не удалось завершить размонтирование ${d}n. Закройте файлы, выйдите из каталога монтирования и попробуйте снова.",
            "disk.needLabel" to "Для --label нужно имя",
            "disk.unknownOpt" to "Неизвестный параметр: ${d}1",
            "disk.tooMany" to "Слишком много аргументов",
            "disk.usage" to "использование: z2-disk ${d}cmd ISO [TARGET] (z2-disk --help)",
            "disk.unknownCmd" to "Неизвестная команда: ${d}cmd (z2-disk --help)",
            "disk.eNoFuse" to "z2-disk работает с движком z2k. Выберите z2k в ⚙ › Среда Linux › Движок выполнения и используйте его в новой вкладке",
            "disk.eOpen" to "Не удаётся открыть USB-устройство (${d}detail)",
            "disk.eNotStorage" to "Используйте USB-накопитель с поддержкой Bulk-Only (BOT)",
            "disk.eClaim" to "Не удаётся отключить флешку от Android (${d}detail)",
            "disk.eNoAnswer" to "Флешка не отвечает (${d}code)",
            "disk.eBlock" to "Флешка использует неподдерживаемый размер блока",
            "disk.eFileSize" to "Размер файла не кратен 512",
            "disk.eMount" to "Не удаётся показать её как файлы (${d}detail)",
            "doctor.head" to "== z2doctor (это устройство) ==",
            "doctor.secApp" to "-- приложение --",
            "doctor.secLinux" to "-- сторона Linux --",
            "doctor.secPerm" to "-- разрешения --",
            "doctor.secAuto" to "-- автоматизация --",
            "doctor.secReport" to "-- скопируйте это, чтобы попросить помощи --",
            "doctor.lVersion" to "версия",
            "doctor.lEngine" to "движок",
            "doctor.lDistro" to "дистрибутив",
            "doctor.lKernel" to "ядро",
            "doctor.lDisk" to "свободное место",
            "doctor.lHome" to "домашняя папка",
            "doctor.lSdcard" to "/sdcard",
            "doctor.lNotify" to "уведомления",
            "doctor.lNotifyRead" to "доступ к уведомлениям",
            "doctor.lBattOpt" to "оптимизация батареи",
            "doctor.lStorage" to "хранилище (все файлы)",
            "doctor.lSms" to "приём SMS",
            "doctor.lCapture" to "обнаружение событий",
            "doctor.lServers" to "фоновые серверы",
            "doctor.lRules" to "правила автоматизации",
            "doctor.lSshd" to "sshd",
            "doctor.fixNotify" to "-> Настройки Android > Приложения > Z2Term > Уведомления: разрешить",
            "doctor.fixNotifyRead" to "-> Настройки > Разрешения и уведомления > Обнаружение уведомлений",
            "doctor.fixBattOpt" to "-> Настройки > Защита фоновых процессов > исключить из оптимизации батареи",
            "doctor.fixStorage" to "-> Настройки > разрешить доступ ко всем файлам (нужно, чтобы видеть /sdcard)",
            "doctor.fixSms" to "-> Настройки > Обнаружение SMS (только для триггеров sms:)",
            "doctor.fixCapture" to "-> Настройки > Обнаружение системных событий (нужно для триггеров charge/battery/wifi/sensor/event)",
            "doctor.fixPaused" to "-> автоматизация на паузе. \"z2-when resume\" или вкладка «Автоматизация»",
            "doctor.fixDisk" to "-> свободно меньше 500 МБ. Удалите неиспользуемые данные ОС в настройках",
            "doctor.fixSdcard" to "-> /sdcard здесь пуста; её делает видимой разрешение на хранилище выше",
            "doctor.noteRedacted" to "(SSID / IP / имена хостов намеренно опущены)",
            "doctor.allGood" to "Проблем не найдено.",
            "doctor.someBad" to "найдены проблемы:",
            "doctor.usage" to "использование: z2doctor [--share | --clip]   (--share передаёт отчёт в меню «Поделиться» Android)",
            "doctor.pausedYes" to "на паузе",
            "doctor.secExits" to "-- как всё закончилось в прошлый раз --",
            "doctor.lExitsNote" to "недавние аварийные завершения (сначала последние):",
            "doctor.lExitsNone" to "аварийные завершения: не записано",
            "doctor.lExitsFile" to "(полная история: ~/.z2term/exits.jsonl)",
            "doctor.hintExitMem" to "-> завершено из-за нехватки памяти. Запускайте меньше тяжёлых задач одновременно или сократите фоновые серверы / вкладки",
            "doctor.title" to "самодиагностика на случай «не работает»",
            "doctor.seeAlso" to "См. также: z2scan self (проверка безопасности, другой инструмент)",
            "help.header" to "Собственные команды Z2Term",
            "help.list" to """
        |[Версия / сведения]
        |  z2version [--short]            Версия приложения, движок, система (дистрибутив), ядро
|  z2doctor [--share|--clip]      Почему не работает? Самодиагностика + отчёт для вставки
        |
        |[Функции телефона]
        |  z2-notify [-h] [-b LABEL]...   Уведомление (-h: баннер, -b: кнопка ответа)
        |  z2-ask "вопрос"                Спрашивает через поле ответа в уведомлении; печатает ответ
        |  z2-listen [-w WORD,...]        Речь в текст, только на устройстве (z2-listen -h)
        |  z2-toast "сообщение"           Тост (короткое сообщение на экране)
        |  z2-share "текст"               Передаёт текст в меню «Поделиться» Android
        |  z2-open <url|path>             Открывает URL/файл в приложении по умолчанию
        |  z2-vnc [host][:port]           Открывает экран VNC в новой вкладке (по умолчанию 127.0.0.1:5901)
        |  z2-vm new|start|stop|list NAME Виртуальная машина на телефоне (QEMU; экран во вкладке)
        |  z2-disk list|write|format ...  Записывает ISO на флешку, форматирует её (z2-disk --help)
        |  z2-view <file.html>            Читает в приложении страницу, созданную здесь
        |  z2-edit <file>                 Правит текстовый файл в редакторе приложения
        |  z2-qr                          Сканирует QR-код камерой (кнопка открывает его)
        |  z2-img <file>                  Рисует изображение в терминале (PNG/JPEG/WebP/GIF/BMP)
        |  z2-clip get | set [text]       Читает / задаёт буфер обмена (set: stdin без аргумента)
        |  z2-file pick | save FILE     Выбор / экспорт документов Android (z2-file --help)
        |  z2-battery                     Заряд батареи / состояние зарядки (JSON)
        |  z2-usage [days]                Расход батареи и процессора по часам / дням
        |  z2-vibrate [ms]                Вибрация (по умолчанию 200ms)
        |  z2-say "текст"                 Произносит через TTS устройства (stdin без аргумента)
        |  z2-torch [on|off|toggle|status]       Фонарик (по умолчанию toggle)
        |  z2-rec start|stop|status       Записать экран на видео (z2-rec --help)
        |  z2-media [play|pause|next]     Медиаклавиши (также previous/stop)
        |  z2-volume up|down|N|N%         Громкость медиа (печатает текущую/максимум)
        |  z2-audio run COMMAND ...      Выполняет команду Linux со звуком Android
        |  z2-sensor [light|accel|prox]   Читает значение датчика (JSON)
        |  z2-intent -a ACT -d URI ...    Запускает любой Intent Android (см. MACRO-GUIDE)
        |  z2-state [key]                 Текущее состояние в JSON (или один ключ как есть)
        |  z2-screen keepon 1h | off      Не даёт экрану гаснуть самому, на время
        |  z2-dev awake|anim|childlimit   Переключатели из параметров разработчика
        |  z2-tile set 1 backup.sh        Ставит макрос/команду на плитку быстрых настроек (12)
        |  z2-icon edit 1 | edit notify   Рисуйте значок плитки / полоски сами (24/48/64 точки)
        |  z2-alarm at|daily HH:MM [name] Триггер по времени -> events.jsonl (также list/cancel)
        |  z2-when <trigger> run <cmd>    Сам запускает по зарядке/батарее/времени/событиям (z2-when: справка)
        |  z2-macro list|install <name>   Встроенные примеры автоматизации (см. MACRO-GUIDE)
        |  z2-session list|new|send|...   Управляет вкладками этого приложения (z2-session: справка)
        |  z2-usb list | allow [device]   Использует USB-устройство из Linux (Android спрашивает согласие)
        |  z2-update [--check]            Обновляет z2term из GitHub Releases (подтверждаете вы)
        |
        |[Графические приложения (GUI)]
        |  z2gui start [WxH] | stop | status   Рабочий стол Linux (например, z2gui start 1280x720)
        |  z2run <gui-app>                Запускает GUI-приложение (открывает и вкладку GUI)
        |
        |[Подключение]
        |  z2adb pair/connect/shell ...   adb к этому же телефону, без ПК  (z2adb help)
        |  sshd [-p N]                    Сервер SSH (по умолчанию: только 127.0.0.1, ключ)
        |  z2-server list|add|start|...  Регистрирует/запускает/останавливает фоновые серверы (z2-server: справка)
        |  z2-conn list|add|open|...     Регистрирует и открывает подключения: SSH, SFTP, сервисы (z2-conn: справка)
        |
        |[Безопасность]
        |  z2scan self [--save]           Самодиагностика этого устройства/localhost (z2scan help)
        |  z2scan diff                    Только изменения с эталона (выход 1 = есть новое)
        |  z2scan net|host|cve            nmap/lynis/trivy по localhost (удалённое — только с явного согласия)
        |
        |[Справка]
        |  z2help | z2term                Этот список
        |
        |Каждая команда выше объясняет себя сама: добавьте --help (например, "z2-tile --help").
        |Ещё: "z2adb help", "z2gui" без аргументов или раздел 11 HANDBOOK.
    """,
            "help.edge" to "[Плавающие панели]\nz2-edge --help   Описать панели и обновлять их содержимое\nz2-key --help    Глобальные действия Android\nz2-shot --help   Снять только обведённую часть\nz2-app --help    Список приложений и экспорт значков\nz2-action --help Именованные макросы действий Android\nz2-ui --help     Управление приложениями ИИ (справка — руководство для ИИ-агентов)",
            "macro.rssBody.head" to """
#
# Подготовка:
#   1) По одному URL ленты в строке в:  ~/.z2term/rss/feeds.txt
#   2) Проверка каждые 30 минут:
#        z2-when time:every=30m run ~/.z2term/macros/rss.sh
#   3) Необязательно - по одной ленте или слову в строке, которые не должны утонуть:  ~/.z2term/rss/important.txt
#      Совпадения получают своё уведомление, так что шумная лента не может их вытеснить.
#      Пишите часть URL или часть заголовка (например, example.org).
#   4) Зарегистрируйте действия уведомлений в «Автоматизации»:
#        z2-when event:notify_action run '$rssNotificationAction'
#      «Открыть» отправляет статью в браузер; «Список» открывает всё собранное для чтения в z2term.
#      Учтите: открытие экрана из кнопки уведомления требует разрешения «поверх других приложений».
#   5) Читать собранный список: sh ~/.z2term/macros/rss.sh view
#      Оба правила управляются в Список команд -> Автоматизация -> Правила автоматизации.
#      Измените существующее правило уведомлений, а не добавляйте ещё одно.
#   6) Уведомления: по умолчанию проверка по расписанию уведомляет, а проверка из списка - нет.
#        sh ~/.z2term/macros/rss.sh notify off        # проверка по расписанию: on / off
#        sh ~/.z2term/macros/rss.sh notify-view on    # «Обновить» / «Статьи» в списке: on / off
#      Оба есть и переключателями в «Настройках» на списке, меняйте когда угодно.
#
# Нужно: python3 (Alpine: apk add python3 / Debian: apt-get install -y python3 / Arch: pacman -S python)
#   Миниатюрам («Настройки» на списке) нужен ещё Pillow (Alpine: apk add py3-pillow / Debian: apt-get install -y python3-pil / Arch: pacman -S python-pillow)
# Батарея: чем чаще проверка, тем дороже. Не опускайтесь ниже 30 минут.
#
# z2-run: z2-when time:every=30m run ~/.z2term/macros/rss.sh
""",
            "macro.cKeep" to "сколько строк максимум хранить в seen/latest",
            "macro.cNoPy" to "нужен python3 (например, apk add python3)",
            "macro.cWriteFeeds" to "Запишите по одному URL ленты в строке в:",
            "macro.cFeedsHint" to "# По одному URL ленты в строке (строки, начинающиеся с #, пропускаются)",
            "macro.cSkipFail" to "молча пропускать ленту, которая не скачивается или не разбирается (остальные продолжают)",
            "macro.cDiff" to "# Убрать уже увиденное, чтобы осталось только новое (тот же приём, что сравнение с эталоном в z2scan).\n# Датам и порядку в лентах доверять нельзя; ни то, ни другое не надёжно.",
            "macro.cPrepend" to "# Складывать самое новое первым, чтобы режим виджета «начало (head)» читал правильно.",
            "macro.cNotify" to "новых: %s",
            "macro.cOpen" to "Открыть",
            "macro.cListNone" to "Пока ничего не собрано — сначала выполните один раз без аргументов.",
            "macro.cListHint" to "Список: rss.sh list [число]",
            "macro.cList" to "Список",
            "macro.cPageTitle" to "Ленты",
            "macro.cPageSites" to "сайтов: %s",
            "macro.cPageArticles" to "статей: %s",
            "macro.cPageDoc" to "# Собирает страницу для чтения (z2-view показывает её в приложении; ни сервера, ни браузера).\n" +
            "# По сайтам, сначала новое, с кнопкой «Открыть» у каждой статьи. Тема телефона\n" +
            "# приходит переменными CSS, так что страница следует цветам терминала.",
            "macro.cViewHint" to "Читать: rss.sh view",
            "macro.cHitMax" to "сколько уведомлений по отдельным статьям максимум за запуск (остальное идёт в сводку)",
            "macro.cSplitDoc" to "# Отделить то, что нельзя потерять. В тело сводки входят только 3 строки, поэтому шумная лента,\n" +
            "# обновившаяся в тот же момент, вытесняет важное. Совпадения получают **своё\n" +
            "# уведомление** (приложение даёт каждому уведомлению свой id, так что ничего не заменяется).",
            "macro.cNameDoc" to "# Поместить URL в имя уведомления: нажатие кнопки возвращает его как {name} в\n" +
            "# notify_action, так что открывается нужная статья, даже если на экране несколько уведомлений (подготовка 4).",
            "macro.cListDoc" to "# Показать собранное читаемым списком (без цветов — должно походить на файл/виджет).\n" +
            "# latest.txt остаётся сырыми данными, по статье в строке (его читают tail виджета и rss-open.sh).",
            "macro.cSettings" to "Настройки",
            "macro.cArchive" to "Архив",
            "macro.cDelete" to "Удалить",
            "macro.cThumbs" to "Миниатюры",
            "macro.cSave" to "Хранить старые статьи",
            "macro.cNotifyPoll" to "Сообщать о новых статьях (проверка по расписанию)",
            "macro.cNotifyView" to "Сообщать о новых статьях (проверки из списка)",
            "macro.cDeleteSite" to "Удалить все статьи этого сайта",
            "macro.cConfirmSite" to "Убрать из списка статьи сайта %h (%s)?",
            "macro.cArticles" to "Статьи",
            "macro.cPrev" to "Назад",
            "macro.cNext" to "Вперёд",
            "macro.cCount" to "статей: %s",
            "macro.cUndated" to "Без даты",
            "macro.cArchiveEmpty" to "Пока ничего не сохранено. Включите «Хранить старые статьи» в «Настройках», и собранные статьи будут оставаться здесь.",
            "macro.cSearch" to "Поиск",
            "macro.cSearchWord" to "Слова (через пробел — чтобы требовать все)",
            "macro.cByMonth" to "По месяцам",
            "macro.cNoHit" to "Ничего не найдено.",
            "macro.cDropMonth" to "Удалить этот месяц",
            "macro.cDropConfirm" to "Удалить сохранённые статьи за %m (%s)? Это нельзя отменить.",
            "macro.cOnOff" to "Укажите on или off",
            "macro.cNoPillow" to "Миниатюрам нужен Pillow для Python (Alpine: apk add py3-pillow / Debian: apt-get install -y python3-pil / Arch: pacman -S python-pillow)",
            "macro.rssOpenBody.head" to """
#
# Подготовка: сначала установите собирающую часть
#   z2-macro install rss
# Виджет: назначьте "rss-open" кнопке в настройках виджета состояния.
#
# z2-run: назначьте "rss-open" кнопке виджета состояния (чтобы попробовать здесь: sh ~/.z2term/macros/rss-open.sh)
""",
            "macro.cNone" to "Статей пока нет",
            "macro.cAllRead" to "Нечего открывать",
            "macro.cPick" to "# Строки latest.txt имеют вид \"заголовок  URL\". Взять первый ещё не открытый URL.",
            "macro.cCap" to "ограничить список открытого, чтобы он не рос бесконечно",
            "macro.copied" to "Код скопирован: ${d}{code}",
            "macro.cleared" to "Скопированный код стёрт",
            "macro.otpTitle" to "Одноразовый код",
            "macro.cTtl" to "секунд до стирания копии (только когда она вставилась напрямую)",
            "macro.cCode" to "# Приложение уже извлекло код. Если не смогло, ничего не делать.",
            "macro.cTry" to "# Попробовать вставить напрямую. Вставится, только пока **вы смотрите на приложение**:\n" +
            "# Android 10+ разрешает запись в буфер обмена только приложению на переднем плане, поэтому\n" +
            "# фоновый запуск молча игнорируется. Прочитать снова, чтобы узнать, вставилось ли.",
            "macro.cFallback" to "  # Не вставилось = вы не смотрите на приложение. Передать вместо этого через кнопку\n" +
            "  # «Копировать» в уведомлении (её нажатие выводит приложение на передний план).\n" +
            "  # ⚠ То, что вставлено так, не стирается по TTL ниже: стирание тоже требует переднего плана.",
            "macro.cClear" to "# После TTL очистить буфер обмена, только если в нём всё ещё скопированный код\n" +
            "# (скопированное позже не трогается).",
            "macro.cHow" to """
# ■ Копировать номера телефонов из уведомлений о звонках
#   Ищет в заголовке, а затем в тексте отдельный номер телефона и предлагает кнопку «Копировать».
#   Подходят и записанные, и неизвестные абоненты; контакты не запрашиваются.
#   По одному имени номер не найти. Используется только доступ к уведомлениям.
#   Имя файла unknown-call.sh оставлено, чтобы существующие правила продолжали работать.
""",
            "macro.cIsNum" to """
# Это отдельный номер? Убрать все символы, которые бывают в номере (цифры + - ( ) пробел);
# если **ничего не осталось** и цифр от 7 до 15, считать это номером.
#   -> Поле с именем или другими буквами - не отдельный номер; проверить другое поле.
#   -> «Неизвестный»/«Скрытый номер» тоже попадают сюда (ослабьте проверку ниже, если они нужны).
# ⚠ Не пишите это как case [!...]: ) в шаблоне читается как разделитель case.
""",
            "macro.cScan" to "# Абонент обычно в заголовке, но некоторые приложения телефона пишут его в текст. Проверить оба.",
            "macro.cSkip" to "# Ни в одном поле нет отдельного номера: копировать нечего.",
            "macro.cWhat" to "# Категория говорит, что сработало (то же значение, что у зарегистрированного notify:category=).",
            "macro.cCopy" to """
# Передать номер через кнопку «Копировать» в уведомлении (-c). Вызов z2-clip set здесь
# не сработал бы: Android 10+ разрешает запись в буфер обмена только приложению на переднем плане, а во время
# звонка это приложение телефона. Нажатие кнопки на этот миг выводит z2term на передний план.
""",
            "macro.missed" to "Пропущенный звонок",
            "macro.incoming" to "Входящий звонок",
            "macro.title" to "Скопировать номер телефона",
            "macro.stNew" to "новый",
            "macro.stSame" to "такой же",
            "macro.stDiff" to "другой",
            "macro.stUpdate" to "новее",
            "macro.stEdited" to "изменён",
            "macro.stHeld" to "закреплён",
            "macro.msgUpdated" to "обновлено:",
            "macro.msgReplaced" to "заменено встроенной версией (ваша изменённая копия сохранена в резервной копии):",
            "macro.msgBackupAt" to "резервная копия:",
            "macro.msgKeepHint" to "Чтобы пользоваться своей версией, сохраните её под другим именем или оставьте эту как есть: z2-macro hold %s",
            "macro.msgBackupFailed" to "не удалось сделать резервную копию, оставлено как есть:",
            "macro.msgNothingToUpdate" to "обновлять нечего.",
            "macro.msgHeldSkip" to "закреплён, оставлен как есть (снять: z2-macro unhold %s):",
            "macro.msgHeld" to "закреплён (не обновляется и не напоминает):",
            "macro.msgUnheld" to "больше не закреплён:",
            "macro.msgNotHeld" to "не был закреплён:",
            "macro.noticeTitle" to "Для встроенных макросов есть обновления",
            "macro.noticeBody" to "%s. Это копии, которые вы не меняли. Скопируйте команду и выполните её во вкладке терминала, чтобы обновить их (оставить как есть: z2-macro hold <имя>).",
            "macro.msgInstalled" to "установлено:",
            "macro.msgSame" to "такой же уже установлен:",
            "macro.msgNotInstalled" to "ещё не установлено (сначала выполните z2-macro install):",
            "macro.msgRemoved" to "удалено:",
            "macro.msgAbsent" to "не установлено:",
            "macro.msgRemoveDiffers" to "ваш отличается от встроенного, поэтому не удалён:",
            "macro.msgHowRemove" to "сначала посмотрите: z2-macro diff %s   /   удалить всё равно: z2-macro remove -f %s (ваши правки тоже пропадут)",
            "macro.msgNoDiffTool" to "здесь нет diff. Встроенный всё равно можно прочитать через z2-macro show.",
            "macro.msgSameAsBundled" to "совпадает со встроенным.",
            "macro.msgNotFound" to "пример не найден:",
            "macro.msgHintResident" to "Чтобы держать его запущенным, зарегистрируйте это в Настройки -> Фоновые серверы:",
            "macro.msgHintRun" to "Как запустить:",
            "macro.remindBody.head" to """
#
# Подготовка (один раз):
#   sh ~/.z2term/macros/remind.sh setup   регистрирует две зацепки и две плитки
#
# Синтаксис:
#   remind.sh <когда> <текст>        добавить напоминание
#   remind.sh list                   список (номер идёт первым)
#   remind.sh del <n|all>            отменить (rm тоже работает)
#   remind.sh peek                   показать список в уведомлении (с кнопкой «Удалить»)
#   remind.sh ask                    спросить через поле ответа в уведомлении (для плитки)
#   remind.sh setup                  зарегистрировать зацепки и плитки (один раз)
#   remind.sh help                   этот текст
#
# <когда> - один раз:
#   30m / 90s / 2h                   от текущего момента
#   18:30                            ближайшие 18:30 (завтра, если уже прошло)
#   sat 21:00                       ближайший такой день недели, один раз (сегодня позже тоже считается)
#   Японский: 土曜日の夜九時 = sat 21:00 ; 朝七時 = 07:00 ; 夜九時半 = 21:30
#   Японский: 夜12時 неоднозначно; для полуночи используйте 00:00 с явным днём.
#   tomorrow 18:30 / 3d 07:00        по дням (3d = через 3 дня)
#   07/30 19:00                      месяц/день (в следующем году, если уже прошло)
#   2030 07/30 19:00                 с годом
#   203007301900 / 07301900          только цифры (YYYYMMDDHHMM / MMDDHHMM)
#   ⚠ без времени сохраняется **текущее время суток** (3d / 07/30 ...)
#
# <когда> - повторяющееся:
#   daily 07:00 / weekday 09:00      каждый день / пн-пт
#   weekly mon 09:00                 в этот день недели
#   monthly 15 09:00                 в этот день месяца
#   yearly 07/30 19:00               в этот месяц и день
#   every 19:00 / every wed 19:00    "every" работает само по себе (решает следующее слово)
#   every 15 19:00 / every 07/30 19:00  -> daily / weekly / monthly / yearly
#
# Примеры:
#   remind.sh 30m принять лекарство
#   remind.sh tomorrow 18:30 вынести мусор
#   remind.sh monthly 25 10:00 аренда
#   remind.sh list        ->  1  ⏰ 07/30 18:30  вынести мусор
#   remind.sh del 1
#
# z2-run: sh ~/.z2term/macros/remind.sh setup   (затем просто: remind.sh 30m ...)
""",
            "macro.cStore" to """# Одно напоминание = одна строка в ${d}DIR/<id>.txt, через табуляцию: тип / подпись / id-когда / текст.
#   тип: once (предстоит) / fired (уже сработало) / repeat (повторяется)
#   id-когда: только для repeat (чтобы del мог вызвать z2-when remove). Иначе "-".
# Текст идёт последним, поэтому в нём может быть что угодно, кроме TAB.""",
            "macro.cParse" to """# Прочитать от 1 до 3 слов и решить:
#   KIND ... once|repeat   PLAN ... подпись для показа   SPEC ... то, что принимает z2-alarm/z2-when   USED ... использовано слов""",
            "macro.pDaily" to "каждый день ",
            "macro.pWeekday" to "по будням ",
            "macro.pWeekly" to "каждую неделю ",
            "macro.pMonthly" to "каждый месяц ",
            "macro.pYearly" to "каждый год ",
            "macro.mDay" to "-го",
            "macro.mBadDate" to "такой даты не существует (например, 07/30):",
            "macro.cEvery" to """  # Краткая форма "every ...". **Вид следующего слова** выбирает daily/weekly/monthly/yearly:
  #   every 19:00 -> daily / every wed 19:00 -> weekly / every 15 19:00 -> monthly /
  #   every 07/30 19:00 -> yearly
  # ⚠ Число слов не меняется (одно слово заменяется другим), поэтому USED остаётся верным.""",
            "macro.cExpand" to "# Решить, какое повторение имелось в виду под \"every\", по следующему за ним слову.",
            "macro.cDigits" to """    # Формы только из цифр: 202607301900 = YYYYMMDDHHMM / 07301900 = MMDDHHMM.
    # ⚠ Проверять 12 цифр раньше 8 (шаблон из 8 цифр совпадает и со строкой из 12).""",
            "macro.cYmd" to """  # Записано как дата. ⚠ z2-alarm не принимает дату, поэтому это тоже превращается в задержку.""",
            "macro.cCivil" to """# Гражданская дата -> дни с 1970-01-01 (с високосными годами; days_from_civil Говарда Хиннанта).
# ⚠ date -d "2026-07-30" ненадёжен в busybox, поэтому считаем здесь.
# ⚠ Используется только разница в днях, а время оставлено [day_epoch], который снимает часовой пояс.""",
            "macro.cCron" to """# Собрать выражение cron (мин час день-месяца месяц день-недели) из HH:MM и поля дня.
# НЕ используйте expr, чтобы убрать ведущий ноль: он выходит с 1, когда результат 0, поэтому правая часть
# `expr "${d}m" + 0 || echo "${d}m"` тоже выполняется, и значение становится двухстрочным.""",
            "macro.afterLabel" to """# "30m" -> "через 30m (14:35)". Показ времени позволяет сразу проверить.
after_label() {
  num=${d}{1%[smh]}; u=${d}{1#${d}num}
  case ${d}u in s) sec=${d}num ;; m) sec=${d}((num*60)) ;; h) sec=${d}((num*3600)) ;; esac
  at=${d}(date -d "@${d}(( ${d}(date +%s) + sec ))" +%H:%M 2>/dev/null) || at=
  [ -n "${d}at" ] && echo "через ${d}num${d}u (${d}at)" || echo "через ${d}num${d}u"
}""",
            "macro.mUsageAdd" to "использование: remind.sh <когда> <текст>",
            "macro.mBadWhen" to "не удаётся прочитать время (попробуйте: 30m / 18:30 / tomorrow 18:30 / 3d 09:00 / daily 07:00):",
            "macro.mBadTime" to "запишите время в виде HH:MM:",
            "macro.mBadRange" to "время вне диапазона (00:00-23:59):",
            "macro.mNoTime" to "время не указано (например, daily 07:00):",
            "macro.mBadDow" to "неизвестный день недели:",
            "macro.mPastTime" to "это время уже прошло:",
            "macro.cDays" to """    # Форма по дням. Без времени сохранить **текущее время суток** (никогда не выдумывать значение по умолчанию).
    # Может прийти и одним словом, поэтому принимается и слитная форма.""",
            "macro.cDayEpoch" to """# Превратить "HH:MM через N дней" в секунды epoch. ⚠ В busybox нет date -d "tomorrow",
# поэтому сначала считается сегодняшняя полночь, а затем прибавляются дни и время.
# ⚠ Значение с ведущим нулём ("08") читается в ${d}(()) как восьмеричное, поэтому ноль убирается.
# ⚠ День прибавляется как 86400s, поэтому в день перевода часов возможен сдвиг на час.""",
            "macro.cFmtAt" to """# Подпись в списке. ⚠ Если оставить "tomorrow", после смены даты она станет неверной.""",
            "macro.mNoBody" to "скажите, о чём напомнить",
            "macro.mNoAlarm" to "не удалось запланировать",
            "macro.mNone" to "ничего не запланировано",
            "macro.mFired" to " (сработало)",
            "macro.mRemoved" to "удалено:",
            "macro.mNoSuchNum" to "запись не найдена (проверьте remind.sh list):",
            "macro.mUsageDel" to "использование: remind.sh del <n|all>",
            "macro.bDone" to "Готово",
            "macro.bDelete" to "Удалить",
            "macro.mAskDel" to "Что убрать?",
            "macro.mAskDelH" to "номер / all",
            "macro.mDeletedTitle" to "🗑 Удалено",
            "macro.cPeek" to """# Показать список в уведомлении (с плитки «список»). **Сохранять номера** — именно ими
# указывают, что убрать. ⚠ Жаловались на список без способа удаления; отсюда кнопка.""",
            "macro.cAskDel" to """# Кнопка «удалить»: спросить номер и передать его в [cmd_del] (тот же путь, что у CLI).""",
            "macro.bS1" to "+10мин",
            "macro.bS2" to "+1ч",
            "macro.mAgain" to "- снова через",
            "macro.mTitle" to "⏰ Напоминание",
            "macro.mAsk1" to "О чём напомнить?",
            "macro.mAsk1H" to "например, принять лекарство",
            "macro.mAsk2" to "Когда?",
            "macro.mAsk2H" to "30m / 18:30 / tomorrow 18:30 / 3d / daily 07:00",
            "macro.mAskAgain" to "введите, пожалуйста, ещё раз",
            "macro.mAskGiveUp" to "Не удалось прочитать ${ASK_TRIES} раза. Можно добавить и из терминала: remind.sh 30m принять лекарство",
            "macro.mOkTitle" to "⏰ Напоминание запланировано",
            "macro.mNgTitle" to "⚠ Не запланировано",
            "macro.cHooks" to """  # Одна зацепка на «сработало напоминание», одна на «нажата кнопка уведомления». Только
  # эти две, сколько бы ни было напоминаний. Ни одна не зависит от переключателей обнаружения.""",
            "macro.cTiles" to """  # Заполнять только пустые ячейки и уже наши (никогда не перезаписывать чужие).
  # Имя макроса с аргументами работает с 0.8.275 (раньше нужно было писать sh + полный путь).""",
            "macro.mSetupHooks" to "зарегистрированы зацепки:",
            "macro.mSetupTiles" to "плитки:",
            "macro.mPathHint" to "Учтите: эта вкладка пока не может запустить remind.sh по имени. Откройте новую вкладку или выполните здесь " +
            "export PATH=${d}HOME/.z2term/macros:${d}PATH.",
            "macro.cPathHint" to """  # ⚠ Папка макросов есть в PATH только с 0.8.287, поэтому у **вкладок, открытых раньше**,
  # всё ещё старый. Проверить, находится ли имя, и если нет, сказать, что делать
  # (иначе у `command not found` нет видимой причины).""",
            "macro.mPlace" to "Учтите: плитки нужно ещё расставить самим, на экране правки (карандаш) быстрых настроек.",
            "macro.lRemind" to "напомнить",
            "macro.lList" to "список",
            "macro.cSelf" to "# Реагировать только на свои уведомления (наши id всегда начинаются с r)",
            "macro.cKeepRepeat" to "      # Не удалять здесь повторяющееся напоминание: оно должно сработать снова завтра.",
            "macro.cAsk" to """# Путь, которым пользуются плитка и уведомление. ⚠ **Всегда отвечать уведомлением**:
# здесь никто не смотрит в терминал, поэтому ошибка в stderr читается как «нажал, и
# ничего не произошло» (а произошло — причина ушла только в run.log плитки).
#   Не прочитано  -> сказать почему и спросить снова, до $ASK_TRIES раз (прежний ответ сохраняется)
#   Запланировано -> показать план и текст в уведомлении""",
            "macro.cSnoozeCancel" to "сбросить будильник отсрочки, если напоминание отложили до того, как оно выполнено",
            "macro.qrBody.head" to """
#
# Использование:
#   qr.sh "https://example.com"       кодирует строку и рисует её здесь
#   qr.sh -f notes.txt                кодирует содержимое файла
#   z2-clip get | qr.sh               кодирует то, что в буфере обмена
#   qr.sh -o ~/qr.png "text"          сохраняет PNG (ничего не рисуется)
#   qr.sh -t "text"                   показывает блоками вместо изображения
#   qr.sh -s 24 "text"                задаёт размер (в столбцах; по умолчанию по ширине)
#
# z2-run: qr.sh "https://example.com"   (после установки хватает имени. Выполняется один раз)
#
# # Предварительные условия (без них не работает или выглядит иначе)
#
#   1) Кодирует приложение ... во вкладке z2term ничего не нужно
#      устанавливать (кодирует z2-qr). Если qrencode уже есть, используется он.
#      Где приложение недоступно (через ssh), установите его один раз на вкладку (дистрибутив):
#        Arch        : pacman -S qrencode
#        Ubuntu/Kali : apt install qrencode
#        Alpine      : apk add libqrencode-tools
#      Если нет ни того, ни другого, показывается команда установки и скрипт останавливается.
#
#   2) Изображение (по умолчанию) появляется только во вкладке этого приложения ... оно рисуется
#      графикой Kitty. Через ssh или в терминале без показа изображений вы получите
#      вместо него бессмысленный поток символов. Там используйте -t.
#
#   3) -t (блоки) зависит от шрифта терминала ... шрифты, оставляющие зазоры между
#      строками, читаются глазом, но не камерой. Чтобы сканировать камерой,
#      предпочитайте изображение по умолчанию или PNG из -o.
#
#   4) Пропорции предполагаются ... см. «Пропорции» ниже. Сплющено? Z2_QR_ASPECT.
#
# Параметры:
#   -f FILE   читать ввод из файла (иначе аргументы, иначе stdin)
#   -o PNG    сохранить PNG вместо рисования. Несколько кодов становятся
#             qr-1.png / qr-2.png ...
#   -t        показывать блоками. Для терминалов без изображений и через ssh
#   -s N      размер в столбцах при рисовании. По умолчанию до 34, ограничено шириной
#   -h        эта справка
#
# О длинном вводе:
#   Код вмещает фиксированный объём (максимум 2953 байта буквенно-цифровых; несколько сотен,
#   если он должен оставаться читаемым). Ввод больше 900 байт делится по переводам строк
#   на несколько кодов с номерами [1/3], которые показываются по порядку.
#   ПРЕДУПРЕЖДЕНИЕ одну строку, слишком длинную для одного кода, закодировать нельзя вовсе.
#
# Пропорции:
#   Терминалы не сообщают размер своих ячеек, поэтому для квадратного кода предполагается
#   пропорция символов 1:2. Если выглядит сплющенным, поправьте переменной окружения:
#     Z2_QR_ASPECT=0.45 qr.sh "text"     (меньше = выше. По умолчанию 0.5)
""",
            "macro.cMaxBytes" to "сколько байт максимум на код (больше - делится)",
            "macro.cPngModule" to "точек на модуль в сохранённом PNG",
            "macro.cTargetPx" to "целевая ширина в пикселях при рисовании",
            "macro.cMargin" to "тихая зона вокруг кода (в модулях; нужна для сканирования)",
            "macro.cUsageFn" to "Показать в справке начальный блок комментариев (без фиксированного числа строк).\n" +
            "# Пустые строки его не прерывают (решает NF), поэтому разделы через пустые строки остаются целыми.",
            "macro.cNeedEncoder" to "Условие 1: чем кодировать. qrencode, если есть, иначе приложение.",
            "macro.mMissing" to "qr.sh: здесь нечем кодировать - нет qrencode, и приложение недоступно",
            "macro.mInstallOnce" to "  Установите его один раз в этой вкладке:",
            "macro.mAnyPm" to "    Arch: pacman -S qrencode / Ubuntu, Kali: apt install qrencode",
            "macro.cMakeFns" to "Создать PNG. qrencode подбирает размер модуля перебором; приложение принимает целевой размер.",
            "macro.cMakeBlocks" to "Рисовать блочными символами. Оба пути выводят свои цвета, поэтому подходит любая тема.",
            "macro.qrBody.mNoTmp" to "не удалось создать рабочую папку",
            "macro.qrBody.mUnreadable" to "не читается:",
            "macro.qrBody.mEmpty" to "пустой ввод",
            "macro.mSizeNum" to "-s требует число",
            "macro.qrBody.mUsageHint" to "см. qr.sh -h",
            "macro.mPieceFail" to "qr.sh: не удалось построить код %d: %s",
            "macro.qrBody.cCollect" to "---- собрать ввод ----",
            "macro.cSplit" to "---- если слишком длинно, делить по переводам строк ----",
            "macro.cSplit2" to "Переходить к следующему куску прямо перед тем, как текущая сумма превысит MAX_BYTES. Строки\n# никогда не режутся посередине, поэтому многобайтовый текст сохраняется.",
            "macro.cTrim" to "Убрать завершающий перевод строки (никогда не кодировать перевод строки, которого не было во вводе).",
            "macro.cSize" to "---- выбрать размер показа по ширине терминала ----",
            "macro.cPngWidth" to "Вернуть ширину PNG в пикселях (байты 16-19, IHDR).",
            "macro.cModulePx" to "Вывести точки на модуль из целевой ширины в пикселях.",
            "macro.cInline" to "Нарисовать PNG на месте протоколом графики Kitty.\n# c/r задают, сколько ячеек он займёт, затем напечатать столько же переводов строк, чтобы курсор встал ниже.",
            "macro.cEmit" to "---- вывод ----",
            "macro.cAnsi" to "ANSIUTF8 выводит свои цвета, поэтому светлое/тёмное верно при любой теме.",
            "macro.mdBody.head" to """
#
# Использование:
#   md.sh README.md                показывает здесь, в этом терминале
#   md.sh -v README.md             открывает в приложении (z2-view)
#   cat notes.md | md.sh           читает со стандартного ввода
#   md.sh -o page.html README.md   записывает HTML и останавливается (ничего не открывается)
#
# z2-run: md.sh README.md   (после установки хватает имени. Выполняется один раз)
#
# Параметры:
#   -v        открыть в приложении (z2-view)
#   -o FILE   записать туда HTML. Здесь ничего не показывается
#   -w N      переносить на N столбцах (по умолчанию: ширина экрана, до 100)
#   -p        без цветов и оформления (простой текст)
#   -t TITLE  заголовок экрана чтения (по умолчанию: первый заголовок, иначе имя файла)
#   -h        эта справка
#
# Длинный документ по экранам: md.sh README.md | less -R   (-R сохраняет цвета)
#
# Ничего не нужно устанавливать: хватает sh и awk.
# Поддерживаются заголовки, абзацы, списки (вложенные, нумерованные, [ ]/[x]), цитаты, код, таблицы,
# разделители, ссылки, изображения и front matter (---). ПРЕДУПРЕЖДЕНИЕ заголовки setext
# (=== / ---) и ссылки-сноски ([текст][1]) выводятся как написаны.
#
# Чего ожидать:
#   - Изображения появляются на месте только во вкладке этого приложения (рисуются графикой
#     kitty через z2-img). Через ssh вы получите вместо них подпись и путь.
#   - Ссылки можно нажимать (OSC 8). Терминал без этой функции показывает их текстом.
#   - Этот терминал не рисует курсив, поэтому *выделение* подчёркивается (как в man).
#   - Таблица шире экрана разбивается на строки "заголовок: значение".
#   - -v встраивает в страницу изображения, которые есть на этом устройстве (не больше 1,5 МБ каждое).
#     Экран чтения ничего не берёт из сети, поэтому изображения http(s)
#     остаются подписью.
""",
            "macro.mdBody.cCollect" to "# Собрать ввод (несколько файлов становятся одним чтением, в заданном порядке).",
            "macro.cTitle" to "# Заголовок: -t, иначе первый заголовок #, иначе имя файла",
            "macro.cWidth" to "# Ширина экрана",
            "macro.cColorEnv" to "# Выход на случай, когда цвета должны (или не должны) проходить через канал, например в пейджер",
            "macro.cImgWhere" to "# Изображение может появиться на месте только во вкладке (графика kitty) при наличии z2-img.",
            "macro.cAmbi" to "# Какой шириной считать неоднозначные символы (линии, стрелки, числа в кругах). Задайте\n" +
            "# Z2_MD_AMBIWIDTH=2, если в настройках они считаются полноширинными. По умолчанию 1, как в приложении.",
            "macro.cAwkFile" to "# ПРЕДУПРЕЖДЕНИЕ программа awk записывается в ФАЙЛ и передаётся через -f. Если передать её\n" +
            "#   аргументом, gawk обрезает программу там, где многобайтовый символ (как\n" +
            "#   японский в этих заметках) попадает на границу его чтения в 4096 байт, и падает с\n" +
            "#   \"unexpected newline or end of string\".",
            "macro.cInlineImg" to "# Встроить изображения в страницу экрана чтения как URI data:.\n" +
            "# ПРЕДУПРЕЖДЕНИЕ z2-view ничего не берёт из сети (JavaScript и загрузки выключены), поэтому\n" +
            "#   невстроенное изображение просто не появляется. 4 МБ на всю страницу.",
            "macro.cImgLoop" to "# Только документ с изображениями читается построчно (чтобы вызывать z2-img на месте)",
            "macro.mdBody.mUsageHint" to "см. md.sh -h",
            "macro.mdBody.mNoTmp" to "не удалось создать временную папку",
            "macro.mdBody.mUnreadable" to "файл не читается:",
            "macro.mdBody.mEmpty" to "нечего читать",
            "macro.mWidthNum" to "-w требует число",
            "macro.mNoDir" to "не удалось создать папку, куда его положить",
            "macro.mConvFail" to "преобразование не удалось",
            "macro.mNoView" to "здесь нет z2-view (приложение нужно обновить). HTML лежит в:",
            "macro.mImgLabel" to "[изображение]",
            "menu.noApps" to "(приложения не найдены)",
            "menu.cat.AudioVideo" to "Аудио и видео",
            "menu.cat.Development" to "Разработка",
            "menu.cat.Graphics" to "Графика",
            "menu.cat.Game" to "Игры",
            "menu.cat.Network" to "Интернет",
            "menu.cat.Office" to "Офис",
            "menu.cat.System" to "Система",
            "menu.cat.Utility" to "Стандартные",
            "menu.cat.Other" to "Другое",
            "menu.usage" to "использование: z2menu [list]   (без аргументов: XML pipe-меню openbox)",
            "reminderView.labels" to "Напоминания|Добавить|Удалить|Содержание|Дата и время|Повтор|Один раз|Каждый день|По будням|Каждую неделю (выбранный день)|Текст расписания (необязательно; заменяет дату и повтор)|Запланированные|Повторяющиеся|Уведомлённые|Напоминаний нет|Удалить это напоминание и его ожидающие уведомления?",
            "rssFeeds.rssFeedsLabel" to "Подписки",
            "run.errMsg" to "z2run: Xvnc :${d}{DISPLAY_NUM} не запустился. См. /tmp/z2run-z2gui-${d}{DISPLAY_NUM}.log.",
            "run.usage" to "использование: z2run [<GUI-приложение> [аргументы...]]   запускает GUI-приложение и открывает его GUI-вкладку (без аргументов: только открывает GUI-вкладку)",
            "scan.mNoPm" to "z2scan: не найден поддерживаемый менеджер пакетов (apk/apt-get/pacman).",
            "scan.mInstalling" to "z2scan: установка",
            "scan.mInstallFail" to "z2scan: не удалось установить",
            "scan.mRemoteBlocked" to "z2scan: удалённая цель отклонена. Проверяйте только localhost или передайте --allow-remote для цели, которую вам разрешено проверять.",
            "scan.mRemoteWarn" to "z2scan: ПРЕДУПРЕЖДЕНИЕ сканирование удалённого хоста. Сканируйте только системы, которые вам явно разрешено проверять.",
            "scan.mNoLynis" to "z2scan: lynis не найден; используется встроенная самодиагностика (\"z2scan self\"). Установите его через \"z2scan setup\".",
            "scan.mNoCve" to "z2scan: сканер CVE (trivy/grype) не найден. Установите trivy или grype и попробуйте снова.",
            "scan.mSelfHead" to "== самодиагностика z2scan (это устройство / localhost) ==",
            "scan.mUidRoot" to "работает с uid 0 (учтите: proot/z2root даёт поддельный root)",
            "scan.mPubPort" to "TCP-порт слушает на всех интерфейсах (не только localhost), порт",
            "scan.mSshdEmpty" to "sshd_config разрешает вход с пустым паролем (PermitEmptyPasswords yes)",
            "scan.mSshdPass" to "sshd_config включает вход по паролю (PasswordAuthentication yes); ключ надёжнее",
            "scan.mSshdRoot" to "sshd_config разрешает вход под root (PermitRootLogin yes)",
            "scan.mKeyPerm" to "у ~/.ssh/authorized_keys слишком широкие права, режим",
            "scan.mSshDir" to "у ~/.ssh слишком широкие права, режим",
            "scan.mWorldWrite" to "найдены файлы, доступные на запись всем (показано до 20):",
            "scan.mSuid" to "есть бинарные файлы SUID (для сведения; при proot/z2root root поддельный):",
            "scan.mPath" to "PATH содержит пустой элемент или \".\" (текущая папка в PATH опасна)",
            "scan.mFound" to "находки:",
            "scan.mClean" to "явных проблем не найдено.",
            "scan.mSaved" to "z2scan: эталон сохранён:",
            "scan.mSaveFail" to "z2scan: не удалось записать эталон:",
            "scan.mNoBase" to "z2scan: эталона пока нет. Выполните один раз \"z2scan self --save\", чтобы записать текущее состояние.",
            "scan.mNoChange" to "[ OK ] изменений с эталона нет.",
            "scan.mAdded" to "== новое с эталона ==",
            "scan.mRemoved" to "== исчезло с эталона ==",
            "scan.mCleared" to "z2scan: эталон удалён.",
            "scan.mLangDiff" to "z2scan: ПРЕДУПРЕЖДЕНИЕ эталон сохранён на другом языке, поэтому всё будет выглядеть изменённым. Сохраните его снова через \"z2scan self --save\".",
            "scan.langTag" to "ru",
            "scan.usageText" to """
        z2scan - проверка уязвимостей этого устройства / localhost (защитная, данные никуда не уходят).

        По умолчанию сканируется только localhost. Сканеры ставятся из официальных пакетов
        вашего дистрибутива (nmap/lynis/trivy); ничего не встроено, и результаты остаются локально.

          z2scan self [--save]         встроенная самодиагностика (без внешних инструментов): открытые порты,
                                       настройка sshd, права ключей SSH, запись для всех/SUID, PATH.
                                       --save также сохраняет результат как эталон.
          z2scan diff [--quiet]        снова выполняет самодиагностику и показывает только изменения
                                       с эталона. Выходит с 1, когда есть новое,
                                       поэтому сразу подключается к z2-when. --quiet вообще
                                       ничего не печатает, когда ничего не изменилось.
          z2scan baseline [clear]      показывает сохранённый эталон (или удаляет его)
          z2scan setup                 устанавливает сканеры (nmap, lynis) через apk/apt-get/pacman
          z2scan net [--allow-remote] [target]
                                       TCP-сканирование nmap. Цель по умолчанию - 127.0.0.1.
                                       Нелокальная цель требует --allow-remote.
          z2scan host                  аудит хоста через lynis (если нет - "self")
          z2scan cve                   поиск известных CVE в rootfs через trivy/grype, если они есть

        Сканируйте только системы, которые вам явно разрешено проверять.
    """.trimIndent(),
            "translationMacro.description" to "Переводит текст командой, установленной отдельно.",
            "translationMacro.missing" to "Команда trans не установлена в этой локальной среде. Установите свой инструмент перевода сами и попробуйте снова. Ничего не скачивается автоматически.",
            "translationMacro.network" to "Текст для перевода отправляется во внешнюю службу, которую использует ваш инструмент. Действуют её условия и доступность сети.",
            "translationSetup.setup" to "Откройте терминал в той же локальной среде Linux, сами выполните команду ниже, затем попробуйте перевод снова.",
            "translationSetup.alpineRepo" to "Если пакет не найден, включите репозиторий community той же версии Alpine в /etc/apk/repositories.",
            "translationSetup.ubuntuRepo" to "Если пакет не найден в Ubuntu, включите её репозиторий universe и попробуйте снова.",
            "translationSetup.unknown" to "Дистрибутив не распознан. Выберите команду для своей локальной среды Linux:",
            "voice.head" to """# voice.sh — приёмник «Голосовой команды»: то, что вы говорите, управляет музыкой, громкостью, таймерами, напоминаниями, погодой и не только.
#
# Подготовка (один раз):
#   sh ~/.z2term/macros/voice.sh setup    регистрирует 4 правила (Голосовая команда / Голосовая команда (заблокировано) / Голосовой таймер / Подсчёт шагов)
#   «Подсчёт шагов» только держит счётчик шагов запущенным для «сколько шагов сегодня»; сам ничего не запускает
#   затем говорите с плитки «Голосовая команда» в быстрых настройках или через цифрового помощника (долгое нажатие кнопки питания и т. п.)
#
# Из терминала:
#   voice.sh words                 открывает таблицу слов (~/.z2term/voice/words-<lang>.txt; добавляйте или меняйте фразы)
#   voice.sh try <фраза>           пробует фразу без голоса (например, voice.sh try следующая песня)
#   voice.sh listen                открывает экран прослушивания, говорите (как с плитки)
#   voice.sh lang [язык]           язык таблицы слов (voice.sh lang - показывает список)
#   voice.sh ai [off|codex|claude|agy]   использовать ИИ или нет (сначала выключен)
#   voice.sh model [имя]           модель ИИ (пусто = модель этого ИИ по умолчанию)
#   voice.sh setup / help
#
# ИИ сначала выключен. Даже включённый, к нему обращаются, только если начать с ключевого слова («ИИ», «вопрос» ...).
# Погода запрашивается у wttr.in, только если сказать «погода» (место: weather_city= в ~/.z2term/voice/config).
# Свои слова: «слова = команда» в ~/.z2term/voice/commands.txt (проверяются раньше таблицы слов)
# Имена для звонка: «имя номер» в ~/.z2term/voice/contacts.txt / журнал: ~/.z2term/voice/log.txt
# z2-run: sh ~/.z2term/macros/voice.sh setup""",
        )
    }

    // --- 行の並びで持つ文言 (t.lines("名前", …)) ---

    override val lineSets: Map<String, List<String>> by lazy {
        mapOf(
            "macro.watchBasic.1" to listOf(
                "# watch-basic.sh — стартовый макрос. Реагирует на то, что происходит на устройстве.",
                "# Ждёт приложение (z2-when), поэтому макрос не висит в фоне: выполняется один раз и останавливается.",
                "# Подготовка: Настройки -> «Обнаружение системных событий» включено",
                "# z2-run: z2-when 'event:power_*' run ~/.z2term/macros/watch-basic.sh   (гарнитура: второе правило с 'event:headset_*')",
            ),
            "macro.watchBasic.2" to listOf(
                "# Что произошло, приходит в Z2_WHEN_EVENT (z2-when events перечисляет имена).",
                "# Чтобы попробовать вручную:  Z2_WHEN_EVENT=power_connected sh ~/.z2term/macros/watch-basic.sh",
            ),
            "macro.watchBasic.3" to listOf(
                "[ -n \"${d}event\" ] || { echo \"Z2_WHEN_EVENT пуст. Чтобы попробовать вручную: Z2_WHEN_EVENT=power_connected sh ${d}0\"; exit 0; }",
            ),
            "macro.watchBasic.4" to listOf(
                "  power_connected)    z2-toast \"Зарядка началась\" ;;",
                "  power_disconnected) z2-toast \"Зарядка прекратилась\" ;;",
            ),
            "macro.batteryAlert.1" to listOf(
                "# battery-alert.sh — предупреждает о низком заряде, подстраиваясь под текущее состояние.",
                "# Через z2-state узнаёт, включён ли экран: если да - тост, если нет - уведомление.",
                "# Подготовка: Настройки -> «Обнаружение системных событий» включено",
                "# z2-run: z2-when battery:below=20 run ~/.z2term/macros/battery-alert.sh",
                "",
                "# z2-when передаёт уровень; иначе z2-state, так что работает и вручную.",
            ),
            "macro.batteryAlert.2" to listOf(
                "# Во время зарядки ничего не говорить (заряд на самом деле не падает)",
            ),
            "macro.batteryAlert.3" to listOf(
                "  z2-toast \"Батарея ${d}{level}%\"",
                "else",
                "  z2-notify -h \"Батарея садится\" \"Осталось ${d}{level}%\"",
            ),
            "macro.dailyReport.1" to listOf(
                "# daily-report.sh — каждое утро зачитывает батарею и подключение.",
                "# z2-run: z2-when time:daily=07:00 run ~/.z2term/macros/daily-report.sh",
                "# Будит системный будильник, поэтому срабатывает и в Doze (может опоздать на несколько минут).",
                "# Не зависит от переключателей обнаружения.",
            ),
            "macro.dailyReport.2" to listOf(
                "if [ \"${d}(z2-state wifi)\" = \"true\" ]; then net=Wi-Fi; else net=мобильная; fi",
                "z2-say \"Доброе утро. Заряд батареи ${d}{level} процентов, сеть ${d}{net}\"",
            ),
            "macro.otpClip" to listOf(
                "# otp-clip.sh — копирует одноразовый код из уведомлений, затем стирает его через",
                "# TTL секунд, если в буфере обмена всё ещё то же значение.",
                "# Подготовка: Настройки -> «Обнаружение уведомлений» включено + дайте системе доступ к уведомлениям",
                "# z2-run: z2-when notify:otp run ~/.z2term/macros/otp-clip.sh",
                "# ⚠ Android 15+ может скрывать коды в секретных уведомлениях. Для надёжного пути используйте",
                "#    вариант с SMS (otp-sms.sh) — текст SMS никогда не скрывается.",
            ),
            "macro.otpSms" to listOf(
                "# otp-sms.sh — копирует одноразовый код из полученных SMS, затем стирает его через",
                "# TTL секунд, если в буфере обмена всё ещё то же значение.",
                "# Вариант otp-clip.sh для SMS. В отличие от уведомлений, текст SMS никогда не",
                "# скрывается защитой секретных уведомлений (Android 15+) и доступен даже на заблокированном телефоне.",
                "# Подготовка: Настройки -> «Обнаружение SMS» включено + дайте системе разрешение на SMS",
                "# z2-run: z2-when sms:otp run ~/.z2term/macros/otp-sms.sh",
            ),
            "macro.unknownCall" to listOf(
                "# unknown-call.sh — показывает уведомление, чтобы копировать номера из уведомлений о звонках.",
                "# Его кнопка «Копировать» кладёт номер в буфер обмена (почему ждём нажатия - см. ниже).",
                "# Подготовка: Настройки -> «Обнаружение уведомлений» включено + дайте системе доступ к уведомлениям",
                "# z2-run: z2-when notify:category=call cooldown=20s run ~/.z2term/macros/unknown-call.sh",
                "#",
                "# Чтобы ловить и пропущенные звонки, зарегистрируйте второе правило (тот же скрипт, другая категория):",
                "#   z2-when notify:category=missed_call cooldown=20s run ~/.z2term/macros/unknown-call.sh",
            ),
            "macro.rss" to listOf(
                "# rss.sh — проверяет ленты и оставляет только новое, уведомлением и текстом.",
                "# В отличие от других примеров, этот **не** висит в фоне: он из разряда",
                "# «выполняется один раз от триггера по времени и останавливается».",
            ),
            "macro.rssOpen" to listOf(
                "# rss-open.sh — открывает собранное rss.sh, сначала новое, по статье на нажатие.",
                "# Появляется кнопкой макроса на виджете состояния, так что каждое нажатие открывает следующую.",
            ),
            "macro.remind" to listOf(
                "# remind.sh — напоминает уведомлением: один раз (через 30m, в 18:30) или",
                "# повторно (каждый день / по будням / каждую неделю). Срабатывает и при закрытом приложении (его будит",
                "# системный будильник; переключатели обнаружения не нужны). Откладывается кнопками уведомления.",
            ),
            "macro.qr" to listOf(
                "# qr.sh — превращает текст или файл в QR-код: рисует здесь или сохраняет как PNG.",
                "# Передайте что-то на другое устройство, не перепечатывая. Выполняется один раз, не висит в фоне.",
            ),
            "macro.md" to listOf(
                "# md.sh — читает здесь отформатированный файл Markdown или открывает его в приложении.",
                "# Заголовки, списки, таблицы, код, ссылки; изображения появляются на месте. Выполняется один раз, не висит в фоне.",
            ),
            "macro.cImportantTemplate" to listOf(
                "# По одной ленте или слову в строке, которые не должны утонуть (строки, начинающиеся с #, пропускаются).",
                "# Подойдёт часть URL или часть заголовка. Каждое совпадение получает своё уведомление.",
                "# например", "#example.org",
            ),
            "macro.usageUpdate" to listOf(
                "  update [имя|all]    привести установленные копии к встроенным (изменённые сначала сохраняются)",
                "  hold <имя>          оставить как есть (не обновлять и не напоминать)",
                "  unhold <имя>        больше не удерживать (список: ~/.z2term/macros/.hold)",
            ),
            "macro.usage" to listOf(
                "использование: z2-macro <подкоманда>",
                "  list                список встроенных примеров (с пометками новый / такой же / другой)",
                "  install <name|all>  копирует в ~/.z2term/macros/ (изменённая копия сохраняется, затем заменяется)",
                "  remove <name>       удаляет вашу копию встроенного примера (останавливается, если она отличается; -f - принудительно)",
                "  diff <name>         чем ваша копия отличается от встроенной (ваша слева)",
                "  show <name>         показывает скрипт",
                "  run <name>          выполняет здесь (Ctrl-C - остановить)",
                "  dir                 показывает, где лежат макросы",
                "  actions ...         макросы действий Android (z2-action --help)",
            ),
            "rssFeeds.labels" to listOf(
                "Подписки", "Добавить", "Статьи", "Изменить", "Удалить", "URL ленты",
                "Удалить эту подписку? Собранные статьи сохранятся.",
                "Изменения применятся при следующей проверке. Собранные статьи сохраняются.",
                "Подписок нет. Нажмите «Добавить», чтобы ввести URL RSS или Atom.",
                "Введите URL HTTP(S) без пробелов и учётных данных (не больше 2048 символов).",
                "Такая подписка уже есть.",
                "Эта подписка изменилась. Обновите список и попробуйте снова.",
                "Сохраняется другое изменение. Попробуйте снова.",
                "Назад", "Вперёд",
            ),
        )
    }

    // --- 文言ではない、言語ごとの値 (t.of("名前", …)。列の幅など) ---

    override val values: Map<String, Any> by lazy {
        mapOf(
            "macro.stCols2" to 18,
        )
    }
}

/** シェルの `$` (Kotlin のテンプレートと衝突しないように)。 */
private const val d = "\$"

/** [Z2ApiMsg] の Русский 版。上書きしていない文言は英語で出る。 */
private class ApiMsgRu(d: String) : Z2ApiMsg("ru", d) {

    override val fileHelp: String get() = "# z2-file pick [MIME] — выбрать документ; копирует его в HOME и печатает путь.\n# z2-file save FILE [MIME] — выбрать место назначения и сохранить копию.\n# Отмена считается ошибкой. До 512 MiB; выбор истекает через 5 минут."

    override val usbHelp: String get() = """
        |# z2-usb list              … список USB-устройств, подключённых к телефону
        |# z2-usb allow [номер]     … просит Android дать программам Linux пользоваться устройством
        |# Выполните allow один раз после подключения устройства. Разрешение действует до отключения.
    """.trimMargin()

    override val usbUsage: String get() = "использование: z2-usb list | z2-usb allow [номер|путь|VID:PID]"

    override val usbNoDevices: String get() = "К телефону не подключено ни одного USB-устройства."

    override val usbNeedSelector: String get() = "Подключено больше одного USB-устройства; укажите его номер из z2-usb list."

    override fun usbPermissionRequested(path: String): String = "Подтвердите доступ к USB на экране Android: $path"

    override fun usbAlreadyAllowed(path: String): String = "Доступ к USB уже разрешён: $path"

    override fun usbNotFound(selector: String): String = "USB-устройство не найдено: $selector"

    override val usbStateAllowed: String get() = "разрешено"

    override val usbStateNeedsAllow: String get() = "нужно разрешить"

    override val notifyHelp: String get() = """
        |# z2-notify [-h|-l] [-n NAME] [-c TEXT] [-b LABEL]... "заголовок" "текст"  /  z2-notify [-h|-l] "текст"
        |#   -h / --high / --banner : показывает баннером (всплывающим) вверху экрана
        |#   -l / --low / --quiet   : показывает тихо (без звука, вибрации и баннера)
        |#   -b <подпись>           : добавляет кнопку ответа (до 3). Нажатие на неё добавляет
        |#                            notify_action в ~/.z2term/events.jsonl
        |#                            ({"event":"notify_action","name":NAME,"action":LABEL})
        |#   -n <имя>               : идентификатор этого уведомления (чтобы различать ответы)
        |#   -c <текст>             : добавляет кнопку «Копировать», которая кладёт <текст> в буфер обмена.
        |#                            Используйте вместо z2-clip set, когда макрос работает в
        |#                            фоне: Android 10+ разрешает запись в буфер только приложению на переднем плане,
        |#                            поэтому z2-clip set, когда никто не смотрит, игнорируется.
    """.trimMargin()

    override val notifyUsage: String get() = "использование: z2-notify [-h|-l] [-n имя] [-c текст] [-b подпись]... <заголовок> [текст]"

    override val toastHelp: String get() = """
        |# z2-toast <сообщение> … короткое сообщение внизу экрана (тост).
        |# Исчезает само и ничего не оставляет. Используйте z2-notify, если оно должно остаться
        |# или нужна кнопка для нажатия.
    """.trimMargin()

    override val qrHelp: String get() = """
        |# z2-qr … открывает QR-инструменты с уже сканирующей камерой.
        |# После сканирования кнопка открывает содержимое в его приложении (браузер, LINE и другие приложения,
        |# набор номера, почта, SMS, Wi-Fi, контакты, календарь). Само ничего не открывается.
        |# Поставьте его на плитку быстрых настроек или на боковую панель.
        |# z2-qr encode [-o FILE.png] [-p PIXELS] [-m MODULES] [-t] [TEXT] … создаёт QR-код.
        |#   Ничего не нужно устанавливать: кодирует приложение (тот же кодировщик, что на экране QR).
        |#   Без TEXT читает стандартный ввод. -o - куда идёт PNG
        |#   (по умолчанию ~/.z2term/qr/qr.png), путь печатается. -t вместо этого рисует его здесь
        |#   блочными символами. -p - целевой размер в пикселях (по умолчанию 600),
        |#   -m - тихая зона в модулях (по умолчанию 4). До 2000 байт.
    """.trimMargin()

    override val shareHelp: String get() = """
        |# z2-share <текст> … передаёт текст в меню «Поделиться» Android (отправить в другое приложение).
        |# --file FILE [FILE ...] : отправляет содержимое файлов (до 32 файлов, всего 512 MiB).
        |# Пути читаются в текущей локальной оболочке. -- включает режим текста. Копии старше 24 часов убираются при следующей отправке.
        |# Все аргументы становятся одним текстом. Приложение-получатель выбирается на экране,
        |# поэтому нужен человек — это не для макроса, работающего самостоятельно.
    """.trimMargin()

    override val viewHelp: String get() = """
        |# z2-view <file.html> [заголовок] … читает в z2term страницу, созданную здесь.
        |# Ни сервера, ни браузера: файл передаётся приложению и показывается как есть.
        |# По умолчанию JavaScript отключён. Используйте --interactive только для доверенного HTML.
        |# Ссылки http:// и https:// открываются в вашем обычном браузере.
        |# Тема телефона приходит переменными CSS (--z2-bg --z2-bg2 --z2-fg --z2-dim
        |# --z2-line --z2-accent), так что страница, написанная с ними, следует цветам терминала.
        |# До 4 МБ. Изображения должны быть встроены (URI data:); удалённые не загружаются.
        |# --edge ПАНЕЛЬ:ЭЛЕМЕНТ отправляет в существующий элемент type=view боковой панели.
        |# --controls FILE.json - для форм и общих действий, которыми управляет установленный макрос.
        |# Элементы просмотра по умолчанию обновляются вручную. view-refresh=auto выполняет run= при открытии; z2-view возвращает к этому элементу.
        |# - или канал (ls -l | z2-view) читает стандартный ввод. Текст, не начинающийся с <, показывается
        |# с автопереносом моноширинным шрифтом, коды цветов убираются; --text / --html выбирают явно.
        |# Щипок меняет размер текста; --pinch page вместо этого масштабирует всю страницу. --text-size 50..300 задаёт
        |# размер текста (в процентах) этой страницы. Оба действуют во весь экран; у элемента панели свои настройки.
        |# --no-refresh / --no-find скрывают кнопки «Обновить» / «Найти» во весь экран (по умолчанию показаны).
    """.trimMargin()

    override val viewUsage: String get() = "использование: z2-view [--edge ПАНЕЛЬ:ЭЛЕМЕНТ] [--controls FILE.json] [--text|--html] [--pinch text|page] [--text-size N] [--no-refresh] [--no-find] <file|-> [заголовок]"

    override val viewUnreadable: String get() = "z2-view: файл не читается:"
    override val sessionReplayAsk: String get() = "z2-session replay: записано при %s, эта вкладка %s. Экраны, рисуемые по координатам, могут поехать. Всё равно проиграть? [y/N] "
    override val sessionReplayResized: String get() = "z2-session replay: размер в записи менялся (%s); размер вкладки не менялся"
    override val sessionReplayMp4: String get() = "z2-session replay: экспорт идёт в фоне; уведомление о ходе исчезнет, когда он закончится"

    override val vncHelp: String get() = """
        |# z2-vnc [хост][:порт] … открыть экран VNC в новой вкладке (заранее ничего регистрировать не нужно).
        |#   Без аргументов открывает 127.0.0.1:5901 (экран :1 внутри телефона). Число меньше 100 — номер экрана (:1 = 5901).
        |#   Примеры: z2-vnc / z2-vnc :2 / z2-vnc 192.168.1.5:5900
        |#   Спрашивает пароль (если его нет, просто Enter). --password ТЕКСТ передаёт его; --no-password не спрашивает.
        |# ⚠ Если ввести во вкладке z2term, откроется новая вкладка. Из ssh и т. п. она открывается в фоне.
        |# ⚠ Ничего не сохраняется. Часто нужный экран добавьте в 📜 › Подключения — тогда он открывается одной кнопкой.
    """.trimMargin()

    override val vncUsage: String get() = "usage: z2-vnc [--password ТЕКСТ|--no-password] [хост][:порт]"

    override val vncBadPort: String get() = "z2-vnc: порт должен быть 1..65535 (меньше 100 — номер экрана)"

    override val vncPrompt: String get() = "Пароль VNC (Enter, если нет): "

    override val openHelp: String get() = """
        |# z2-open <url|путь> … открывает приложением по умолчанию (https://… или /sdcard/…).
        |# Каким приложением открыть, решает Android; z2term только передаёт.
        |# Путь - это путь на **телефоне** (/sdcard/…), а не внутри дистрибутива.
    """.trimMargin()

    override val imgHelp: String get() = """
        |# z2-img [-w COLS] [-r ROWS] [--clear] [-f] <file|->… … рисует изображение в терминале.
        |#   PNG / JPEG / WebP / GIF / BMP. Передайте -, чтобы читать изображение из stdin.
        |#   -w <cols>  ширина в столбцах терминала (по умолчанию: вписать в терминал)
        |#   -r <rows>  высота в строках терминала (с -w размер используется как есть)
        |#   --clear    убирает все нарисованные до сих пор изображения
        |#   -f         отправляет, даже если stdout - не терминал
        |# ⚠ Изображения появляются только во вкладке z2term или в терминале, понимающем протокол
        |#   графики kitty. В других местах (через ssh, в пейджере) получатся бессмысленные символы.
        |# ⚠ Пропорции предполагают, что ячейка вдвое выше своей ширины. Если изображение
        |#   выглядит сплющенным, поправьте: Z2_IMG_ASPECT=0.45 z2-img photo.jpg (меньше = выше).
    """.trimMargin()

    override val imgUsage: String get() = "использование: z2-img [-w cols] [-r rows] [--clear] [-f] <file|->..."

    override val imgNoFile: String get() = "не удалось прочитать файл:"

    override val imgNotTty: String get() = "stdout - не терминал, поэтому ничего не отправлено (-f отправит всё равно)."

    override val imgNoSize: String get() = "не удалось прочитать размер в пикселях; рисую квадратом:"

    override val qrUsage: String get() = "использование: z2-qr  |  z2-qr encode [-o FILE.png] [-p PIXELS] [-m MODULES] [-t] [TEXT]"

    override val qrEncodeFailed: String get() = "z2-qr: не удалось создать код (текст слишком длинный? до 2000 байт)"

    override val clipHelp: String get() = """
        |# z2-clip get        … печатает буфер обмена в stdout
        |# z2-clip set [text] … кладёт текст (или stdin, если не указан) в буфер обмена
        |# ⚠ Android 10+ разрешает трогать буфер обмена только приложению на переднем плане (или используемому
        |#   способу ввода). Из фонового макроса это молча игнорируется,
        |#   поэтому используйте z2-notify -c <текст>: он добавляет кнопку «Копировать», которая работает всегда.
    """.trimMargin()

    override val batteryHelp: String get() = "# Печатает уровень / состояние зарядки в JSON ({\"level\":N,\"charging\":bool})."

    override val usageHelp: String get() = "# z2-usage [24]          расход батареи и процессора по часам\n# z2-usage days [14]     по дням\n# z2-usage YYYY-MM-DD    один день по часам\n# Те же данные, одна строка на час: ~/.z2term/usage.jsonl"

    override val vibrateHelp: String get() = "# z2-vibrate [ms]  (по умолчанию 200ms)"

    override val editHelp: String get() = "# z2-edit <file>      … правит текстовый файл в редакторе z2term (простое поле текста; «Сохранить» перезаписывает его)"

    override val sayHelp: String get() = "# z2-say <текст>      … произносит через TTS устройства (без аргумента читает stdin)"

    override val torchHelp: String get() = "# z2-torch on|off|toggle|status  (по умолчанию toggle). status читает состояние Android, включая внешние изменения (on/off)."

    override val shotHelp: String get() = "# z2-shot [free|rect|oval]  … снимает только обведённую часть (по умолчанию free). Нужны Android 11 и z2term Android actions."

    override val recHelp: String get() = """
        |# z2-rec start [-a none|internal|mic] [-t СЕКУНДЫ]
        |# z2-rec stop [-o ФАЙЛ]
        |# z2-rec status
        |#   Записывает экран в MP4 в папку Movies/z2term. Android спрашивает разрешение при каждом запуске;
        |#   start возвращается, когда запись уже идёт (код 1 при отказе).
        |#   -a internal  записывать и звук телефона (приложения, запретившие захват, останутся без звука)
        |#   -a mic       записывать и микрофон (по умолчанию: none, без звука)
        |#   -t СЕКУНДЫ  остановиться и сохранить самостоятельно через это время
        |#   stop выводит путь к файлу. -o переносит видео в ФАЙЛ (или в папку).
        |#   Кнопка «Стоп» в уведомлении тоже сохраняет. status выводит JSON; "last" — последний файл.
        |#   z2-rec start && my-demo.sh; z2-rec stop -o ~/demo.mp4
    """.trimMargin()

    override val recUsage: String get() = "использование: z2-rec start [-a none|internal|mic] [-t СЕКУНДЫ]  |  stop [-o ФАЙЛ]  |  status"

    override val mediaHelp: String get() = "# z2-media play|pause|playpause|next|previous|stop  (по умолчанию playpause)"

    override val volumeHelp: String get() = "# z2-volume up|down|mute|unmute|N|N%   Громкость медиа. Печатает полученное текущее/максимум."

    override val sensorHelp: String get() = "# z2-sensor light|accel|proximity  (по умолчанию light). Читает одно значение и возвращает JSON."

    override val intentHelp: String get() = """
        |# z2-intent [-a ACTION] [-d URI] [-t MIME] [-p PKG] [-n PKG/CLS] [-c CATEGORY] [-f FLAGS]
        |#           [--es K V] [--ez K true|false] [--ei K N] [--broadcast|--service]
        |# Запускает любой Intent Android (по умолчанию startActivity). Первый аргумент, не являющийся параметром, - это ACTION.
        |# Свободное окно по умолчанию переиспользует задачу и границы системы. --reuse-task / --os-bounds по-прежнему принимаются.
        |# --bounds-only запрашивает границы 80% без ключей режима; не сочетается с --os-bounds.
        |# --no-scale отключает для этого запуска запрос уменьшенного свободного окна Motorola.
        |# -p PKG само по себе запускает это приложение. --window full|freeform|split|ask выбирает запрос запуска (нужна поддержка системы).
        |# --profile N открывает приложение (-p/-n) в другом профиле, например рабочем. Без разделённого экрана. N есть в команде, которую боковая панель сохраняет для этого приложения.
    """.trimMargin()

    override val stateHelp: String get() = """
        |# z2-state            … текущее состояние устройства полностью, в JSON
        |# z2-state <ключ>     … только это значение, как есть (сразу подходит для проверки)
        |# ключи: screen(on/off) locked idle charging plug(ac/usb/wireless/none) level temp(C)
        |#       wifi ssid ringer(normal/vibrate/silent) airplane headset bt_audio volume volume_max
        |# например [ "${d}(z2-state charging)" = "true" ] && echo заряжается
    """.trimMargin()

    override val askHelp: String get() = """
        |# z2-ask [-t SEC] [-H HINT] [-d DEFAULT] <вопрос>
        |#   Задаёт человеку вопрос и печатает ответ в stdout.
        |#   Вопрос приходит уведомлением с **полем ответа**, поэтому можно
        |#   ответить из шторки уведомлений, не открывая приложение (спрашивать может
        |#   и фоновый макрос).
        |#   -t <сек>   сколько ждать ответа (по умолчанию 300 = 5 мин)
        |#   -H <hint>  подпись в поле ответа
        |#   -d <текст> предлагаемый ответ (показывается в уведомлении)
        |# Если смахнуть уведомление без ответа или выйдет время, выход будет с ненулевым кодом
        |# и ничего не напечатается — так что можно писать «или отказаться»:
        |#   name=${d}(z2-ask "Имя ветки?") || exit 1
        |# Сравните с z2-notify -b <подпись>, где можно выбрать только подготовленные вами варианты.
    """.trimMargin()

    override val askUsage: String get() = "использование: z2-ask [-t сек] [-H подсказка] [-d по_умолчанию] <вопрос>"

    override val listenHelp: String get() = """
        |# z2-listen [-w WORD,WORD,...] [-l LANG]
        |#   Печатает в stdout то, что вы говорите. Распознавание работает **только на устройстве**; ваш голос
        |#   никогда не уходит в сеть. Нужны Android 12+ и распознавание речи на устройстве
        |#   (для вашего языка - его офлайн-данные речи).
        |#   Говорите, когда z2term на экране (Android даёт микрофон только приложению на экране).
        |#   Останавливается, когда вы замолкаете. В первый раз запрашивается доступ к микрофону.
        |#   -w <слова> принимает только эти слова (через запятую) и печатает услышанное.
        |#               Проверяются все гипотезы распознавателя, а не только лучшая.
        |#   -l <язык>  язык распознавания (например, ru-RU, en-US; по умолчанию: язык устройства)
        |# Выход: 0 = готово / 1 = ничего не услышано или ни одного из слов / 2 = недоступно (причина в stderr)
        |#   cmd=${d}(z2-listen -w "next,stop") || exit
    """.trimMargin()

    override val listenUsage: String get() = "использование: z2-listen [-w слово,слово,...] [-l язык]"

    override val listenPrompt: String get() = "Говорите… (остановится, когда замолчите)"

    override val listenNeedsAndroid12: String get() = "z2-listen требует Android 12 или новее (раньше распознавание не могло оставаться на устройстве)."

    override val listenBusy: String get() = "Уже слушает (работает другой z2-listen)."

    override val listenEngineBusy: String get() = "Распознавание речи устройства занято (возможно, им пользуется другое приложение). Попробуйте позже."

    override val listenEngineStuck: String get() = "Распознавание речи не отвечает. Если это повторяется, принудительно остановите приложение распознавания устройства (например, Android System Intelligence) в Настройки Android › Приложения."

    override val listenStopped: String get() = "Прослушивание остановлено."

    override val listenNoOnDevice: String get() = "На этом устройстве нет встроенного распознавания речи. z2-listen никогда не отправляет ваш голос в сеть, поэтому здесь работать не может."

    override val listenNoPermission: String get() = "Доступ к микрофону не разрешён. Снова выполните z2-listen, когда z2term на экране, чтобы появился запрос, или разрешите его в настройках Android."

    override val listenNotShown: String get() = "Выведите z2term на экран и попробуйте снова (Android даёт микрофон только приложению на экране)."

    override val listenNoMic: String get() = "Не удалось воспользоваться микрофоном (z2term ушёл с экрана или другое приложение записывает)."

    override val listenNoLanguage: String get() = "Данные речи для этого языка на устройстве не установлены. Скачайте их в настройках голосового ввода устройства (офлайн-распознавание речи)."

    override val listenNoSpeech: String get() = "Ничего не услышано."

    override val listenTimedOut: String get() = "Время вышло."

    override fun listenNoMatch(heard: String): String = "Ни одного из слов (услышано: $heard)"

    override fun listenFailed(code: Int): String = "Распознавание речи не удалось (ошибка $code)."

    override val screenHelp: String get() = """
        |# z2-screen wake
        |# z2-screen keepon <N|Ns|Nm|Nh> … не даёт экрану гаснуть самому в течение этого времени
        |# z2-screen keepon off          … возвращает сразу, не дожидаясь окончания
        |# z2-screen status              … текущее состояние в JSON
        |#   (allowed / keepon / timeout_ms / until / remaining_sec / original_ms)
        |# Меняет настройку «тайм-аут экрана» всей системы, поэтому действует и когда приложение
        |# в фоне. Это НЕ удержание экрана с панели инструментов, которое действует, только пока
        |# приложение на экране, — его это не трогает.
        |# Исходное значение запоминается и всегда записывается обратно по окончании (даже если приложение
        |# завершат или устройство перезагрузится). Не больше 24h за раз.
        |# Нужно «изменение системных настроек» (Настройки > тайм-аут экрана > разрешить).
        |# например, z2-screen keepon 1h; make; z2-screen keepon off
    """.trimMargin()

    override val screenUsage: String get() = "использование: z2-screen keepon <N|Ns|Nm|Nh> | keepon off | status | wake"

    override val tileHelp: String get() = """
        |# z2-tile set <1-$tiles> <macro.sh | команда...> [--off <команда...>] [-l <подпись>] [-i <рисунок>]
        |#                           … ставит что-то на плитку быстрых настроек 1-$tiles
        |# z2-tile add <1-$tiles>         … просит поставить эту ячейку на панель (Android 13+)
        |# z2-tile list              … $tiles ячеек в TSV (ячейка / подпись / команда; "-" = пусто)
        |# z2-tile clear <1-$tiles|all>   … очищает ячейку
        |#
        |# Что назначать
        |#   Либо **имя файла макроса** в ~/.z2term/macros/, либо **команду**, которая выполняется как
        |#   написана, — что именно, понятно по имени.
        |#   Макрос может принимать аргументы ("remind.sh ask"): первое слово решает, макрос ли
        |#   это, остальное передаётся ему. У двух ячеек с одним макросом одинаковая
        |#   подпись, поэтому дайте им -l.
        |#   Команда выполняется с Z2_TILE=<ячейка> (и Z2_TILE_MACRO для макроса) в окружении.
        |#   ⚠ Имя, оканчивающееся на .sh и отсутствующее в ~/.z2term/macros/, здесь отклоняется — как
        |#     команда оно искалось бы в PATH (куда папка макросов не входит),
        |#     и плитка ничего бы не делала, сообщая об этом только в tile/run.log.
        |#
        |# Что делает нажатие
        |#   Одно нажатие запускает, следующее останавливает (как кнопки виджета).
        |#   Пока выполняется, плитка выглядит «активной» (цвет - акцент системы, не наш).
        |#   С --off у вас **две команды**: нажатие переключает между ними, и плитка
        |#   выглядит «активной», пока включено. Используйте, когда выключение - отдельная команда
        |#   (z2-torch on / off).
        |#   Обычные пары запоминают успешные переключения. Прямые назначения z2-torch следуют
        |#   тому, что видит Android, включая внешние изменения. z2-screen keepon следует своей действительно активной настройке.
        |#
        |# Поставить на панель
        |#   На Android 13+ `set` сразу спрашивает, ставить ли плитку на панель, и
        |#   в этом окне **только что назначенные имя и значок**. Если отказаться, ничего не ставится.
        |#   Ячеек ровно $tiles: число зафиксировано в манифесте и не может расти
        |#   во время работы. Ячейки без назначения вообще не появляются на экране правки,
        |#   так что $tiles ячеек ничего не стоят.
        |#   ⚠ Появляется, только пока z2term на переднем плане, и по одной — макрос,
        |#     назначающий две ячейки подряд, спросит только о первой. Для остальных
        |#     используйте затем z2-tile add <ячейка>.
        |#   ⚠ Ставить плитку - всё равно ваше решение — Android не даёт приложению самому ставить туда
        |#     свои плитки. На экране правки (карандаш) панели быстрых настроек ищите
        |#     **z2term <ячейка>**.
        |#   ⚠ Этот список показывает имя и значок из манифеста, а не назначенные (Android не может
        |#     менять их во время работы), поэтому z2-tile list подскажет, какой номер какой.
        |#
        |# Рисунок (-i)
        |#   Ячейка сама получает подходящий значок, если имя его выдаёт (remind.sh -> часы),
        |#   а z2-icon заменяет его на что угодно — после этого его больше не трогают.
        |#   -i задаёт рисунок **до** появления этого окна, так что одна строка решает
        |#   имя и значок вместе (z2-icon sample перечисляет доступные имена).
        |#   ⚠ Неизвестное имя отклоняется **до любого назначения** — ячейку, заданную, но
        |#     с неверным рисунком, заметить труднее, чем незаданную.
        |#
        |# например, z2-tile set 1 backup.sh
        |#      z2-tile set 2 'z2-screen keepon 1h' -l "экран не гаснет"
        |#      z2-tile set 3 z2-torch on --off z2-torch off -l фонарик
        |#      z2-tile set 4 backup.sh -l копия -i sync
    """.trimMargin()

    override val tileUsage: String get() = "использование: z2-tile set <1-$tiles> <macro.sh|команда...> [--off <команда...>] [-l подпись] " +
                "[-i рисунок] | add <1-$tiles> | list | clear <1-$tiles|all>"

    override fun tileNoSuchIcon(name: String): String = "z2-tile: такого рисунка нет: $name (список - z2-icon sample). Ничего не назначено."

    override fun tileAddEmpty(n: Int): String = "z2-tile: в ячейке $n пока ничего нет (сначала назначьте: z2-tile set $n <...>)"

    override val tileAddUnsupported: String get() = "z2-tile: здесь нельзя попросить добавить плитку (нужен Android 13, z2term на переднем плане). " +
                "Ячейка назначена — поставьте её на экране правки (карандаш) панели быстрых настроек."

    override val tileAddAsked: String get() = "Android попросили добавить плитку — ответьте в окне. " +
                "(Ничего не появилось? Поставьте её на экране правки.)"

    override val iconHelp: String get() = """
        |# Заменяет значки строки состояния и плиток быстрых настроек вашим пиксельным рисунком.
        |#
        |# Начните отсюда
        |#   z2-icon pick 1     ... выбрать рисунок из списка и поставить его на плитку 1
        |#   z2-icon list       ... что сейчас в каждой ячейке ("-p" показывает и рисунки)
        |#
        |# Что означает <цель>
        |#   notify    значок каждого уведомления этого приложения (в строке состояния)
        |#   1-$tiles      ячейка плиток быстрых настроек - тот же номер, что у z2-tile
        |#
        |# Поставить рисунок
        |#   pick <цель>              показать список и выбрать по номеру (проще всего)
        |#   sample <цель> <имя>      когда имя уже известно
        |#   edit <цель>              нарисовать или поправить текущий в ${d}EDITOR
        |#   set <цель> <файл>        прочитать из файла ("-" для stdin)
        |#   auto <1-$tiles|all>          снова выбрать по тому, что выполняет плитка
        |#   clear <цель|all>         вернуть встроенный значок
        |#
        |# Мелкость сетки
        |#   grid                     размер новых рисунков
        |#   grid <$grids>          задать его ($grid, если не менять)
        |#   scale <цель> <$grids>    перенести рисунок <цели> на эту сетку
        |#                            (заодно вдвое уменьшая ступеньки диагоналей). **Даёт
        |#                            место рисовать мельче** - готовый значок и так
        |#                            сглаживается, ради этого делать не нужно.
        |#
        |# Хранить свои рисунки в списке
        |#   save <цель> <имя>        назвать то, что стоит на <цели>, и добавить в список
        |#   sample                   список для выбора (номер / имя /
        |#                            "builtin" = встроенный, "mine" = сохранён вами)
        |#   sample <имя>             показать этот рисунок
        |#   forget <имя>             убрать свой рисунок из списка (то, что уже
        |#                            стоит на цели, остаётся)
        |#
        |# Как рисовать
        |#   Это сетка символов. "." "" "0" "-" "_" оставляют точку пустой, любой другой символ
        |#   её закрашивает, так что берите тот, что вам лучше видно. Пустое место вокруг
        |#   рисунка игнорируется - он центрируется, заполнять каждую строку
        |#   точно не нужно. Сетка - $grids ("z2-icon grid").
        |#   ⚠ Большая сетка не делает значок больше. Заполняйте сетку, иначе рисунок
        |#     выйдет меньше заменённого.
        |#
        |# Полезно знать
        |#   ⚠ Передаётся только форма. Android красит эти значки одним своим цветом
        |#     (плитки меняют цвет между активной и неактивной), так что выбирать цвет нечего.
        |#   ⚠ **Контур на выходе сглаживается.** Рисунок на $grid точках
        |#     всё равно выглядит гладким на плитке (её рисуют гораздо крупнее строки состояния),
        |#     так что в повседневной работе сетка не помеха. 48 / 64 нужны, когда **вы**
        |#     хотите рисовать мельче. "show" показывает рисунок как вы его сделали; на плитке он глаже.
        |#   ⚠ Плитка сама получает рисунок, когда имя его выдаёт ("z2-tile set 1
        |#     remind.sh" ставит часы). То, что задано здесь, важнее и больше не трогается
        |#     — "z2-icon auto 1" возвращает эту ячейку автоматическому выбору.
        |#   ⚠ Два значка изменить нельзя: на экране **правки** быстрых настроек (откуда
        |#     перетаскивают плитки) и значок лаунчера. Android фиксирует их при установке.
        |#
        |# например, z2-icon pick 1               выбрать рисунок ячейки 1
        |#      z2-icon edit 1              перерисовать самому
        |#      z2-icon save 1 my-face      назвать этот рисунок и добавить в список
        |#      z2-icon sample 3 my-face    поставить тот же рисунок на ячейку 3
        |#      z2-icon grid 64             отныне рисовать новые на сетке 64x64
        |#      z2-icon scale 1 48          перевести ячейку 1 на сетку 48x48, чтобы рисовать мельче
        |#      z2-icon list -p             проверить, что где стоит, с рисунками
        |#      z2-icon clear notify        вернуть значок уведомлений
    """.trimMargin()

    override val iconUsage: String get() = "использование: z2-icon pick <notify|1-$tiles> | sample [имя|цель имя] | " +
                "edit <notify|1-$tiles> | set <notify|1-$tiles> [файл|-] | " +
                "save <notify|1-$tiles> <имя> | forget <имя> | " +
                "show <notify|1-$tiles> | auto <1-$tiles|all> | clear <notify|1-$tiles|all> | " +
                "grid [$grids] | scale <notify|1-$tiles> <$grids> | list [-p]"

    override val iconNoSuchFile: String get() = "файл не найден:"

    override val iconEditUnchanged: String get() = "без изменений."

    override val iconPickPrompt: String get() = "номер (или имя), пусто - отмена: "

    override val iconPickCancelled: String get() = "отменено."

    override val iconNoEditor: String get() = "редактор не найден. Задайте ${d}EDITOR или используйте: z2-icon set <цель> <файл>"

    override val tileNoSuchMacro: String get() = "этого макроса нет в ~/.z2term/macros/ (чтобы выполнить как команду, укажите полный путь):"

    override val notiHelp: String get() = """
        |# z2-noti trace start [пакет] / trace dump / trace stop
        |# Трассировка: сначала включите перехват; 5 минут, последние 128 событий, только в памяти.
        |# Типы полей и длины в UTF-16, никогда - значения текста. dump/stop возвращают JSON; start сбрасывает.
        |# z2-noti list  … уведомления, показанные сейчас, в TSV
        |#                 (ключ / пакет / имя приложения / заголовок / текст)
        |# Только чтение. Способа нажать или смахнуть уведомление намеренно нет:
        |# это нажимало бы и кнопки оплаты и отправки в других приложениях.
        |# Нужен доступ к уведомлениям (Настройки > Разрешения и уведомления).
        |# См. также: z2-when notify:otp / notify:pkg=<часть> / notify:contains=<часть>
    """.trimMargin()

    override val notiUsage: String get() = "использование: z2-noti list | trace start [пакет] | trace dump | trace stop"

    override val alarmHelp: String get() = """
        |# z2-alarm at HH:MM[:SS] [имя]      … один раз в ближайшие HH:MM (завтра, если уже прошло)
        |# z2-alarm daily HH:MM[:SS] [имя]   … каждый день в HH:MM
        |# z2-alarm in <N|Ns|Nm|Nh> [имя] … один раз, через N секунд/минут/часов
        |# z2-alarm list                … что запланировано (JSON; "exact" показывает точность)
        |# z2-alarm cancel <id|имя|all> … отменить
        |# При срабатывании в ~/.z2term/events.jsonl добавляется строка {"event":"alarm","name":…}.
        |# Будит устройство и в Doze. "exact":true значит, что срабатывает минута в минуту;
        |# "exact":false значит, что Doze даёт окно только раз в 9-15 мин, поэтому телефон, оставленный
        |# с выключенным экраном, может опоздать на столько же. Отключение оптимизации батареи для этого приложения
        |# переводит в true (дополнительных разрешений не запрашивается).
    """.trimMargin()

    override val alarmNoDate: String get() = "z2-alarm: нет пригодной команды date"

    override val sessionHelp: String get() = """
        |# z2-session list                     … список вкладок (индекс / id / тип / метка / имя, TSV)
        |#   метки: * = на экране / ! = выполняется / ? = не запущена / @ = подключена из оболочки / - = другое
        |# z2-session new [имя]                … открывает вкладку терминала (печатает индекс и id)
        |# z2-session new --os <OS> [имя]       … открывает в этой ОС (id или начало имени: ubuntu / arch …)
        |# z2-session new --bg [имя]            … открывает позади видимой вкладки (экран не переключается)
        |# z2-session os                        … список установленных ОС (id / имя, TSV)
        |# z2-session send <вкладка> <текст>... … пишет текст в эту вкладку (не выполняя)
        |# z2-session send <вкладка> <текст> --enter … пишет, затем выполняет
        |# z2-session key <вкладка> <клавиша>... … отправляет **клавиши** в эту вкладку (C-c / M-x / F5 / Up …)
        |#   модификаторы: C- (Ctrl) и M- (Meta=Alt); сочетаются, как в C-M-a
        |#   особые: Up Down Left Right Home End PgUp PgDn Ins Del Tab S-Tab Enter Esc Space BS F1-F12
        |#   Клавиши с Shift вроде C-S-a отклоняются (терминал не различает Shift: те же байты, что у C-a)
        |# z2-session key <вкладка> --raw '\x1b[A' … всё остальное, байтами (\xHH \e \n \r \t \0)
        |# z2-session capture [вкладка] [--all] … снимает экран этой вкладки (--all включает историю)
        |# z2-session log [status] [вкладка]   … запись (⚪) этой вкладки: состояние, файл и настройки строками имя=значение
        |# z2-session log on [вкладка] [--опц значение]... … начать запись (как ⚪). Опции сначала меняют настройки
        |# z2-session log off [вкладка]        … остановить запись
        |# z2-session log set --опц значение... … только изменить настройки (лист двойного касания ⚪; общие для всех вкладок)
        |#   --dir <папка внутри ~>  --name <имя файла: {date} {tab}>  --time <формат даты: yyyy MM dd HH mm ss>
        |#   on|off: --auto (записывать новые вкладки) --scrollback (то, что уже было) --append (то же имя: дописывать)
        |#           --alt (полноэкранные программы) --raw (цвета и управляющие как есть) --mask (скрывать ключи) --timestamp (время в строке)
        |#           --replay (также запись .cast: время и изменения размера)
        |# z2-session log dryrun <file.cast> [--alt on|off] [--out file] … проигрывает .cast на невидимом экране, пишет ожидаемое содержимое журнала в <имя>.dryrun.txt и показывает отличия от прошлого результата
        |# z2-session replay <file.cast> [--speed N] [--max-wait sec] [-y] [--mp4|--gif [--width N] [--fps N] [--from sec] [--to sec] [--fit sec]] … проигрывает .cast в этой вкладке как записано (Ctrl+C останавливает). Лучше при записанном размере
        |# z2-session attach <вкладка>          … остаётся подключённым к этой вкладке и пишет в неё напрямую
        |#   выход - Ctrl+] (в любой момент) или ~. в начале строки (как в ssh)
        |#   ⚠ через SSH работает только Ctrl+]: ssh перед вами съедает ~. и закрывает сеанс SSH
        |#   пишите ~~ для буквального ~ в начале строки, ~ затем Ctrl+] для буквального Ctrl+]
        |#   во время подключения вкладка следует размеру ВАШЕГО окна; при выходе возвращается как было
        |# z2-session close <вкладка>           … закрывает эту вкладку (никогда последнюю)
        |# z2-session group [list]             … список групп (номер / id / имя / номера вкладок, TSV)
        |# z2-session group new <имя> [<вкладка>]... … создаёт группу из этих вкладок (печатает номер и id)
        |# z2-session group add <группа> <вкладка>... … добавляет вкладки в эту группу
        |# z2-session group remove <вкладка>... … убирает вкладки из их группы
        |# z2-session group delete <группа>    … распускает группу (вкладки остаются открытыми)
        |# z2-session group show <группа>      … показывает эту группу на экране
        |# z2-session group send <группа> <текст>... [--enter] … пишет текст во все вкладки терминала этой группы (не выполняя)
        |# z2-session group broadcast start <группа> [--on|--off] | on | off | stop | status … трансляция 📡: начать (показывает группу), включить/выключить отправку, завершить или вывести stop/off/on
        |# z2-session group broadcast tab <вкладка>... on|off … отметить / снять отметку с этих вкладок для трансляции (после start)
        |#   <группа> — номер из group list, id или имя группы. list показывает группу каждой вкладки в 6-м столбце
        |#
        |# <вкладка> - индекс из list, id или имя вкладки. "." или не указано = вкладка на экране.
        |# например, n=${d}(z2-session new build | cut -f1); z2-session send "${d}n" 'make -j2' --enter
    """.trimMargin()

    override val sessionUsage: String get() = "использование: z2-session list | os | new [--os <OS>] [имя] | send <вкладка> <текст>... [--enter] | " +
                "key <вкладка> <клавиша>... | key <вкладка> --raw <байты> | capture [вкладка] [--all] | " +
                "attach <вкладка> | close <вкладка> | group list|new|add|remove|delete|show|send | log [on|off|status|set]"

    override val keyNothing: String get() = "z2-session key: клавиши не указаны"

    override val keyRawEmpty: String get() = "z2-session key: --raw нужны байты для отправки"

    override val keyUnknown: String get() = "z2-session key: неизвестная клавиша (см. список в \"z2-session -h\"):"

    override val keyBadEscape: String get() = "z2-session key: не удаётся прочитать экранирование:"

    override fun keyShiftNotDistinguishable(asWritten: String, equivalentTo: String): String = "z2-session key: терминал не различает Shift, поэтому '$asWritten' дал бы " +
            "ровно те же байты, что '$equivalentTo'. Напишите '$equivalentTo', если вы это имели в виду."

    override fun attachNoSuchTab(target: String): String = "такой вкладки нет: '$target' (выполните \"z2-session list\", чтобы увидеть вкладки)"

    override val attachNotTerminal: String get() = "это вкладка GUI, у неё нет оболочки для подключения. Выберите вкладку терминала."

    override val attachNotStarted: String get() = "эта вкладка ещё не запускалась (в list помечена \"?\"). Откройте её один раз в приложении, затем подключайтесь."

    override val attachExited: String get() = "эта вкладка уже завершилась. Её экран ещё можно прочитать через \"z2-session capture\"."

    override val attachSelf: String get() = "это вкладка, в которой вы пишете. Подключение вкладки к самой себе бесконечно возвращает её вывод " +
            "как ввод, и пути назад нет. Выберите другую вкладку."

    override val attachLoop: String get() = "эта вкладка уже подключена обратно к этой, и они кормили бы " +
            "друг друга без конца. Сначала отключите одну (Ctrl+])."

    override val serverHelp: String get() = """
        |# z2-server list                … зарегистрированные серверы (индекс / id / состояние / метка / имя, TSV)
        |#   метки: * = включён / - = выключен
        |# z2-server start <сервер>      … запускает его как фоновый сервер (устройство остаётся доступным)
        |# z2-server stop <сервер>       … останавливает этот (остальные продолжают)
        |# z2-server status [<сервер>]   … состояние, pid, перезапуски и последний код выхода
        |# z2-server add <имя> <команда...> … регистрирует сервер в списке приложения (остановленным; запуск через start)
        |# z2-server remove <сервер> … останавливает и удаляет из списка
        |#
        |# <сервер> - индекс из list, id или имя, данное ему в приложении.
        |# Зачем это: демон, запущенный прямо из правила, работает ВНЕ рамок фоновых
        |# серверов (без WakeLock, без WifiLock, без службы переднего плана), поэтому перестаёт отвечать после
        |# выключения экрана. Запуск отсюда помещает его в эти рамки.
        |# например, z2-when wifi:connect run 'z2-server start sshd'
        |#      z2-when wifi:disconnect run 'z2-server stop sshd'
    """.trimMargin()

    override val serverUsage: String get() = "использование: z2-server list | start <сервер> | stop <сервер> | status [<сервер>] | add <имя> <команда...> | remove <сервер>"

    override val serverNotFound: String get() = "z2-server: такого сервера нет (см. \"z2-server list\"):"

    override val serverAmbiguous: String get() = "z2-server: имя подходит к нескольким серверам; используйте id из \"z2-server list\":"

    override val serverNone: String get() = "z2-server: серверов пока не зарегистрировано (добавьте в приложении: 📜 -> Серверы)."

    override val serverLowPowerWarn: String get() = "z2-server: учтите - включено энергосбережение, поэтому WakeLock/WifiLock не удерживаются. " +
            "Сервер может перестать отвечать при выключенном экране " +
            "(Настройки -> Автоматизация -> Защита фоновых процессов)."

    override val whenHelp: String get() = """
        |# z2-when <триггер> run <cmd...>       … регистрирует правило
        |#   триггеры: charge:start | charge:stop  (нужно включённое обнаружение)
        |#            battery:below=N | battery:above=N  (нужно включённое обнаружение)
        |#            battery:temp>N | battery:temp<N  … температура батареи (°C) пересекла N (нужно включённое обнаружение)
        |#            time:daily=HH:MM | time:at=HH:MM | time:every=Nm|Nh
        |#            time:cron='мин час день месяц день-недели'  (день-недели 0-7 / 0,7=воскресенье. В кавычках: там пробелы)
        |#            wifi:connect | wifi:disconnect | wifi:ssid=<имя>  (нужно включённое обнаружение)
        |#            net:online | net:offline  … появилось / пропало пригодное подключение
        |#            net:wifi | net:mobile | net:ethernet  … используемое подключение сменилось на это
        |#                                        (нужно включённое обнаружение; учитывает мобильные данные, не только Wi-Fi)
        |#            share:any | share:text | share:file | share:contains=<часть> | share:ext=<расш>
        |#                                        … чем-то поделились с z2term из другого приложения
        |#            boot                        … устройство закончило загрузку (работает при выключенном обнаружении)
        |#            sms:any | sms:from=<часть> | sms:contains=<часть> | sms:otp  (нужен RECEIVE_SMS)
        |#            sensor:shake | sensor:light>N | sensor:light<N | sensor:proximity=near|far  (обнаружение включено)
        |#            file:new=<папка>[,ext=<расш>]  … в эту папку пришёл новый файл (нужно включённое обнаружение)
        |#            file:changed=<папка>[,ext=<расш>] | file:deleted=<папка>[,ext=<расш>]
        |#                                        … файл там перезаписан / исчез (нужно включённое обнаружение)
        |#            bt:connect | bt:disconnect | bt:connect=<имя> | bt:disconnect=<имя>
        |#                                        … устройство Bluetooth подключилось / отключилось (имя: часть или адрес)
        |#                                        (обнаружение включено и, на Android 12+, разрешение «Устройства поблизости»)
        |#            app:open=<прил> | app:close=<прил>  … это приложение вышло на передний план / вы его покинули (пакет или имя, часть)
        |#                                        (нужен z2term в специальных возможностях; работает при выключенном обнаружении)
        |#            steps:reach=N               … шаги за сегодня достигли N (обнаружение включено + разрешение «Физическая активность»)
        |#            notify:any | notify:otp | notify:pkg=<часть> | notify:title=<часть> | notify:contains=<часть>
        |#                                        … пришло уведомление (нужен доступ к уведомлениям)
        |#            event:<имя> | event:<префикс>* | event:*  … любое событие устройства по имени
        |#              (z2-when events перечисляет их; те же имена, что в events.jsonl)
        |# Имя (необязательно, сразу после триггера — до run):
        |#   name=<текст>            … для чего это правило, показывается на вкладке «Автоматизация»
        |#                             (в кавычках, если есть пробелы). Пусто = показывается триггер.
        |#                             Только для показа: не меняет, когда срабатывает правило.
        |# Фильтры (любой триггер, сразу после — до run):
        |#   if=<усл>[,<усл>...]     … только когда устройство в этом состоянии (И; ! - отрицание)
        |#                             ключи - те, что печатает z2-state: wifi charging screen locked
        |#                             idle headset bt_audio airplane plug ssid ringer level temp volume
        |#                             например, if=wifi,!screen / if=ssid=Дом / if=level<30
        |#   if_any=<усл>[,<усл>...] … срабатывает, когда **хотя бы одно** верно (запятая значит ИЛИ)
        |#                             вместе с if=: «все из if И одно из if_any»
        |#   else=<cmd>              … выполняет это **вместо**, когда if / if_any не выполнено
        |#                             ⚠ сюда ведут только if / if_any. Запуск, пропущенный из-за between /
        |#                             days / cooldown, ничего не выполняет — правило, выключенное
        |#                             ночью, должно молчать ночью, включая else.
        |#   cooldown=30m            … не запускать повторно в течение этого времени (10s / 30m / 2h)
        |#   between=22:00-07:00     … только в этом промежутке (переходит через полночь)
        |#   days=mon-fri            … только в эти дни (имена или числа cron 0-7, 0/7 = воскресенье)
        |#   answer='<вопрос>=><ответ>' … когда команда задаёт этот вопрос в терминале, пишет ответ
        |#                             и Enter (можно повторять; например, answer='[y/N]=>y'). Сравнивается с концом
        |#                             последней строки вывода.
        |#   secret='<вопрос>'       … то же для скрытого ответа (пароля). Содержимое вводится
        |#                             в редакторе правил приложения и хранится там зашифрованным.
        |# Пропущенные запуски тоже записываются — z2-when fired показывает skip:if / skip:if→else / skip:between / skip:days
        |# / skip:cooldown, так что правило, которое никогда не срабатывает, можно объяснить. Кнопка ▶ в приложении
        |# игнорирует все фильтры (она для проверки правила).
        |# z2-when events                        … список имён для event:
        |# z2-when pause / resume                … останавливает / возобновляет автоматические запуски (правила остаются)
        |# z2-when fired [n]                     … недавние срабатывания (время / id / триггер / run|paused)
        |# z2-when list                          … зарегистрированные правила (id / on|off / триггер / -> / cmd, TSV;
        |#                                         имя и фильтры, если есть, в [] в конце)
        |# z2-when remove <id|all>  (или rm)     … удаляет
        |# z2-when on <id> / off <id>            … включает / выключает
        |# z2-when log <id>                      … журнал выполнения этого правила (tail)
        |# При срабатывании команда выполняется в выбранном дистрибутиве с Z2_WHEN_TRIGGER / Z2_WHEN_LEVEL
        |# / Z2_WHEN_SSID (wifi) / Z2_WHEN_SMS_FROM / Z2_WHEN_SMS_BODY / Z2_WHEN_OTP (sms)
        |# / Z2_WHEN_SENSOR / Z2_WHEN_LUX (sensor) в окружении.
        |# Для net: есть Z2_WHEN_NET (текущее подключение) и Z2_WHEN_NET_PREV (прежнее).
        |# Для share: есть Z2_WHEN_SHARE (текст или пути полученных файлов)
        |# и Z2_WHEN_SHARE_KIND (text|file). Поделённое, как и раньше, всё равно попадает и в строку ввода.
        |# Для file: есть Z2_WHEN_FILE (полный путь) и Z2_WHEN_DIR.
        |# Для notify: есть Z2_WHEN_NOTI_PKG / _APP / _TITLE / _TEXT / _CATEGORY
        |# (и Z2_WHEN_OTP для notify:otp). notify:category= сравнивает точно: call, missed_call, msg, ...
        |# Для event: есть ещё Z2_WHEN_EVENT (имя события); alarm / notify_action добавляют
        |# Z2_WHEN_EVENT_NAME (идентификатор, с которым вы его задали) и Z2_WHEN_ACTION (нажатая кнопка).
        |# Для battery:temp есть Z2_WHEN_TEMP (°C). Для bt: Z2_WHEN_BT_NAME / Z2_WHEN_BT_ADDR.
        |# Для app: Z2_WHEN_APP_PKG (приложение на переднем плане сейчас) / Z2_WHEN_APP_PREV (прежнее).
        |# Для steps: Z2_WHEN_STEPS (шаги за сегодня). Для file: ещё Z2_WHEN_FILE_ACTION (new|changed|deleted).
        |# app_installed / app_removed / app_updated дают Z2_WHEN_PKG, timezone_changed даёт Z2_WHEN_TZ,
        |# usb_attached / usb_detached дают Z2_WHEN_USB (имя) / Z2_WHEN_USB_ID (производитель:продукт).
        |# Одно и то же правило не срабатывает дважды за 10 секунд (события вроде screen_on приходят часто).
        |# например, z2-when charge:start run ~/.z2term/macros/backup.sh
        |#      z2-when time:cron='0 3 * * *' run ~/.z2term/macros/nightly.sh
        |#      z2-when event:headset_plugged run ~/.z2term/macros/play.sh
        |#      z2-when 'event:ringer_*' run 'z2-toast "звонок: ${d}Z2_WHEN_EVENT"'
        |#      z2-when file:new=/sdcard/Pictures/Screenshots run ~/.z2term/macros/shot.sh
        |#      z2-when net:online cooldown=5m run ~/.z2term/macros/sync.sh
        |#      z2-when boot run 'sshd --lan'
        |#      z2-when share:text run '~/.z2term/macros/fetch.sh "${d}Z2_WHEN_SHARE"'
        |#      z2-when time:daily=07:00 name='Утренний отчёт' run ~/.z2term/macros/report.sh
    """.trimMargin()

    override val whenPaused: String get() = "Автоматические запуски на паузе (z2-when resume - возобновить)"

    override val whenResumed: String get() = "Автоматические запуски возобновлены"

    override val whenNoFires: String get() = "(ещё ничего не срабатывало)"

    override val whenPausedNote: String get() = "# на паузе (z2-when resume - возобновить)"

    override val whenNoLog: String get() = "(журнала пока нет)"

    override val whenWriteFailed: String get() = "z2-when: не удалось записать правило"

    override val whenUnknownIfKey: String get() = "z2-when: неизвестный ключ if= (z2-state перечисляет пригодные):"

    override val whenUnknownTrigger: String get() = "z2-when: неизвестный триггер (z2-when без аргументов перечисляет их):"

    override val whenBadTriggerSpec: String get() = "z2-when: этот триггер не принимает такой аргумент:"

    override val whenPausedWarn: String get() = "учтите: автоматические запуски на паузе (z2-when resume - возобновить)"

    override val whenRunJoined: String get() = "учтите: переводы строк в команде заменены пробелами (правило читает только одну строку)"

    override val whenEventList: String get() = """
        |screen_on              экран включился                            [обнаружение вкл.]
        |screen_off             экран выключился                           [обнаружение вкл.]
        |unlocked               устройство разблокировано                  [обнаружение вкл.]
        |power_connected        зарядка началась                           [обнаружение вкл.]
        |power_disconnected     зарядка прекратилась                       [обнаружение вкл.]
        |battery_low            батарея садится                            [обнаружение вкл.]
        |battery_okay           батарея восстановилась                     [обнаружение вкл.]
        |battery_level          уровень пересёк шаг в 10%                  [обнаружение вкл.]
        |wifi_connected         подключено к Wi-Fi                         [обнаружение вкл.]
        |wifi_disconnected      отключено от Wi-Fi                         [обнаружение вкл.]
        |net_online             появилось рабочее подключение              [обнаружение вкл.]
        |net_offline            рабочего подключения нет                   [обнаружение вкл.]
        |net_wifi               используемое подключение - Wi-Fi           [обнаружение вкл.]
        |net_mobile             используемое подключение - мобильное       [обнаружение вкл.]
        |headset_plugged        проводная гарнитура подключена             [обнаружение вкл.]
        |headset_unplugged      проводная гарнитура отключена              [обнаружение вкл.]
        |bt_audio_connected     аудио Bluetooth подключено                 [обнаружение вкл.]
        |bt_audio_disconnected  аудио Bluetooth отключено                  [обнаружение вкл.]
        |airplane_on            режим полёта включён                       [обнаружение вкл.]
        |airplane_off           режим полёта выключен                      [обнаружение вкл.]
        |ringer_normal          звонок в обычном режиме                    [обнаружение вкл.]
        |ringer_vibrate         звонок на вибрации                         [обнаружение вкл.]
        |ringer_silent          звонок без звука                           [обнаружение вкл.]
        |bt_connected           устройство Bluetooth подключилось          [обнаружение вкл.]
        |bt_disconnected        устройство Bluetooth отключилось           [обнаружение вкл.]
        |powersave_on           энергосбережение включено                  [обнаружение вкл.]
        |powersave_off          энергосбережение выключено                 [обнаружение вкл.]
        |dnd_on                 «Не беспокоить» включено                   [обнаружение вкл.]
        |dnd_off                «Не беспокоить» выключено                  [обнаружение вкл.]
        |app_installed          установлено приложение                     [обнаружение вкл.]
        |app_removed            удалено приложение                         [обнаружение вкл.]
        |app_updated            обновлено приложение                       [обнаружение вкл.]
        |timezone_changed       сменился часовой пояс                      [обнаружение вкл.]
        |usb_attached           подключено USB-устройство                  [обнаружение вкл.]
        |usb_detached           отключено USB-устройство                   [обнаружение вкл.]
        |boot                   устройство запустилось                     [всегда]
        |alarm                  сработал z2-alarm                          [всегда]
        |notify_action          кнопка уведомления                         [всегда]
        |unlock_failed          неудачная разблокировка                    [всегда, нужна подготовка]
        |unlock_succeeded       разблокировано после ошибки                [всегда, нужна подготовка]
        |voice                  услышана голосовая команда                 [всегда, с плитки или помощника]
    """.trimMargin()

    override val whenEventListNote: String get() = """
        |    # Имена для event:<имя>. В том же порядке, что в events.jsonl.
        |    # Верхней группе нужно включённое обнаружение (Настройки > Разрешения и уведомления),
        |    # нижнюю задаёте вы сами, поэтому она работает при выключенном обнаружении.
    """.trimMargin()

    override val updateHelp: String get() = """
        |# z2-update                     … проверяет, скачивает и передаёт новую версию установщику
        |# z2-update --check             … только сообщает, есть ли версия новее
        |# z2-update --keep              … сохраняет скачанный .apk (по умолчанию удаляется)
        |# z2-update --dir <папка>       … скачивает в эту папку вместо папки приложения
        |# z2-update --apk <файл>        … передаёт этот .apk z2term установщику (только с той же подписью)
        |#
        |# Откуда берётся
        |#   Страница GitHub Releases z2term, тот же файл, что вы скачали бы вручную
        |#   (z2term-<version>.apk, подписан ключом выпуска). Ни к чему другому не обращается, и
        |#   вообще ни к чему, пока вы это не запустите.
        |#
        |# Что может и чего не может
        |#   ⚠ **Тихо установить не может.** Android всегда показывает свой экран «установить?» для
        |#     приложения, которое заменяет само себя, так что последнее нажатие всегда ваше. Эта команда делает все
        |#     шаги до этого экрана.
        |#   ⚠ В первый раз разрешите для z2term **«Установку неизвестных приложений»** (команда скажет об этом, и
        |#     в ⚙Настройках есть такая же кнопка). Без этого экран установки не появится никогда.
        |#   ⚠ Установлено из F-Droid или магазина? Тогда команда откажется и попросит обновлять там —
        |#     заменять вашу версию должны они, а не мы.
        |#
        |# Скачанный файл
        |#   По умолчанию попадает в папку приложения и удаляется, как только установка
        |#   прошла (и при следующем запуске, если приложение завершилось посреди установки — что
        |#   нормально, когда оно заменяет само себя). --keep или --dir меняют это; в ⚙Настройках есть те же две
        |#   настройки для кнопки, которая там находится.
        |#
        |# например, z2-update --check
        |#      z2-update --dir /sdcard/Download --keep
        |#      z2-when time:daily=03:00 run 'z2-update'   # проверка каждую ночь (всё равно спросит вас)
    """.trimMargin()

    override val updateUsage: String get() = "использование: z2-update [--check] [--keep] [--dir <папка>] | --apk <файл>"

    override fun updateUpToDate(current: String): String = "z2-update: $current - последняя версия."

    override fun updateFound(current: String, latest: String, size: String): String = "z2-update: $current -> $latest ($size)"

    override val updateChecking: String get() = "z2-update: поиск более новой версии ..."

    override val updateHandedToInstaller: String get() = "z2-update: на устройстве открыт экран установки — подтвердите, чтобы завершить."

    override fun updateNoApk(url: String): String = "z2-update: к этому выпуску не приложен .apk. Возьмите его со страницы выпуска: $url"

    override val updateNeedPermission: String get() = "z2-update: сначала разрешите для z2term «Установку неизвестных приложений» " +
            "(Настройки > Приложения > Специальный доступ > Установка неизвестных приложений или кнопка в настройках z2term)."

    override val updateManagedByStore: String get() = "z2-update: эта версия установлена из магазина (F-Droid / Play). Обновляйте её там."

    override val updateApkUnreadable: String get() = "z2-update: не удаётся прочитать:"
    override fun updateApkRejected(reason: String): String = "z2-update: этот .apk не будет установлен: $reason"
    override fun updateApkHanded(current: String, version: String): String = "z2-update: $current -> $version (из файла). На устройстве открыт экран установки — подтвердите его, чтобы завершить."
    override fun updateFailed(reason: String): String = "z2-update: не удалось: $reason"
}
/** 声で操作 — 言葉の表 (voice.sh が読む)。 */
private const val VOICE_WORDS = """# Голосовая команда — таблица слов (русский). Её читает voice.sh. Меняйте её, чтобы добавить или изменить фразы.
#
# Как писать:
#   ключ = один вариант|другой вариант|...   разделяйте "|"; проверяется сверху вниз
#   поставьте *, чтобы взять слова в этом месте (открой * -> "открой карты" даёт "карты")
#   *X* берёт слова по обе стороны от X
#   ключ =                               пустая правая часть выключает этот ключ
#   Знаки препинания игнорируются, как и регистр букв и лишние пробелы
#   Ключ, которого здесь нет, берёт встроенное значение (удалите строку, чтобы вернуть исходное)
#   Строки, начинающиеся с say_ / msg_ / fmt_ / title_, - это то, что произносится или показывается; {…} получает значение
#
# Попробовать без голоса: sh ~/.z2term/macros/voice.sh try следующая песня
# "ваши слова = команда" пишутся в ~/.z2term/voice/commands.txt (проверяются раньше этой таблицы).

# --- Слушаемые слова ---
ai = спроси ии *|спроси у ии *|эй ии *|ии *|вопрос *
media_next = следующая песня|следующий трек|следующая|дальше|пропусти|пропустить|вперёд
media_previous = предыдущая песня|предыдущий трек|предыдущая|назад|верни назад
media_pause = пауза|стоп|останови музыку|поставь на паузу|выключи музыку
media_play = играй|продолжи|продолжай|включи музыку|воспроизведи|возобнови
volume_up = погромче|громче|прибавь звук|увеличь громкость|сделай громче
volume_down = потише|тише|убавь звук|уменьши громкость|сделай тише
volume_mute = выключи звук|без звука|беззвучный режим|тишина
volume_unmute = включи звук|верни звук
time = который час|сколько времени|сколько сейчас времени|время|скажи время
date = какое сегодня число|какой сегодня день|какое число|дата|сегодняшняя дата
battery = батарея|заряд батареи|сколько заряда|сколько осталось заряда|уровень заряда
steps = шаги|сколько шагов|количество шагов|мои шаги|сколько шагов сегодня|шаги за сегодня|сколько я прошёл
torch_on = включи фонарик|фонарик|включи свет|свет
torch_off = выключи фонарик|выключи свет
screenshot = скриншот|снимок экрана|сделай скриншот|сделай снимок экрана
home = домой|главный экран|на главный экран
news = новости|последние новости|почитай новости|заголовки|rss
weather = погода|какая погода|погода сегодня|что с погодой
weather_tomorrow = погода на завтра|какая погода завтра|погода завтра|что с погодой завтра
memo_read = прочитай мои заметки|прочитай заметки|мои заметки|покажи заметки
memo_add = запиши что *|запиши *|заметка *|отметь *|напиши *
remind_list = напоминания|мои напоминания|список напоминаний|покажи напоминания|какие у меня напоминания|мои дела
remind = напомни мне *|напомни *|напоминание *
wake = разбуди меня в *|разбуди меня *|разбуди в *|поставь будильник на *|будильник на *|будильник *
help = что можно сказать|что ты умеешь|помощь|команды
timer = таймер на *|поставь таймер на *|запусти таймер на *|таймер *
navi = маршрут до *|проложи маршрут до *|как доехать до *|как добраться до *|отвези меня в *|поехали в *
navi_ask = навигация|маршрут|проложи маршрут|запусти навигацию
place_phone = какой номер у *|номер телефона *|телефон *|номер *
web_search = найди в интернете *|поищи в интернете *|найди *|поищи *|загугли *|поиск *
call = позвони *|набери *|вызови *
play = включи песню *|поставь песню *|сыграй *
open = открой *|запусти *
# Открыть по типу (приложение телефона по умолчанию). Например, открой браузер
open_browser = браузер|интернет
open_maps = карты|карту|карта
open_mail = почту|почта|email
open_camera = камеру|камера
open_settings = настройки
open_calendar = календарь
open_music = музыку|музыка
open_gallery = галерею|галерея|фото
open_contacts = контакты
open_dialer = телефон|звонилку
open_messages = сообщения|смс
open_calculator = калькулятор
# Прозвища приложений. Если имя не открывает приложение, пишите: прозвище:имя приложения|прозвище:имя приложения
app_names =

# Громкость с числом ("громкость на 3 тише", "громкость 10", "громкость 50 процентов", "громкость на максимум") - совпадает, если содержится
volume_word = громкость|звук
volume_up_word = громче|прибавь|увеличь|выше|погромче
volume_down_word = тише|убавь|уменьши|ниже|потише
volume_max_word = максимум|максимальная|на полную
volume_min_word = минимум|ноль
volume_percent_word = %|процентов|процента|процент
volume_mute_word = выключи|без звука
volume_unmute_word = включи

# Длительности и время (таймер, напоминание, будильник)
unit_hour = часов|часа|час|ч
unit_minute = минут|минуты|минуту|мин
unit_second = секунд|секунды|секунду|сек
unit_day = дней|дня|день
when_before = через
when_after = с этого момента|от сейчас
clock_at = в|на|к
clock_hour = ровно
clock_minute =
clock_half = с половиной
clock_am = утра|утром
clock_pm = дня|днём|вечера|вечером|ночи|ночью
day_today = сегодня
day_tomorrow = завтра
day_after_tomorrow = послезавтра
day_daily = каждый день|ежедневно
day_weekdays = по будням|в будни|по рабочим дням
day_every = каждый|каждую|каждое|по
wd_mon = понедельник|понедельникам
wd_tue = вторник|вторникам
wd_wed = среду|среда|средам
wd_thu = четверг|четвергам
wd_fri = пятницу|пятница|пятницам
wd_sat = субботу|суббота|субботам
wd_sun = воскресенье|воскресеньям
# Короткие слова, остающиеся между текстом и убранными частями
remind_filler = о|об|про|что|чтобы|мне|в|на

# --- Что произносится или показывается ---
fmt_spaces = yes
fmt_sentence_end = .
title_app = Голосовая команда
title_navi = Навигация
title_ai = ИИ
title_timer = Таймер
title_news = Новости
title_memo = Заметки
title_remind = Напоминания
title_call = Звонок
title_help = Что можно сказать
title_rule_voice = Голосовая команда
title_rule_voice_locked = Голосовая команда (заблокировано)
title_rule_timer = Голосовой таймер
title_rule_steps = Подсчёт шагов (для голосовой команды)
fmt_clock = {h}:{mm}
fmt_clock_oclock = {h}:00
fmt_weekdays = понедельник|вторник|среда|четверг|пятница|суббота|воскресенье
fmt_months = января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря
say_time = Сейчас {clock}
say_date = Сегодня {weekday}, {day} {month_name}
say_battery = Заряд батареи {n}%. {charging}
say_charging = Идёт зарядка.
say_steps = Шагов за сегодня: {n}
say_steps_none = Шаги ещё не записаны. Нужны разрешение «Физическая активность» и правило подсчёта шагов
say_news = Вот последние заголовки. {titles}
say_news_none = Новых новостей нет
fmt_weather_lang = ru
say_weather = Сейчас {desc}, температура {temp}
say_weather_tomorrow = Завтра: {desc}, днём до {hi}, ночью до {lo}, вероятность дождя {rain}%
say_weather_fail = Не удалось узнать погоду
say_memo_saved = Записано
say_memo_recent = Ваши последние заметки. {memos}
say_memo_none = Заметок нет
say_remind_ok = Напоминание поставлено. {res}
say_remind_fail = Не удалось поставить. {res}
say_remind_unclear = Не понял, когда или о чём напомнить. Попробуйте: напомни мне вынести мусор завтра в 7 утра
say_remind_missing = Макрос напоминаний не установлен. Выполните в терминале z2-macro install remind
fmt_wake_label = будильник
say_wake = Пора вставать
say_wake_set = Разбужу вас в {clock}
say_wake_unclear = Не понял время будильника
fmt_unit_hour = ч
fmt_unit_minute = мин
fmt_unit_second = с
fmt_timer_label = {n} {unit}
say_timer_set = Таймер на {label} запущен
say_timer_done = Прошло {label}
say_timer_unclear = Не понял длительность таймера
say_call_missing = Не нашёл номер для {who}
msg_call_missing = "{who}" нет в {file}. Пишите по одной строке "имя номер".
say_open_missing = Не нашёл приложение {name}
say_help = Что можно сказать - в уведомлении
say_locked = Разблокируйте телефон, пожалуйста
msg_help = который час, дата, батарея, шаги / громкость на 3 тише, громкость 50 процентов / следующая песня, пауза / таймер на 3 минуты, разбуди меня в 7 / напомни мне вынести мусор завтра в 7 утра, напоминания / новости, погода, погода на завтра / запиши купить молоко, прочитай мои заметки / включи фонарик, скриншот / открой … / позвони … / маршрут до …, номер телефона … / найди … / ИИ … (включается через voice.sh ai) / изменить слова: voice.sh words
msg_unknown = Не понял: {text}
msg_locked = "{text}" продолжится, когда телефон будет разблокирован
msg_navi_where = Скажите, куда вы хотите поехать
msg_navi_hint = Куда (название места)
msg_ai_off = ИИ выключен. Нажмите «Копировать» и вставьте в терминал, чтобы пользоваться {ai} (sh ~/.z2term/macros/voice.sh ai {ai})
msg_ai_off_none = ИИ выключен. Установите codex / claude / agy и войдите в один из них, затем выберите его в терминале, например sh ~/.z2term/macros/voice.sh ai codex
msg_ai_missing = {ai} не найден. Установите его и войдите или выберите другой через sh ~/.z2term/macros/voice.sh ai
msg_ai_asking = Спрашиваю ИИ ({ai})…
msg_ai_noanswer = Ответ не пришёл (журнал: {log})
msg_ai_usage = ai: укажите одно из off | codex | claude | agy
msg_ai_how = ИИ выключен. Чтобы пользоваться им: sh ~/.z2term/macros/voice.sh ai {ai}  (codex / claude / agy; к нему обращаются, только если начать с ключевого слова «ИИ» или «вопрос»). Модель: sh ~/.z2term/macros/voice.sh model <имя> (пусто = модель этого ИИ по умолчанию)
fmt_ai_prompt = (Ответ будет зачитан вслух. Не используя команды и файлы, ответьте по-русски в 2–3 предложениях, без символов и маркированных списков.)
msg_setup_done = Правила голосовой команды зарегистрированы (уже имеющиеся не добавлялись повторно):
msg_setup_steps = Правило «Подсчёт шагов» (steps:reach=1000000) только держит счётчик шагов запущенным, чтобы можно было спросить шаги за сегодня. Эта цель никогда не достигается, поэтому оно ничего не запускает.
msg_words_file = Таблица слов: {file}  (меняйте её, чтобы добавить фразы; sh ~/.z2term/macros/voice.sh words открывает её)"""

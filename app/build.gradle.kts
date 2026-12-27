import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// keystore.properties が存在すれば release 用署名設定として読み込む
val keystorePropsFile: File = rootProject.file("keystore.properties")
val keystoreProps: Properties? = if (keystorePropsFile.exists()) {
    Properties().apply { keystorePropsFile.inputStream().use { load(it) } }
} else null

// local.properties (環境ごと・git 管理外) から任意設定を読む。
// `ndk.version` を書いておくと、その NDK を使う。書かなければ下の RELEASE_NDK_VERSION。
// スマホ z2term の PRoot (ARM64) では x86_64 用の NDK が動かないため、local.properties で差し替える。
//   PC      : sdk.dir=/opt/android-sdk            (ndk.version は不要 = RELEASE_NDK_VERSION)
//   z2term  : sdk.dir=/root/android-sdk
//             ndk.version=29.0.14206865           (termux-ndk r29, ARM64 ホスト用)
// r27c。docs/FDROID.md と F-Droid のレシピ (ndk: r27c) も同じ版を指す。
val RELEASE_NDK_VERSION = "27.2.12479018"

val localProps: Properties = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }
        ?.inputStream()?.use { load(it) }
}

// 作る APK の CPU。既定は arm64-v8a。`-Pz2.abi=x86_64` で PC・エミュレーター向けの試験版を作る。
val z2Abi: String = (project.findProperty("z2.abi") as String?) ?: "arm64-v8a"
require(z2Abi in listOf("arm64-v8a", "x86_64")) { "z2.abi は arm64-v8a か x86_64: $z2Abi" }

android {
    namespace = "com.zerotoship.z2term"
    compileSdk = 35

    signingConfigs {
        keystoreProps?.let { props ->
            create("release") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    // 配布は 1 種類だけ (0.8.359)。以前は full (Alpine rootfs を APK 同梱) と
    // foss (実行時取得) の 2 フレーバーに分けていたが、full は初回ダウンロードが省ける以外の
    // 価値が無く、利用者に「どちらを入れるのか」を選ばせるだけだったので廃止した。
    // 実行エンジン z2root もディストロも全ビルド共通で、rootfs は初回に公式 CDN から取得する。

    // 公開する APK の NDK は r27c に固定する (1.0.81)。F-Droid の再現可能ビルドは、
    // F-Droid がビルドした APK と GitHub の APK が 1 バイトも違わないことが条件で、
    // .so は NDK の版が違うだけで中身が変わる。以前は版を指定しておらず、CMake の
    // libz2term / libc++_shared は AGP 既定 (r28)、z2root の .so はランナーの
    // ANDROID_NDK_HOME (r27d) と、CI の中でも 2 つの NDK が混ざっていた。
    // F-Droid のレシピの `ndk: r27c` と揃えること (変えるときは両方を同時に)。
    // local.properties の ndk.version は、ARM64 のスマホでのビルド用の差し替え。
    ndkVersion = localProps.getProperty("ndk.version")?.takeIf { it.isNotBlank() }
        ?: RELEASE_NDK_VERSION

    defaultConfig {
        applicationId = "com.zerotoship.z2term"
        minSdk = 29  // Android 10
        targetSdk = 35
        versionCode = 1379
        versionName = "1.2.206"

        // ランチャー表示名 (build type で上書き可)。debug は別 applicationId で
        // release と共存できるので、名前を分けて見分けられるようにする。
        manifestPlaceholders["appLabel"] = "Z2Term"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            // z2root は arm64-v8a を対象とする。
            // 32bit デバイスは現代の Android では希少なので非対応。
            //noinspection ChromeOsAbiSupport
            // -Pz2.abi=x86_64 のときだけ x86_64 (試験用。エンジンは z2k だけ)。既定の APK は変わらない。
            abiFilters += listOf(z2Abi)
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-fexceptions", "-frtti")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_PLATFORM=android-29",
                    // 16KB ページの機種 (Android 15 以降) でも libz2term.so を読み込めるよう、区切りを
                    // 16KB にそろえる (NDK r27 からの公式の設定。4KB の機種でもそのまま動く。1.0.241)
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
                )
            }
        }
    }

    // release の署名設定。keystore.properties があればその鍵、無ければ debug 鍵
    // (鍵の無い環境でも assembleRelease が通るように)。
    //
    // ⚠ **解決は buildTypes の外で、代入は 1 行で書くこと。**
    //    F-Droid のビルドサーバーは署名を自分で行うため、ビルド前に
    //    `signingConfigs { ... }` ブロックと「`signingConfig = <空白を含まない式>`」の
    //    行を機械的に削除する。release の中で `?:` を使って 2 行に跨いで書くと
    //    1 行目だけが消えて `?: signingConfigs.getByName("debug")` が孤立し、
    //    Kotlin の構文エラーでビルドが落ちる。下のように 1 行へ収めておけば
    //    行ごと消えて署名なしの APK ができる (= F-Droid が期待する状態)。
    val releaseSigningConfig = signingConfigs.findByName("release")
        ?: signingConfigs.getByName("debug")

    buildTypes {
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug2"
            versionNameSuffix = "-debug"
            // ランチャーで release と区別できるよう表示名を変える。
            manifestPlaceholders["appLabel"] = "Z2Term dbg2"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 上で解決した署名設定。この 1 行は F-Droid のビルドで削除される。
            signingConfig = releaseSigningConfig
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // AGP 9.x の DSL: kotlin { compilerOptions { ... } } はトップレベル
    buildFeatures {
        compose = true
        buildConfig = true
    }

    // このプロジェクトでは恒常的に意味を持たない検査だけを無効化し、残る警告を「本物」だけにする。
    // 個別の意図的な箇所 (SetWorldReadable / SdCardPath / Typos 等) はここで一律に消さず、
    // 該当箇所に @Suppress / tools:ignore を付けて理由を残す (他の場所では検出を効かせ続けるため)。
    lint {
        disable += setOf(
            // 「新しい版が出ました」通知。上流がリリースするたび増え、本物の警告を埋もれさせる。
            // 依存の更新は意図的に管理しているので、lint で追跡しない。
            "GradleDependency",
            "NewerVersionAvailable",
            "AndroidGradlePluginVersion",
            // Google Play の配布ポリシー前提の検査。z2term は Play 非配布 (GitHub Release 直配布) で、
            // 全ファイルアクセスも電池最適化除外も機能上必要な意図的採用。
            "ScopedStorage",
            "BatteryLife",
            // App Bundle の言語分割前提の指摘。APK 直配布なので該当しない。
            "AppBundleLocaleChanges",
            // targetSdk は実機検証済みの版に意図的に固定している (上げるのは検証とセット)。
            "OldTargetApi",
        )

        // ⛔ **訳し忘れの検査は止めない** (0.8.422)。多言語化は一度の作業ではなく毎回の税で、
        // 文言は版ごとに増える。res に言語を足したその日から「1 つだけ訳し忘れた」を
        // CI (lintDebug) が落とすのが唯一の守りになる。明示的に error にして、
        // 既定の重大度が変わっても効き目が残るようにする。
        //   MissingTranslation … values/ にあって values-<言語>/ に無い
        //   ExtraTranslation   … values-<言語>/ にあって values/ に無い (キー名の打ち間違い)
        // ⚠ **端末に出る文言 (z2-* CLI) はここでは見られない** — res ではなく Kotlin に
        //   あるため。両方の埋まり具合は `bash scripts/i18n-status.sh` で数える。
        //   そちらを落とすのは testDebugUnitTest の CliTranslationCheckTest (0.8.423)。
        //   ⛔ res の検査をここへ足し込まないこと — 二重に判断すると、どちらの言い分を
        //   直せばよいのか分からなくなる。res は lint、CLI はテスト、と持ち場を分ける。
        error += setOf("MissingTranslation", "ExtraTranslation")
    }

    testOptions {
        unitTests {
            // JVM unit test で android.util.Log 等の未実装 Android API を例外でなく
            // 既定値 (no-op / 0) にする。純ロジックの JUnit テスト (tar 展開等) を
            // Robolectric 無しで回すため。
            isReturnDefaultValues = true

            // ⛔ fork される test JVM のヒープ上限を必ず明示する。
            // 既定は **物理メモリの 1/4** なので、メモリの少ない端末では Gradle
            // デーモンの隣に 2GB 近い JVM がもう 1 本立ち、OS 側のメモリ回収に
            // 巻き込まれて **テストが無言で固まる**（オンデバイス開発で実際に踏んだ。
            // コンパイルは通るのに testDebugUnitTest だけが進まなくなる）。
            // ここのテストは Android に触れない純ロジックなので 512MB で足りる。
            all { it.maxHeapSize = "512m" }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            // ⚠ **`+` を外さないこと (3.22.1 以上、の意)。** 厳密固定にすると AGP は
            // 「その版ちょうど」を探し、無ければ SDK から自動ダウンロードする。配布されて
            // いるのは x86-64 版だけなので、**aarch64 の実機ビルドでは動かないものを
            // 掴んで exit 127 で落ちる**（local.properties の `cmake.dir` を書いても、
            // 版の厳密一致がそちらに勝つ）。`+` にしておけばシステムの cmake
            // (実機では pacman の aarch64 版) が採用される。aapt2 を
            // `android.aapt2FromMavenOverride` で差し替えているのと同じ事情。
            version = "3.22.1+"
        }
    }

    // 署名ブロックに Google 向けの暗号化した依存情報を入れない (1.0.81)。
    // F-Droid は中身を確かめられないこのブロックを認めず、再現可能ビルドでは
    // GitHub の APK の署名ブロックがそのまま F-Droid の配布物になる。
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // ⚠️ M7: PRoot を実ファイルとして実行する必要があるため legacy packaging に。
            //
            // useLegacyPackaging = false (modern default) では .so は APK 内に
            // 非圧縮 mmap 用に格納され、nativeLibraryDir に「実体ファイル」は
            // 配置されない (dlopen 経由で APK から直接マップする最適化)。
            // PtyProcess.create で実ファイルパスから execve を呼ぶ Z2Term では
            // `File.exists()` が false になり PRoot 未検出になる。
            //
            // true にすると install 時に /data/app/.../lib/<abi>/ に展開され、
            // applicationInfo.nativeLibraryDir 配下に通常のファイルとして
            // 存在するようになる。APK インストール直後の最初の起動はやや遅くなる
            // が、execve できないと話にならないのでこちらが必須。
            useLegacyPackaging = true
        }
    }

    androidResources {
        // AGP/aapt は assets 内の `.gz` 拡張子付きファイルを「サーバから配信前提で
        // 解凍して APK 内に格納し直す」最適化をかける (e.g. foo.tar.gz → foo.tar)。
        // これだと `assets.open("alpine-minirootfs-aarch64.tar.gz")` が失敗するので
        // tar.gz と tar を no-compress 指定で素通しに。
        noCompress += listOf("tar.gz", "tar")
    }
}

// ---------------------------------------------------------------------------
// 自前 ptrace エンジンと LD_PRELOAD シムを APK ビルド時に必ず現ソースから再生成する。
// 置く -static 実行ファイル/shim で、CMake(externalNativeBuild) では生成形態が違う
// ため別タスクで NDK clang を直接叩く(scripts/build-z2root.sh)。
//
// 目的: git では z2root.c だけが同期され .so は .gitignore 対象のため、git pull 後に
// build-z2root.sh を手動実行し忘れると古い .so が APK に同梱される事故(stale .so)が
// 繰り返し起きていた。本タスクを jniLibs マージの前段に挟むことで `./gradlew
// assembleX` だけで常にソースと一致した .so が再生成される(手動手順ゼロ)。
val buildZ2rootNative = tasks.register<Exec>("buildZ2rootNative") {
    group = "build"
    description = "z2root と同梱 native/shim を NDK clang で jniLibs/arm64-v8a へ再ビルド"
    val script = rootProject.file("scripts/build-z2root.sh")
    // z2root.c / 各 shim / z2attach.c / スクリプトのいずれかが変われば再ビルド。変わらなければ up-to-date。
    // ⚠ **スクリプトがビルドする .c は 1 つ残らずここに並べる (0.8.370)**。z2attach.c が漏れていたため、
    //    直しても入力が変わらず up-to-date で飛ばされ、**古い libz2attach.so が APK に入り続けた**。
    //    「ソースは直っているのに実機の挙動が変わらない」という、原因の見えない形で出る。
    inputs.file(layout.projectDirectory.file("src/main/cpp/z2root/z2root.c"))
    inputs.file(layout.projectDirectory.file("src/main/cpp/z2accept/z2accept.c"))
    inputs.file(layout.projectDirectory.file("src/main/cpp/z2glycin/z2glycin.c"))
    inputs.file(layout.projectDirectory.file("src/main/cpp/z2usb/z2usb.c"))
    inputs.file(layout.projectDirectory.file("src/main/cpp/z2attach/z2attach.c"))
    inputs.file(layout.projectDirectory.file("src/main/cpp/z2disk/z2disk.c"))
    inputs.file(layout.projectDirectory.file("src/main/cpp/z2android/z2android.c"))
    inputs.file(script)
    outputs.file(layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libz2root.so"))
    outputs.file(layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libz2accept.so"))
    outputs.file(layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libz2glycin.so"))
    outputs.file(layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libz2usb.so"))
    outputs.file(layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libz2attach.so"))
    outputs.file(layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libz2disk.so"))
    outputs.file(layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libz2android.so"))
    // NDK は AGP が解決したもの (= android.ndkVersion) を明示して渡す (1.0.81)。
    // 渡さないとスクリプトは親の ANDROID_NDK_HOME を最優先で拾い、GitHub のランナーでは
    // そこに入っている別の版 (r27d) で .so ができて、CMake 側 (ndkVersion) と食い違っていた。
    val ndkDir = androidComponents.sdkComponents.ndkDirectory
    inputs.property("ndkVersion", android.ndkVersion)
    doFirst { environment("ANDROID_NDK_HOME", ndkDir.get().asFile.absolutePath) }
    commandLine("bash", script.absolutePath)
}

// x86_64 の補助部品 (-Pz2.abi=x86_64 のときだけ使う)。
val buildX8664Native = tasks.register<Exec>("buildX8664Native") {
    group = "build"
    description = "x86_64 の Android 向けの補助部品を jniLibs/x86_64 へビルド"
    val script = rootProject.file("scripts/build-x86_64-native.sh")
    val names = listOf("accept", "glycin", "usb", "attach", "disk", "android")
    names.forEach {
        inputs.file(layout.projectDirectory.file("src/main/cpp/z2$it/z2$it.c"))
        outputs.file(layout.projectDirectory.file("src/main/jniLibs/x86_64/libz2$it.so"))
    }
    inputs.file(script)
    val ndkDir = androidComponents.sdkComponents.ndkDirectory
    inputs.property("ndkVersion", android.ndkVersion)
    doFirst { environment("ANDROID_NDK_HOME", ndkDir.get().asFile.absolutePath) }
    commandLine("bash", script.absolutePath)
}

// 新エンジンの試作 z2k (engine/proto/z2k.c)。C ライブラリを使わないので、z2root とは別の
// スクリプト (scripts/build-z2k.sh) で、CPU に合った NDK clang を使って作る。
// ⚠ z2root のタスクとは分けてある: あちらの入力を変えるとスマホの上では rootfs の clang が要る。
val buildZ2kNative = tasks.register<Exec>("buildZ2kNative") {
    group = "build"
    description = "新エンジンの試作 z2k を NDK clang で jniLibs/<ABI>/libz2k.so へビルド"
    val abi = z2Abi
    inputs.property("abi", abi)
    environment("Z2_ABI", abi)
    val script = rootProject.file("scripts/build-z2k.sh")
    inputs.file(rootProject.file("engine/proto/z2k.c"))
    inputs.file(rootProject.file("engine/proto/z2path.h"))
    inputs.file(rootProject.file("engine/proto/z2ipc.h"))
    inputs.file(rootProject.file("engine/proto/z2fuse.h"))
    inputs.file(rootProject.file("engine/proto/z2ns.h"))
    inputs.file(rootProject.file("engine/proto/z2ovl.h"))
    inputs.file(rootProject.file("engine/proto/z2net.h"))
    inputs.file(rootProject.file("engine/proto/z2nft.h"))
    inputs.file(rootProject.file("engine/probe/z2trap.h"))
    inputs.file(rootProject.file("engine/probe/z2arch.h"))
    inputs.file(script)
    outputs.file(layout.projectDirectory.file("src/main/jniLibs/$abi/libz2k.so"))
    val ndkDir = androidComponents.sdkComponents.ndkDirectory
    inputs.property("ndkVersion", android.ndkVersion)
    doFirst { environment("ANDROID_NDK_HOME", ndkDir.get().asFile.absolutePath) }
    commandLine("bash", script.absolutePath)
}

// jniLibs マージ前に必ず z2root を再ビルドさせる(stale .so 同梱を構造的に防ぐ)。
// z2root/z2accept は src/main/jniLibs に出力する(ソースビルドのため F-Droid 適合)。
// 実行エンジンはこの z2root だけで、proot prebuilt は 0.8.328 で削除済み。
tasks.matching {
    it.name.startsWith("merge") && it.name.endsWith("JniLibFolders")
}.configureEach { dependsOn(if (z2Abi == "x86_64") buildX8664Native else buildZ2rootNative, buildZ2kNative) }

// ---------------------------------------------------------------------------
// 「同梱必須物」の欠落検出。
//
// fonts は 1.0.4 から git に入っている (それまでは fetch-fonts.sh がビルド前に取っていた)。
// それでも消してしまえば欠けたまま `assembleX` でき、フォント無しの APK ができるため、
// 対応する merge タスクの前段で実体を検査し、欠落時は再生成スクリプト名つきの
// メッセージでビルドを止める(緊急時は -PallowMissingBundledAssets=true で警告に格下げ)。
// z2root の .so は上の buildZ2rootNative が常に再生成するため、ここでは検査しない。
//
// 実装上の注意: doLast 内で rootProject / logger 等の「Gradle script オブジェクト」を
// 参照すると configuration cache に直列化できず失敗する。リポジトリルートと格下げフラグは
// 構成時に File / Boolean としてローカルに捕捉し、doLast からはそれだけを使う。
val allowMissingBundled: Boolean =
    (project.findProperty("allowMissingBundledAssets") as String?)?.toBoolean() ?: false
val repoRootDir: File = rootProject.projectDir

// fonts は src/main/assets/fonts に置く。
val verifyBundledFonts = tasks.register("verifyBundledFonts") {
    group = "verification"
    description = "プログラミングフォント(assets/fonts)の同梱漏れを検査"
    val root = repoRootDir
    val allow = allowMissingBundled
    doLast {
        val missing = listOf(
            "app/src/main/assets/fonts/IBMPlexMono-Regular.ttf",
            "app/src/main/assets/fonts/JetBrainsMono-Regular.ttf",
            "app/src/main/assets/fonts/FiraCode-Regular.ttf",
            "app/src/main/assets/fonts/Z2Mono-Regular.ttf",
        ).filter { !File(root, it).exists() }
            .map { "  - $it\n      復元: git checkout -- $it (取り直すなら bash scripts/fetch-fonts.sh)" }
        if (missing.isNotEmpty()) {
            val msg = "\n[fonts] 同梱必須のフォントが見つかりません:\n" +
                missing.joinToString("\n") +
                "\n  → 復元してから再ビルドしてください。" +
                "\n  → 緊急回避: ./gradlew ... -PallowMissingBundledAssets=true (警告に格下げ)"
            if (allow) println("WARNING:$msg") else throw GradleException(msg)
        }
    }
}

// fonts は assets マージ前に検査。
tasks.matching {
    it.name.startsWith("merge") && it.name.endsWith("Assets")
}.configureEach { dependsOn(verifyBundledFonts) }

// ---------------------------------------------------------------------------
// AI 向けの文書 (1.0.176)。MCP の `docs` 道具が assets/ai-docs/ から引く (automation/AiDocs.kt)。
// 正本は docs/en/ で、ビルドのたびに写す (手で写すと版がずれるため、git には入れない)。
// 英語の使い方の文書だけ。内部設計書 (DESIGN-SPEC) と変更履歴・計画は使い方に要らず、
// 容量の大半を占めるので入れない (日本語版も AI には要らない)。
abstract class CopyAiDocs : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val docs: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val root = outputDir.get().asFile
        root.deleteRecursively()
        val dir = root.resolve("ai-docs").apply { mkdirs() }
        docs.files.forEach { it.copyTo(dir.resolve(it.name), overwrite = true) }
    }
}

val copyAiDocs = tasks.register<CopyAiDocs>("copyAiDocs") {
    docs.from(rootProject.fileTree("docs/en") {
        include("*.md")
        exclude("DESIGN-SPEC.md", "CHANGELOG.md", "AUTOMATION-ROADMAP.md")
    })
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyAiDocs, CopyAiDocs::outputDir)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // AndroidX
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    // 入力メソッド (Z2ImeService) が ComposeView を出すのに要る 3 つのオーナーのうち
    // SavedStateRegistry のぶん。Activity 経由では推移的に入るが、Service からは自分で持つ。
    implementation(libs.androidx.savedstate.ktx)

    // Compose BOM
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    // DataStore（設定永続化）
    implementation(libs.androidx.datastore.preferences)

    // SSH クライアント (M5)
    implementation(libs.jsch)
    implementation(libs.bouncycastle)

    // USB シリアル (接続先の種類「シリアル」)。MIT・JitPack 配布。
    implementation(libs.usb.serial)

    // XZ 解凍 (DL distro の .tar.xz、例: Kali rootfs)
    implementation(libs.xz)

    // 共通ファイル画面から WebDAV / SMB へ直接接続する。
    implementation(libs.okhttp)
    // SMB2/3。jcifs-ng は現行 Bouncy Castle で削除済みの ASN.1 クラスを参照するため、
    // 同じ現行 Bouncy Castle を使う SMBJ に統一する。
    implementation(libs.smbj)

    // Offline QR generation and camera/image decoding.
    implementation(libs.zxing.core)
    implementation(libs.zxing.embedded)

    // Debug
    debugImplementation(libs.androidx.ui.tooling)

    // Test
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
}

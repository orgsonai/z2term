// Z2Term PTY ネイティブ実装
// forkpty / signal / ioctl 周りを JNI で公開する。
//
// 注意:
// - Android Bionic libc には forkpty(3) が glibc と同じインターフェースで存在する (API 21+)
// - openpty() も同様に利用可能
// - termios の設定はおおむね POSIX 準拠

#include <jni.h>
#include <android/log.h>

#include <cerrno>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <pty.h>
#include <signal.h>
#include <sys/stat.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

#define LOG_TAG "Z2Term-Native"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

/**
 * JNI 文字列配列を char* 配列に変換（末尾 NULL 付き）。
 * 呼び出し元が free_string_array() で解放する責務を持つ。
 */
char** to_c_string_array(JNIEnv* env, jobjectArray jarr) {
    if (jarr == nullptr) {
        char** result = (char**) malloc(sizeof(char*));
        result[0] = nullptr;
        return result;
    }
    jsize len = env->GetArrayLength(jarr);
    char** result = (char**) malloc(sizeof(char*) * (len + 1));
    for (jsize i = 0; i < len; ++i) {
        jstring jstr = (jstring) env->GetObjectArrayElement(jarr, i);
        const char* utf = env->GetStringUTFChars(jstr, nullptr);
        result[i] = strdup(utf);
        env->ReleaseStringUTFChars(jstr, utf);
        env->DeleteLocalRef(jstr);
    }
    result[len] = nullptr;
    return result;
}

void free_string_array(char** arr) {
    if (!arr) return;
    for (int i = 0; arr[i] != nullptr; ++i) {
        free(arr[i]);
    }
    free(arr);
}

/**
 * PTY 用の termios を標準的な対話シェル向け設定にする。
 */
void setup_terminal_modes(int fd) {
    struct termios tio;
    if (tcgetattr(fd, &tio) != 0) return;

    // 入力フラグ: CR を NL に変換、ブレーク無視
    tio.c_iflag |= (ICRNL | IXON | IXANY | IMAXBEL | BRKINT);
    tio.c_iflag &= ~(IGNBRK | INLCR | IGNCR | ISTRIP);

    // 出力フラグ: NL を CR-NL に
    tio.c_oflag |= (OPOST | ONLCR);

    // ローカルフラグ: エコー、行編集、シグナル生成
    tio.c_lflag |= (ISIG | ICANON | IEXTEN | ECHO | ECHOE | ECHOK | ECHOKE | ECHOCTL);
    tio.c_lflag &= ~(ECHONL | NOFLSH | TOSTOP);

    // 制御フラグ: 8bit、HUPCL（CD 喪失時にハングアップ）
    tio.c_cflag |= (CREAD | CS8 | HUPCL);
    tio.c_cflag &= ~(CSTOPB | PARENB);

    // 制御文字（標準的な値）
    tio.c_cc[VINTR]    = 0x03;  // Ctrl-C
    tio.c_cc[VQUIT]    = 0x1c;  // Ctrl-\
    tio.c_cc[VERASE]   = 0x7f;  // DEL
    tio.c_cc[VKILL]    = 0x15;  // Ctrl-U
    tio.c_cc[VEOF]     = 0x04;  // Ctrl-D
    tio.c_cc[VSTART]   = 0x11;  // Ctrl-Q
    tio.c_cc[VSTOP]    = 0x13;  // Ctrl-S
    tio.c_cc[VSUSP]    = 0x1a;  // Ctrl-Z
    tio.c_cc[VREPRINT] = 0x12;  // Ctrl-R
    tio.c_cc[VWERASE]  = 0x17;  // Ctrl-W
    tio.c_cc[VLNEXT]   = 0x16;  // Ctrl-V
    tio.c_cc[VDISCARD] = 0x0f;  // Ctrl-O
    tio.c_cc[VMIN]     = 1;
    tio.c_cc[VTIME]    = 0;

    tcsetattr(fd, TCSANOW, &tio);
}

} // namespace

extern "C" {

/**
 * forkpty() で PTY を作成し、子プロセスで execve() する。
 * 戻り値: fd と pid をパックした jlong。上位 32bit が fd、下位 32bit が pid。
 */
JNIEXPORT jlong JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_nativeCreate(
        JNIEnv* env,
        jobject /* companion */,
        jstring jcmd,
        jobjectArray jargs,
        jobjectArray jenv,
        jstring jcwd,
        jint rows,
        jint cols) {

    const char* cmd = env->GetStringUTFChars(jcmd, nullptr);
    const char* cwd = env->GetStringUTFChars(jcwd, nullptr);
    char** argv = to_c_string_array(env, jargs);
    char** envp = to_c_string_array(env, jenv);

    LOGI("Creating PTY: cmd=%s, cwd=%s, rows=%d, cols=%d", cmd, cwd, rows, cols);

    struct winsize ws;
    ws.ws_row = rows;
    ws.ws_col = cols;
    ws.ws_xpixel = 0;
    ws.ws_ypixel = 0;

    int master_fd = -1;
    pid_t pid = forkpty(&master_fd, nullptr, nullptr, &ws);

    if (pid < 0) {
        LOGE("forkpty failed: %s", strerror(errno));
        env->ReleaseStringUTFChars(jcmd, cmd);
        env->ReleaseStringUTFChars(jcwd, cwd);
        free_string_array(argv);
        free_string_array(envp);
        return (jlong) 0xFFFFFFFFFFFFFFFFULL;  // fd=-1, pid=-1 をパック
    }

    if (pid == 0) {
        // ───────── 子プロセス ─────────
        // 制御端末になる
        setsid();
        ioctl(0, TIOCSCTTY, 0);

        // 作業ディレクトリ変更
        if (chdir(cwd) != 0) {
            LOGW("chdir to %s failed: %s", cwd, strerror(errno));
        }

        // termios 設定
        setup_terminal_modes(STDIN_FILENO);

        // シグナルを既定値に戻す。リアルタイムシグナルも含める: アプリ側が一部 (36 / 38) を
        // 無視にしており、無視は exec を越えて端末内の全プロセスへ引き継がれる。
        // 範囲外の番号は EINVAL で何も起きない。
        for (int sig = 1; sig <= 64; ++sig) {
            signal(sig, SIG_DFL);
        }

        // シグナルマスクも空に戻す。fork した Java スレッドは ART が SIGPIPE / SIGUSR1 /
        // SIGQUIT をブロックしており、マスクは exec を越えて端末内の全プロセスへ引き継がれる。
        // そのままだと SIGPIPE が届かず `cmd | head` の書き手が終わらない、SIGUSR1 の trap が
        // 永久に呼ばれない、Ctrl+\ が効かない、という形で「止まる」。
        sigset_t none;
        sigemptyset(&none);
        sigprocmask(SIG_SETMASK, &none, nullptr);

        // umask を Linux のふつうの値にする。アプリのプロセスは 0077 で、exec を越えて引き継がれるため、
        // 端末の中で作るファイル・フォルダが全部「本人だけ」の権限になっていた。
        umask(022);

        // execve で置き換え
        execve(cmd, argv, envp);

        // ここに来たら失敗
        LOGE("execve(%s) failed: %s", cmd, strerror(errno));
        _exit(127);
    }

    // ───────── 親プロセス ─────────
    LOGI("PTY created successfully: pid=%d, master_fd=%d", pid, master_fd);

    // master_fd を非ブロッキングモードに「しない」（read で待ちたい）
    // ただし O_CLOEXEC は付けておく
    int flags = fcntl(master_fd, F_GETFD);
    fcntl(master_fd, F_SETFD, flags | FD_CLOEXEC);

    env->ReleaseStringUTFChars(jcmd, cmd);
    env->ReleaseStringUTFChars(jcwd, cwd);
    free_string_array(argv);
    free_string_array(envp);

    // fd と pid をパック
    return ((jlong)master_fd << 32) | ((jlong)pid & 0xFFFFFFFF);
}

JNIEXPORT void JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_nativeResize(
        JNIEnv* /* env */,
        jobject /* companion */,
        jint fd,
        jint rows,
        jint cols) {
    struct winsize ws;
    ws.ws_row = rows;
    ws.ws_col = cols;
    ws.ws_xpixel = 0;
    ws.ws_ypixel = 0;
    if (ioctl(fd, TIOCSWINSZ, &ws) != 0) {
        LOGW("TIOCSWINSZ failed: %s", strerror(errno));
    }
}

JNIEXPORT void JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_nativeSendSignal(
        JNIEnv* /* env */,
        jobject /* companion */,
        jint pid,
        jint signal) {
    if (kill(pid, signal) != 0) {
        LOGW("kill(%d, %d) failed: %s", pid, signal, strerror(errno));
    }
}

JNIEXPORT jboolean JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_nativeIsAlive(
        JNIEnv* /* env */,
        jobject /* companion */,
        jint pid) {
    // kill(pid, 0) で生存確認
    if (kill(pid, 0) == 0) {
        return JNI_TRUE;
    }
    return JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_nativeGetExitCode(
        JNIEnv* /* env */,
        jobject /* companion */,
        jint pid) {
    int status = 0;
    pid_t result = waitpid(pid, &status, WNOHANG);
    if (result == pid) {
        if (WIFEXITED(status)) {
            return WEXITSTATUS(status);
        } else if (WIFSIGNALED(status)) {
            return 128 + WTERMSIG(status);
        }
    }
    return -1;
}

JNIEXPORT jint JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_nativeWaitFor(
        JNIEnv* /* env */,
        jobject /* companion */,
        jint pid) {
    int status = 0;
    pid_t result;
    do { result = waitpid(pid, &status, 0); } while (result < 0 && errno == EINTR);
    if (result < 0) {
        return -1;
    }
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}

/**
 * tcgetpgrp(fd) ラッパー。PTY master fd の前景プロセスグループ ID を返す。
 * シェルが対話プロンプトで待機中ならシェル自身の pgid、TUI が走っているならその TUI の
 * pgid を返す。fd が無効 / 端末でない場合は -1 (errno は無視)。
 *
 * 用途: 行儀の悪い TUI (nvlg 等) が exit 時にマウスレポートを切り忘れたまま戻ってきた
 * とき、UI 層が「いまシェルが前景か / 子プロセスが前景か」を判定するために使う。
 * mouseEnabled が stale で残っていてもシェル前景なら wheel を流さない、という分岐に
 * 使うので、毎スワイプで 1 回呼ばれる前提 (ioctl コストは無視できる)。
 */
JNIEXPORT jint JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_nativeForegroundPgid(
        JNIEnv* /* env */,
        jobject /* companion */,
        jint fd) {
    pid_t pgid = tcgetpgrp(fd);
    if (pgid < 0) return -1;
    return (jint) pgid;
}

/**
 * 端末が「打った文字を表示しない」状態か (termios の ECHO が落ちているか)。
 * パスワードの入力待ちをプロンプトの文言ではなく端末の状態で見分けるために使う。
 * 1 = 表示しない / 0 = 表示する / -1 = 取得失敗。
 */
JNIEXPORT jint JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_nativeEchoOff(
        JNIEnv* /* env */,
        jobject /* companion */,
        jint fd) {
    struct termios tio;
    if (tcgetattr(fd, &tio) != 0) return -1;
    return (tio.c_lflag & ECHO) ? 0 : 1;
}

JNIEXPORT void JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_nativeClose(
        JNIEnv* /* env */,
        jobject /* companion */,
        jint fd,
        jint pid) {
    LOGI("Closing PTY: fd=%d, pid=%d", fd, pid);
    if (fd >= 0) close(fd);
    int status;
    const auto pollChild = [&]() {
        pid_t result;
        do { result = waitpid(pid, &status, WNOHANG); } while (result < 0 && errno == EINTR);
        return result;
    };
    // A concurrent reader may already have reaped this child. Never signal a reused PID.
    if (pollChild() != 0) return;
    // SIGHUP 送信
    kill(pid, SIGHUP);
    // 1秒待ってまだ生きていたら SIGKILL
    for (int i = 0; i < 10; ++i) {
        usleep(100 * 1000);  // 100ms
        if (pollChild() != 0) return;
    }
    if (kill(pid, 0) == 0) {
        kill(pid, SIGKILL);
    }
    // Do not return to filesystem deletion until the killed engine has exited.
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
}

/**
 * int fd から java.io.FileDescriptor オブジェクトを生成。
 * リフレクションで private コンストラクタを叩く。
 */
JNIEXPORT jobject JNICALL
Java_com_zerotoship_z2term_pty_PtyProcess_createFileDescriptor(
        JNIEnv* env,
        jobject /* companion */,
        jint fd) {
    jclass fdClass = env->FindClass("java/io/FileDescriptor");
    if (!fdClass) return nullptr;

    jmethodID ctor = env->GetMethodID(fdClass, "<init>", "()V");
    if (!ctor) return nullptr;

    jobject fdObject = env->NewObject(fdClass, ctor);
    if (!fdObject) return nullptr;

    // descriptor フィールドに fd を設定
    jfieldID descriptorField = env->GetFieldID(fdClass, "descriptor", "I");
    if (descriptorField) {
        env->SetIntField(fdObject, descriptorField, fd);
    }
    return fdObject;
}

#ifndef NDEBUG
/**
 * USB Host API が開いた usbfs fd を別プロセスへ SCM_RIGHTS で渡し、受信側から
 * USBDEVFS_CONNECTINFO を実行できるかを確かめる debug 専用スパイク。
 *
 * 子は fork 時に継承した元 fd を先に閉じ、recvmsg() で受け取った fd だけを使う。
 * これにより「同じ fd を子がたまたま継承して動いた」を成功と数えない。
 */
JNIEXPORT jstring JNICALL
Java_com_zerotoship_z2term_usb_UsbHostProbeActivity_nativeProbeUsbFd(
        JNIEnv* env,
        jobject /* activity */,
        jint usb_fd) {
    struct ProbeResult {
        int stage;
        int rc;
        int error_no;
        unsigned int devnum;
        unsigned char slow;
        unsigned char padding[3];
    };

    int sockets[2] = {-1, -1};
    if (socketpair(AF_UNIX, SOCK_DGRAM | SOCK_CLOEXEC, 0, sockets) != 0) {
        char text[160];
        snprintf(text, sizeof(text), "socketpair failed: errno=%d (%s)", errno, strerror(errno));
        return env->NewStringUTF(text);
    }

    pid_t child = fork();
    if (child < 0) {
        int saved_errno = errno;
        close(sockets[0]);
        close(sockets[1]);
        char text[160];
        snprintf(text, sizeof(text), "fork failed: errno=%d (%s)", saved_errno, strerror(saved_errno));
        return env->NewStringUTF(text);
    }

    if (child == 0) {
        close(sockets[0]);
        close(usb_fd);

        ProbeResult result{};
        result.stage = 1;

        char marker = 0;
        struct iovec iov = {&marker, sizeof(marker)};
        char control[CMSG_SPACE(sizeof(int))] = {};
        struct msghdr message = {};
        message.msg_iov = &iov;
        message.msg_iovlen = 1;
        message.msg_control = control;
        message.msg_controllen = sizeof(control);

        int received_fd = -1;
        if (recvmsg(sockets[1], &message, 0) < 0) {
            result.error_no = errno;
        } else {
            for (struct cmsghdr* cmsg = CMSG_FIRSTHDR(&message);
                 cmsg != nullptr;
                 cmsg = CMSG_NXTHDR(&message, cmsg)) {
                if (cmsg->cmsg_level == SOL_SOCKET && cmsg->cmsg_type == SCM_RIGHTS &&
                    cmsg->cmsg_len >= CMSG_LEN(sizeof(int))) {
                    memcpy(&received_fd, CMSG_DATA(cmsg), sizeof(received_fd));
                    break;
                }
            }
            if (received_fd < 0) {
                result.error_no = EBADMSG;
            } else {
                result.stage = 2;
                struct usbdevfs_connectinfo info = {};
                errno = 0;
                result.rc = ioctl(received_fd, USBDEVFS_CONNECTINFO, &info);
                result.error_no = result.rc == 0 ? 0 : errno;
                result.devnum = info.devnum;
                result.slow = info.slow;
                close(received_fd);
            }
        }

        (void) send(sockets[1], &result, sizeof(result), 0);
        close(sockets[1]);
        _exit(0);
    }

    close(sockets[1]);

    char marker = 1;
    struct iovec iov = {&marker, sizeof(marker)};
    char control[CMSG_SPACE(sizeof(int))] = {};
    struct msghdr message = {};
    message.msg_iov = &iov;
    message.msg_iovlen = 1;
    message.msg_control = control;
    message.msg_controllen = sizeof(control);
    struct cmsghdr* cmsg = CMSG_FIRSTHDR(&message);
    cmsg->cmsg_level = SOL_SOCKET;
    cmsg->cmsg_type = SCM_RIGHTS;
    cmsg->cmsg_len = CMSG_LEN(sizeof(int));
    memcpy(CMSG_DATA(cmsg), &usb_fd, sizeof(usb_fd));

    if (sendmsg(sockets[0], &message, 0) < 0) {
        int saved_errno = errno;
        kill(child, SIGKILL);
        waitpid(child, nullptr, 0);
        close(sockets[0]);
        char text[160];
        snprintf(text, sizeof(text), "SCM_RIGHTS send failed: errno=%d (%s)",
                 saved_errno, strerror(saved_errno));
        return env->NewStringUTF(text);
    }

    struct pollfd poll_fd = {sockets[0], POLLIN, 0};
    if (poll(&poll_fd, 1, 5000) <= 0) {
        int saved_errno = errno;
        kill(child, SIGKILL);
        waitpid(child, nullptr, 0);
        close(sockets[0]);
        char text[160];
        snprintf(text, sizeof(text), "probe timed out: errno=%d (%s)",
                 saved_errno, strerror(saved_errno));
        return env->NewStringUTF(text);
    }

    ProbeResult result{};
    ssize_t received = recv(sockets[0], &result, sizeof(result), 0);
    close(sockets[0]);
    waitpid(child, nullptr, 0);
    if (received != sizeof(result)) {
        char text[160];
        snprintf(text, sizeof(text), "invalid probe reply: bytes=%zd", received);
        return env->NewStringUTF(text);
    }

    char text[240];
    if (result.stage < 2) {
        snprintf(text, sizeof(text), "SCM_RIGHTS receive failed: errno=%d (%s)",
                 result.error_no, strerror(result.error_no));
    } else if (result.rc != 0) {
        snprintf(text, sizeof(text),
                 "USBDEVFS_CONNECTINFO failed after SCM_RIGHTS: errno=%d (%s)",
                 result.error_no, strerror(result.error_no));
    } else {
        snprintf(text, sizeof(text),
                 "PASS: SCM_RIGHTS + USBDEVFS_CONNECTINFO (devnum=%u, slow=%u)",
                 result.devnum, result.slow);
    }
    return env->NewStringUTF(text);
}
#endif

} // extern "C"

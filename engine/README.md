# engine — 新しい実行エンジンの開発場所

試作のエンジンの名前 **z2k** は「z2（z2term の z2root・z2c・z2-* と同じ並び）+ k（kernel）」。

z2term の次の実行エンジン（z2root の後継）を作るための場所。
目標は「Android の Linux カーネルを利用しながら、ユーザー空間で Linux カーネルの互換機能を実装する、高速な Linux 実行エンジン」。

- `bench/` と `probe/` はアプリのビルドに含まれない（測定・確認用）。
- `proto/z2k.c` だけは 1.0.217 からアプリに同梱する（`scripts/build-z2k.sh` → `libz2k.so`、Gradle の `buildZ2kNative`）。
  1.2.0 から実行エンジンの既定（それまでは ⚙設定 › Linux環境 › 実行エンジン で選んだときだけ）。z2root と同じ起動引数を受け付ける。

## 構成

| 場所 | 中身 |
|---|---|
| `bench/` | 段階 0: syscall の処理方式ごとの速さを比べる測定プログラム（`build.sh` は probe もまとめてビルドする） |
| `probe/` | 段階 0: SIGSYS 方式の落とし穴の確認（exec・シグナル・重ねがけ・実プログラムへの差し込み） |
| `proto/` | 段階 1 の試作 `z2k`: exec した先でも処理役を続けさせるローダー（C ライブラリなし・固定番地） |

## 段階 0 の測定

```sh
bash engine/bench/build.sh          # /tmp/z2bench/z2bench ができる
bash engine/bench/run.sh z2root     # z2root のタブで
```

結果は `/tmp/z2bench/results/<名札>-<日時>.txt` に残る。

測る前に条件をそろえる: 充電を外す・画面は点けたまま・他のアプリを閉じる・端末が冷えてから。

| 測定名 | 見ているもの |
|---|---|
| `getppid` | 何も挟まない syscall（ネイティブの基準） |
| `getppid.filter` | 対象外のフィルタを 1 本足したときの上乗せ（新エンジンの「直接通過」） |
| `getppid.sigsys` / `getcwd.sigsys` | SIGSYS でプロセスの中で答えを作る（新エンジンの本命） |
| `getppid.forward` | SIGSYS で受けて本物を代わりに呼ぶ。z2root が捕まえない番号なので、SIGSYS の上乗せだけが出る |
| `getcwd` / `open_close` | そのまま実行。z2root では ptrace を通る（z2root の基準） |
| `open_close.sigsys` | SIGSYS で受けて本物の syscall を代わりに呼ぶ（パス変換などの形） |
| `fork_wait` / `fork_exec` / `thread` / `futex` | プロセス・スレッドまわり |

root 端末でなくても測れる。ネイティブの基準は z2root が捕まえない `getppid`、
z2root の ptrace の重さは `getcwd` と `getcwd.sigsys` の差で見る。
`open_close.sigsys` は、代わりに呼んだ `openat` も z2root の ptrace を通る（二重になる）ので参考扱い。
SIGSYS の上乗せだけを見るなら `getppid.forward` と `getppid` の差を使う。

⚠ **z2root の上では SIGSYS の数字は上限になる。** z2root はどのシグナルも一度 ptrace で止めてから届ける
（印付きの SIGSYS はそのまま渡すが、止まる回数は減らない）。本当の SIGSYS の速さは、
z2root の外（アプリに同梱した実行ファイル）で測る必要がある。

### z2root と z2k の比較（2026-12-28・1.2.214・充電なし・Arch Linux）

z2root → z2k → z2k → z2root の順に `run.sh` を 1 本ずつ流し、2 回の中央値を平均した。README の表はこの値。

| 測定名 | z2root | z2k | z2root ÷ z2k |
|---|---|---|---|
| `getppid.filter` | 0.39 µs | 1.72 µs | 0.23 |
| `getppid.sigsys` | 26.1 µs | 6.2 µs | 4.2 |
| `getcwd`（読み替えあり） | 55.0 µs | 6.0 µs | 9.1 |
| `open_close`（読み替えあり） | 65.4 µs | 19.2 µs | 3.4 |
| `fork_wait` | 2.06 ms | 1.98 ms | 1.04 |
| `fork_exec` | 17.9 ms | 13.5 ms | 1.32 |
| `thread` | 635 µs | 317 µs | 2.0 |
| `spawn300` | 6486 ms | 4575 ms | 1.42 |
| `python_x10` | 884 ms | 561 ms | 1.6 |
| `python_walk` | 8151 ms | 2763 ms | 2.9 |
| `find_usr` | 1643 ms | 763 ms | 2.2 |
| `pacman_Qi` | 711 ms | 321 ms | 2.2 |
| `git_status` | 395 ms | 137 ms | 2.9 |

- 12-09 の表とは日も端末の状態も違うので、時間どうしは比べない。同じ日の z2root との比で見る
- `fork_wait` は比が 0.61 → 1.04。1.2.208 で、fork した子が最初に処理役へ入るときの準備と、終わるときの `/proc` の確認をなくした（下の前後の比較）

### z2root と z2k の比較（2026-12-09・1.1.133・充電なし・Arch Linux）

既定を z2k にする前に、同じ `run.sh` を z2root と z2k のタブで 1 本ずつ流した中央値（`/root/z2work/z2bench-ab.sh`）。
11-24 より z2k のフィルタが増えた（`Seccomp_filters` 17 → 22）ぶん、何もしない syscall の上乗せ（`getppid.filter`）は大きくなった。

| 測定名 | z2root | z2k | z2root ÷ z2k |
|---|---|---|---|
| `getppid.filter` | 0.42 µs | 1.69 µs | 0.25 |
| `getppid.sigsys` | 29.0 µs | 6.0 µs | 4.8 |
| `getcwd`（読み替えあり） | 71.1 µs | 5.9 µs | 12.0 |
| `open_close`（読み替えあり） | 75.1 µs | 19.5 µs | 3.8 |
| `fork_wait` | 1.53 ms | 2.53 ms | 0.61 |
| `fork_exec` | 16.7 ms | 12.0 ms | 1.39 |
| `thread` | 526 µs | 424 µs | 1.24 |
| `futex` | 15.9 µs | 3.9 µs | 4.1 |
| `sh_loop` | 116 ms | 97 ms | 1.2 |
| `spawn300` | 5731 ms | 4256 ms | 1.35 |
| `python_x10` | 608 ms | 580 ms | 1.05 |
| `python_walk` | 3616 ms | 1699 ms | 2.1 |
| `find_usr` | 973 ms | 449 ms | 2.2 |
| `pacman_Qi` | 581 ms | 302 ms | 1.9 |
| `git_status` | 352 ms | 140 ms | 2.5 |

- `fork_wait` はこのとき z2k のほうが遅かった（1.2.208 で直した。上の 2026-12-28 の表）

`fork_wait` の前後の比較（2026-12-28・moto g66j・adb のシェルから同じ CPU に固定・中央値。z2root とは条件が違うので比べない）:

| | z2k なし | 1.2.207 | 1.2.208 |
|---|---|---|---|
| 速い CPU | 318 µs | 668 µs | 547 µs |
| 遅い CPU | 691 µs | 1224 µs | 993 µs |
| 子のページ違反 | 24 回 | 38 回 | 28 回 |

### z2root と z2k の比較（2026-11-24・1.0.222・moto g66j・充電なし）

アプリに同梱した z2k（z2root の外）と z2root で、同じ `run.sh` を流した中央値。

| 測定名 | z2root | z2k | z2root ÷ z2k |
|---|---|---|---|
| `getcwd`（読み替えあり） | 40.6 µs | 3.2 µs | 12.8 |
| `open_close`（読み替えあり） | 61.6 µs | 9.2 µs | 6.7 |
| `fork_wait` | 2.01 ms | 1.54 ms | 1.3 |
| `fork_exec` | 18.8 ms | 5.3 ms | 3.5 |
| `thread` | 622 µs | 299 µs | 2.1 |
| `futex` | 14.7 µs | 17.1 µs | 0.9 |
| `sh_loop` | 125 ms | 100 ms | 1.25 |
| `spawn300` | 6751 ms | 1981 ms | 3.4 |
| `python_x10` | 876 ms | 459 ms | 1.9 |
| `python_walk` | 4224 ms | 1011 ms | 4.2 |
| `find_usr` | 992 ms | 238 ms | 4.2 |
| `pacman_Qi` | 497 ms | 233 ms | 2.1 |
| `git_status` | 399 ms | 97 ms | 4.1 |

- z2k の `getppid.sigsys` / `getppid.forward`（1.9 µs）が、SIGSYS で受けて答えるときの上乗せの実測。z2root の上では 22〜35 µs だった（上限の数字）
- z2k の上の `getcwd.sigsys` と `open_close.sigsys` は「失敗」になる。z2bench が自分の SIGSYS の処理役を入れようとしても、z2k がそれを預かるため。測定の作りの問題で、z2k の不具合ではない
- z2k の結果は ssh（z2k の上の dropbear）から流した。ssh のセッションには `TZ` が無いので、記録の日時は `+0000` になる

## 段階 0 の落とし穴の確認

```sh
bash engine/probe/run.sh            # 結果は /tmp/z2bench/results/probe-<日時>.txt
```

## 試作ローダー z2k

```sh
bash engine/proto/build.sh          # /tmp/z2bench/z2k ができる
bash engine/proto/test.sh           # 確認。結果は /tmp/z2bench/results/z2k-<日時>.txt
/tmp/z2bench/z2k [--root=<rootfs>] [--bind=<ホスト>:<ゲスト>]... [--fakeroot] [--emu-ppid] [--trap=getcwd,...] [--debug] <プログラム> [引数...]
```

- **aarch64 と x86_64 で作れる**（1.1.131）。CPU は `cc -dumpmachine` で決まる（x86_64 の PC なら、その PC の gcc で
  `bash engine/proto/build.sh`）。CPU ごとの違いは `probe/z2arch.h` に集め、x86_64 では処理役の入口でレジスタを aarch64 の並びに
  詰め替え、x86_64 にだけある古い形（open・stat・rename・fork など）を *at・clone の形に読み替える。x86_64 の PC (Arch・gcc) で `test.sh` が 16 項目すべて通った (2026-12-10。rootfs の読み替えはイメージが無く未実施)。
  アプリ（`scripts/build-z2k.sh`）は arm64-v8a だけのまま
- 対象が execve すると、処理役が本物の execve で z2k 自身を起動し直す。フィルタは exec を越えて残り、
  起動し直した z2k は捕まる syscall を呼ぶ前に処理役を入れ直す
- C ライブラリを使わない（libc の起動処理は処理役を入れる前に捕まる syscall を呼ぶ）。固定の番地に置く
  （フィルタは処理役の入口の番地で判定するので、起動し直しても同じ番地にある必要がある）
- exec の前に実在・実行可能かを確かめて本物と同じ失敗を返す（PATH の候補を順に試すプログラム向け）
- `/proc/self/exe` は z2k ではなく、動いているプログラムの実体のパスを返す
- `clone3` には ENOSYS を返す（`CLONE_CLEAR_SIGHAND` が子の処理役を既定に戻すため。C ライブラリは clone へ切り替える）
- z2root の上で試すときだけ、exec のたびに z2root が挟むローダー（libz2root.so）からの syscall も通す
- `--root=<rootfs>`: その rootfs を `/` に見せる（`proto/z2path.h`）。パスを 1 段ずつたどり、`..` で外へ出さず、
  rootfs の中のシンボリックリンク（絶対パスも）を rootfs の中で解決する。`/proc`・`/dev`・`/sys` は素通し。
  `getcwd` と `/proc/self/fd` などのリンクは rootfs の中のパスに戻す
- 処理役は入口で**スレッドごとの専用スタック（128KB）に乗り換える**。プログラムのシグナル専用スタックの上で届いたときは、処理の間だけ専用スタックをシグナル専用スタックとして登録する（処理の途中で次のシグナルが届くと、プログラムのシグナル専用スタックの先頭に積まれて 1 回目の記録が壊れるため。gdb で起きた）。読み替えは 40KB ほど使うので、プログラムが用意した
  小さなシグナル専用スタック（bionic・Rust・Go）の上で動かすと溢れる
- 最初のスタックは最初から確保した 8MB の匿名メモリに置く（`[stack]` の自動伸長に頼らない）
- `--bind=<ホスト>:<ゲスト>`: フォルダを差し込む（中のリンクもゲスト側で解決する）。`/proc`・`/dev`・`/sys` は既定で差し込み、中はカーネルに任せる
- `--fakeroot`: uid・gid を 0 に見せる（`get*id`・`getgroups`・`stat` の持ち主）。Android のフィルタが止める `set*id`・chown・chmod 系は成功に、
  `accept` は同じ意味の `accept4` に読み替える（z2root と同じ表。z2root の外で Android の SIGSYS が処理役に直接届くため）
- 起動引数は z2root と同じ形も受け付ける: `-0`（=`--fakeroot`）/ `-r <rootfs>` / `-b <ホスト>[:<ゲスト>]` / `-w <最初の作業フォルダ>` /
  `--link2symlink`（ハードリンクが拒否されたら、z2root と同じく中身を写した別のファイルを作る。シンボリックリンクにすると、git が一時ファイルにリンクを張ってから消したとき指す先が無くなる）。コピー先のパスを stat されたら、リンク元がまだ在る間だけリンク元の inode を見せる（git 2.46 以降のローカル clone の確認向け。z2root と同じ）。`--kill-on-exit` と `--wait-tracees` は受け取って無視
- glibc 2.42 以降の termios2 の ioctl（Android が pty へのそれを拒否する）を、昔の番号に替えて呼ぶ（その 4 つの要求だけを引数で見て捕まえる）
- プロセスの名前（comm）とコマンドラインを、動いているプログラムのものに書き直す（exec し直すので、何もしないと全部 z2k になる）
- `chroot`（Android が止める）は rootfs の付け替えで代用する（root の見せかけのときだけ）。バインドは本物の chroot と同じく、新しい `/` の下のものだけ位置をずらして残す。`/proc`・`/dev`・`/sys` とその下は残す
- 最初の起動で、rootfs とバインドのホスト側をカーネルが返す形に直す（`/data/user/0/<pkg>` はカーネルの `getcwd` では `/data/data/<pkg>` になる。そろえないと作業フォルダをゲストのパスに戻せず、相対パスが rootfs の `/` 基準になる）
- root の見せかけで実効 uid が 0 のときは、chown 系・chmod 系の EPERM と EACCES を成功にする（`cp -a`・tar・pacman・screen の端末）
- Android が拒否する `/proc/stat`（btime だけ）・`/proc/uptime`・`/proc/loadavg`・`/proc/version` は、本物が EACCES のときだけ本当の値から作って返す（`ps`・`uptime`。z2root と同じ）
- 監査のソケット（`socket(AF_NETLINK, *, NETLINK_AUDIT)`）には EPROTONOSUPPORT を返す（PAM・sudo は EACCES を致命的とみなす。z2root と同じ）
- プログラム自身が入れる seccomp の守り（`file`・入れ子のエンジン・z2bench）は、先頭に「z2k 自身（`z2_raw_svc`）が呼んだ syscall は通す」を足してから本当に入れる。目印が z2k でない SIGSYS は、プログラムが登録した SIGSYS の処理へ渡す。守りの中の目印 0 の TRAP は、Android のアプリ用フィルタと見分けるため目印を書き換えて入れ、渡す前に 0 に戻す。そのままだと守りが z2k の処理役の syscall まで止めて落ちる（ptrace 方式の z2root には無い問題）
- AF_UNIX: `bind`・`connect` のパスを読み替え、sun_path（108 バイト）に入らないときは親フォルダの fd（900 以上・開いたまま）を通して `/proc/<pid>/fd/<番号>/<名前>` で指す（z2root の短いパスと同じ考え。self ではなく pid なのは、`getpeername` で相手の名前を戻せるように）。`getsockname`・`getpeername` のパスはゲストのパスへ戻す。root の見せかけのときは `sendmsg` の `SCM_CREDENTIALS` の uid・gid を本物の値で送り（見かけの 0 だと EPERM）、`recvmsg` で受け取った本物の値は 0 に見せる。`accept4`・`recvfrom`・`sendto` の場所は回数が多いので捕まえない
- `/proc` の中のリンクは、自分の大きなバッファで読み直してからゲストのパスに戻す（呼んだ側のバッファだと、長いホストのパスが途中で切れる）
- 実効 uid が 0 のとき、持ち主のビットだけが足りずに EACCES になったファイル操作は、ビットを一時的に足して呼び直す（z2root の §dac と同じ。読み取り専用のファイルへの書き込み・0555 のフォルダの中の削除など）。断られたときだけ動くので、普段の呼び出しには何も足さない
- FUSE（§fuse・1.0.246・`z2fuse.h`）: z2k がカーネルの FUSE の役をする。`/dev/fuse` の代わりに名前付きの dgram ソケット、mount で台帳へ、デーモンの read/write は送り主を unique で覚えて返す。使う側はマウント先の中のパスを FUSE の要求に、開いたファイルは空の memfd の見せかけ (800〜898 番・範囲の外へ dup されたらその番号だけのフィルタを足す)。⚠ ビルド未検証
- SysV IPC（§ipc・1.0.244・段階 3・`z2ipc.h`）: 186〜197 を受け、台帳 `/dev/shm/.z2k-ipc/registry` を全プロセスで共有する。排他は fcntl のロック、待ちは共有の futex、共有メモリの付けている数は `/proc/*/maps` で数える。⚠ ビルド未検証
- 名前空間（§ns・1.0.266・段階 4・`z2ns.h`）: UTS（ホスト名・ドメイン名）。名前空間ごとに memfd 1 枚を MAP_SHARED で共有し、exec では閉じない fd 977 で引き継ぐ（最後のプロセスが閉じると消える）。CLONE_NEWUTS を付けた unshare と fork の形の clone（処理役の中で本物の clone を呼び、子は写しの上で新しい名前空間に入ってから戻る）を受ける。uname・sethostname・setdomainname は、入ったプロセスにだけフィルタを足して捕まえる。1.0.267 から IPC も: §ipc の置き場 `.z2k-ipc` を名前空間ごとのフォルダ `ns-<名前>/` に分け、中の `alive` を仲間全員が flock の共有ロックで持つ（exec では fd 978）。誰も持たなくなったフォルダは次に作るときに片付ける（書き込み禁止のフォルダも先に書けるようにして消す・1.1.37）。1.0.268 から mount も: バインドの表を名前空間ごとのファイル `.z2k-mnt/ns-<名前>/alive` に置いて MAP_SHARED で共有し（exec では fd 979）、処理役の入り口で世代の番号を見て写し直す。mount・umount2・pivot_root は共有の表を書き換えるので、別のプロセスの `mount --bind` もシェルにすぐ効く。最初の名前空間もタブの起動で作る。chroot・Z2ROOT_ROOTFS= の後は自分だけの写し（"P"）。1.0.269 から pid も: 「本物 ↔ 見せる pid」の表を `.z2k-pid/ns-<名前>/alive` で共有し（exec では fd 958・959）、名前空間の中のプロセスにだけ getpid・kill・wait4・/proc の一覧などを捕まえるフィルタを足す。fork の形の clone（vfork の形も fork にする）は処理役の中で本物を呼んで見せる pid を返す。init には子の受け取り役を付ける。1.0.271 から `/proc/<pid>/ns/*` を開くと名前空間の実体を指す fd を返し、setns（pidfd を渡す nsenter の形も）でそこへ入る。入れ子・net などはまだ
- crun を動かすための直し（段階 4・1.0.274）: `/proc/self/exe` を開く・bind するときは動いているプログラム、fd で指すファイルの exec（fexecve）は封をした memfd に写して fd 956 から起動し直す、`/proc/<pid>/cmdline` の末尾の空の引数を落とす、`openat2` の RESOLVE_BENEATH・RESOLVE_IN_ROOT は ENOSYS、mount 先の `/proc/self/fd/<N>` はその fd のゲストのパス、`/proc/sys/kernel/cap_last_cap` などは決まった値、mknod の文字の装置はホストの同じ装置を差し込む（stat を断られる `/dev/full` などは本物と同じ種類・番号の stat を作り、開くときは `/dev/zero`）、`close_range` は z2k が exec の後へ渡す fd（899〜959・976〜1023）を残す（基本の番号 94/96）。バインドの表は 64 個
- user 名前空間（§userns・1.0.274・L1・root の見せかけのときだけ）: `unshare -U`・`clone(CLONE_NEWUSER)` を権限なしで受け、中では capability を全部・uid と gid は 65534。`/proc/self/{uid_map,gid_map,setgroups}` へ書いたものを次に処理役へ入ったとき（か exec の前）に当てる（`unshare -r` で中だけ root）。exec では cred の引数の後ろ `;W…` で渡す。ファイルの持ち主の見え方・ほかのプロセスの uid_map はまだ
- OverlayFS（§ovl・1.0.274・L1・`z2ovl.h`）: `mount -t overlay` の層の説明を置き場の `.z2k-ovl` に書いてバインドの表へ。名前は上の層 → 下の層で引き、書く前に写し上げ・作るときは whiteout を外す・消すときは whiteout（userxattr の形。`trusted.overlay.*` は `user.overlay.*` に読み替え）。層をまたぐフォルダの一覧は見せ用フォルダを作って開かせる。fd で書き換える操作の写し上げ・index・redirect_dir などはまだ
- pid 名前空間の init の見張り（1.0.274）: init が SIGKILL などで終わっても、表に入らない見張り（2 回 fork・fd を全部閉じて setsid・pidfd で待つ）が仲間に SIGKILL を送る
- cgroup（§cg・1.0.272・L1）: `<rootfs>/dev/shm/.z2k-cgroup` を `/sys/fs/cgroup` に差し込み、mkdir した cgroup に制御ファイルを作る。statfs は cgroup2・`/proc/<pid>/cgroup` は `0::/`。上限は効かない
- 見かけの capability（§cap・1.0.270・L1）: root の見せかけのとき capget・capset・prctl の bounding・ambient・securebits を受け、有効・許可・継承・bounding・ambient のビットの組で答える（capabilities(7) の規則。exec では cred の引数で渡して uid から決め直す）。`/proc/<pid>/status` の Cap 行も同じ値。本物の権限は変わらない
- netlink の代わり（§nl・1.0.243・段階 2）: NETLINK_ROUTE のソケットには AF_UNIX の対の片方を 960〜975 番で渡し、その番号への送受信だけを `z2trap_install_fdrange` で捕まえる。RTM_GETLINK は ioctl から作り、RTM_GETNEIGH は空、ほかは裏の本物（bind しない）へ回して答えを対へ置く。⚠ ビルド未検証
- 16KB ページ（1.0.241）: z2k は `-z max-page-size=16384` で作る（4KB の機種でも動く）。読み込みは AT_PAGESZ を使い、区切りのずれがページの倍数でない・隣と同じページに入るプログラム（16KB の機種で 4KB 区切りのもの）は、ファイルを写さず匿名のメモリへ読み込む（`load_img_copy`）。PT_PHDR が無いプログラムの AT_PHDR は e_phoff を含む LOAD の区切りから出し、FUSE の mmap の位置も AT_PAGESZ で確かめる（1.1.36）。試作用の `build.sh` も `-z max-page-size=16384`。⚠ 16KB の機種で未確認
- 起こすプログラムを z2k 自身が読むとき（`open_exec`）も、EACCES なら読みのビットを一時的に足す（1.0.238）。本物の execve は 0111 のファイルも動かせるが、z2k は自分で読んで並べるため。root の見せかけでなくても行う。⚠ 確かめ方の注意: z2root の上では z2root の §dac が先に肩代わりし、z2k の中に別のビルドの z2k を重ねると配置が変わって結果が当てにならない。アプリに組み込んだ z2k のタブで試す
- `Z2K_TRACE=<ファイル>`（ゲストのパス）を付けて起こしたプロセスと子孫は、z2k の扱った syscall を strace に近い書式（`<tid> <名前>(<引数>) = <戻り値>`、パスは rootfs の中のまま）で追記する。中で済ませた syscall は本物の strace には見えないため（z2root の `Z2ROOT_TRACE` に当たる）
- `Z2K_CRASHLOG=<ファイル>`（ゲストのパス・1.2.34）を付けて起こしたプロセスと子孫は、SIGSEGV・SIGBUS・SIGILL・SIGFPE・SIGABRT で終わるときだけ、番地・pc・lr・sp、それぞれの領域（`/proc/self/maps` の行）、フレームポインタでたどれた呼び出し元を追記する（z2root の `Z2ROOT_CRASHLOG` に当たる）。コンテナの中（OverlayFS）では `Z2K_TRACE` と同じく上の層に書き、まだ無いファイルでもよい（1.2.48。置き場のフォルダは要る）。処理役の無いシグナルには z2k のものを入れて、記録後に既定へ戻して同じ終わり方をさせる（問い合わせには既定と答える）。プログラムの処理役は包みから呼び、戻った・siglongjmp で抜けたら書かず、abort・exit_group・既定での送り直しで書く
- gdb: 子の z2k は読み込みが済むと本当のプログラムと auxv を固定番地の `g_info` に書いて `z2k_loaded_hook` を呼ぶ。デバッガ側の z2k は `wait4` で子の exec の知らせを預かり、そこに BRK を書いて読み込みが済むまで進めてから知らせを返し、`/proc/<pid>/exe`・`auxv` は `g_info` で答える。vfork の子の TRACEME は execve の直前まで遅らせる。vfork の子かどうかは、親とメモリを共有しているかで見る（1.2.212。前は `/proc/<親>/syscall` だけで見ていて、親が眠りにつく前だと「running」と出て見誤り、gdb と子が互いに待って止まった）。`/etc/gdb/gdbinit` には `handle SIGSYS nostop noprint pass` を足して見せる。⚠ 既知の限界: `nopass` にすると SIGSYS が処理役に届かず、z2k の処理が丸ごと抜ける (2026-11-25 常用機で確認: `sh -c` が最初の execve の後 `libreadline.so.8` を見つけられず 0177 で終わる)。SIGSYS 方式では直せない
- exec の envp の `Z2ROOT_ROOTFS=<パス>` で、そのプロセスと子孫の rootfs を切り替える（z2c run の約束。z2root と同じ。空の値で最初の rootfs へ戻る）
- root の見せかけのときは `set*id`・`setgroups` を自分で受け、見かけの uid・gid を z2root の §cred と同じ規則で覚える（実効 uid が 0 の間だけ何にでも変えられる。「何でも成功・常に 0」だと、権限を捨てたあと戻れないことを確かめる OpenSSH の sshd が落ちる）。exec では setuid ビットを当てて引き継ぐ。プロセスで 1 つ持つ。ほかのプロセスの値は、相手も z2k なら同じ番地の g_cred を process_vm_readv で読んで /proc/<pid>/status に出す（1.0.240。読めなければ本物の値を 0 に替えるだけ）

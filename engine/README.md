# engine — 新しい実行エンジンの開発場所

z2term の次の実行エンジン（z2root の後継）を作るための場所。
目標は「Android の Linux カーネルを利用しながら、ユーザー空間で Linux カーネルの互換機能を実装する、高速な Linux 実行エンジン」。

- `bench/` と `probe/` はアプリのビルドに含まれない（測定・確認用）。
- `proto/z2k.c` だけは 1.0.217 からアプリに同梱する（`scripts/build-z2k.sh` → `libz2k.so`、Gradle の `buildZ2kNative`）。
  裏設定の実行エンジンで「z2k（試作）」を選んだときだけ使われ、既定は z2root のまま。z2root と同じ起動引数を受け付ける。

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
- 処理役は入口で**スレッドごとの専用スタック（128KB）に乗り換える**。読み替えは 40KB ほど使うので、プログラムが用意した
  小さなシグナル専用スタック（bionic・Rust・Go）の上で動かすと溢れる
- 最初のスタックは最初から確保した 8MB の匿名メモリに置く（`[stack]` の自動伸長に頼らない）
- `--bind=<ホスト>:<ゲスト>`: フォルダを差し込む（中のリンクもゲスト側で解決する）。`/proc`・`/dev`・`/sys` は既定で差し込み、中はカーネルに任せる
- `--fakeroot`: uid・gid を 0 に見せる（`get*id`・`getgroups`・`stat` の持ち主）。Android のフィルタが止める `set*id`・chown・chmod 系は成功に、
  `accept` は同じ意味の `accept4` に読み替える（z2root と同じ表。z2root の外で Android の SIGSYS が処理役に直接届くため）
- 起動引数は z2root と同じ形も受け付ける: `-0`（=`--fakeroot`）/ `-r <rootfs>` / `-b <ホスト>[:<ゲスト>]` / `-w <最初の作業フォルダ>` /
  `--link2symlink`（ハードリンクが拒否されたら、z2root と同じく中身を写した別のファイルを作る。シンボリックリンクにすると、git が一時ファイルにリンクを張ってから消したとき指す先が無くなる）。`--kill-on-exit` と `--wait-tracees` は受け取って無視
- glibc 2.42 以降の termios2 の ioctl（Android が pty へのそれを拒否する）を、昔の番号に替えて呼ぶ（その 4 つの要求だけを引数で見て捕まえる）
- プロセスの名前（comm）とコマンドラインを、動いているプログラムのものに書き直す（exec し直すので、何もしないと全部 z2k になる）
- `chroot`（Android が止める）は rootfs の付け替えで代用する（root の見せかけのときだけ）。バインドは本物の chroot と同じく、新しい `/` の下のものだけ位置をずらして残す。`/proc`・`/dev`・`/sys` とその下は残す
- 最初の起動で、rootfs とバインドのホスト側をカーネルが返す形に直す（`/data/user/0/<pkg>` はカーネルの `getcwd` では `/data/data/<pkg>` になる。そろえないと作業フォルダをゲストのパスに戻せず、相対パスが rootfs の `/` 基準になる）
- root の見せかけのときは `fchownat`・`fchown` の EPERM を成功にする（`cp -a`・tar・pacman）
- root の見せかけのときは `set*id`・`setgroups` を自分で受けて常に成功にする（Android のフィルタは引数によってはカーネルへ通し EPERM になる。dropbear の認証の `setresuid(-1, 0, -1)`）。uid は 0 のまま見せる

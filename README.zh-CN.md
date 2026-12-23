# Z2Term — Zero 2 Terminal

[English](README.md) ・ [日本語](README.ja.md) ・ **简体中文**

[![Release](https://img.shields.io/github/v/release/orgsonai/z2term?include_prereleases&label=release)](https://github.com/orgsonai/z2term/releases/latest)
[![License](https://img.shields.io/github/license/orgsonai/z2term)](LICENSE)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3DDC84)

**一款能在手机上运行 Linux 的终端，且其 shell 能够直接控制手机本身** 无需 root，仅需一个 APK。**Docker 和 Podman 也无需虚拟机，直接在手机上运行。**

**[下载 (GitHub Releases)](https://github.com/orgsonai/z2term/releases/latest)** · **[F-Droid](https://f-droid.org/packages/com.zerotoship.z2term/)** · **[在浏览器中试用](https://orgsonai.github.io/z2term/)**（无需安装：页面中的手机模拟器会直接运行它）

## 它能做什么

```
z2term
├── 终端
│   ├── Linux ............ Alpine / Ubuntu / Arch / Kali，无需 root
│   ├── 容器 ............. Podman / Docker（默认引擎 z2k）
│   ├── 图形界面 ......... 在标签页中运行 Linux 桌面；启动 Linux 应用
│   └── 标签页 ........... 分屏视图；将单次输入广播至多个标签页
├── 连接
│   ├── 服务器 ........... SSH, SFTP, SMB, FTP, WebDAV
│   ├── 远程屏幕 ......... VNC, RDP
│   └── 设备 ............. USB 串口, Wi-Fi 串口
├── 自动化
│   ├── 触发器 ........... 在充电、特定时间、Wi-Fi 连接、短信、通知等状态下运行脚本...
│   ├── 屏幕宏 ........... 录制与回放点击和滑动操作，调整拖动速度
│   ├── 交互式 HTML ....... 触控本地可信页面，与宏交换数据
│   ├── 画板 ............. 触控绘图，重新打开草稿并导出高分辨率 PNG
│   └── AI ............... 让 AI 操作其他应用和串行设备 (MCP)
├── 更顺手的 Android 体验
│   ├── 边缘面板 ......... 从屏幕边缘调出命令和应用
│   ├── 快捷开关、小组件 . 从快捷设置和主屏幕运行宏
│   └── 图标 ............. 绘制你自己的通知和快捷开关图标
└── 日语输入
    ├── 假名-汉字 ........ 带有预测和学习功能的转换
    └── 系统键盘 ......... 在所有应用中使用相同的键盘

底层的一切：z2-* 命令，上面的每一项都能用一行 shell 完成
```


## 你可以用它做什么

- 在手机上通过 SSH 修复家里的服务器，无需走到电脑前
- 插上充电器时开始备份，并在完成后收到通知
- 将“每天早上打开应用并按下相同的按钮”变成宏
- 让 AI 为你操作应用，即使是没有 API 的应用
- 通过 Wi-Fi 访问路由器或微控制器的控制台，无需线缆
- 从手机输入到 PC，即使是在其登录屏幕上（附带树莓派 Pico 示例）
- 在手机的标签页内运行 Linux 桌面应用
- 用 Docker 启动一个系统容器，并通过 VNC 在标签页中打开它的桌面（无需虚拟机）

## z2-* 命令：用一行 shell 命令控制手机

通常需要应用按钮才能完成的事情变成了命令。大约有 40 个；`z2help` 列出了它们。

| 要做什么 | 运行 |
|---|---|
| 发送通知 | `z2-notify "构建完成"` |
| 在通知栏中提问并获取答案 | `name=$(z2-ask "分支名称？")` |
| 打开手电筒 | `z2-torch on` |
| 读取电量 | `z2-battery` |
| 语音播报 | `z2-say "早上好"` |
| 复制到剪贴板 | `z2-clip set "一些文本"` |

结合起来，手机上的事件可以运行 Linux 脚本：

```sh
# 当充电开始时，备份，然后发送通知
z2-when charge:start run '~/backup.sh && z2-notify "备份完成"'
```

即使应用关闭和重启，它依然有效。

## 屏幕截图

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/images/readme-terminal.png" width="180" alt="带有自定义键盘的 Arch Linux 终端"><br><sub>终端</sub></td>
    <td align="center" width="25%"><img src="docs/images/readme-gui.png" width="180" alt="Linux 桌面应用"><br><sub>Linux 桌面<br>(监视器: <a href="examples/z2mon.py">z2mon</a>)</sub></td>
    <td align="center" width="25%"><img src="docs/images/readme-automation.png" width="180" alt="自动化规则列表"><br><sub>自动化规则</sub></td>
    <td align="center" width="25%"><img src="docs/images/readme-edge.png" width="180" alt="悬浮在屏幕上的边缘面板"><br><sub>边缘面板</sub></td>
  </tr>
</table>

## 执行引擎

Linux 系统运行在 z2term 自己编写的执行引擎上（无需 root）。默认是 **z2k**。

- **z2k**（默认）：在程序自己的进程内（seccomp 的 SIGSYS）接住并处理它发出的系统调用。比从外部逐个拦截更快，还能运行 Podman / Docker 容器、FUSE，以及写入 U 盘（`z2-disk`）。由于不是虚拟机，容器使用与手机相同的 ARM（arm64）镜像。
- **z2root**：之前的引擎，从外部（ptrace）监视系统调用。如果某些东西在 z2k 上不能正常工作，可以在 ⚙ 设置 › Linux › 执行引擎 中选择它。

在 z2root 和 z2k 的标签页中运行同一测试的中位数（2026-12-09，Android 16 手机，8 核，未充电，Arch Linux）。

| 测试 | z2root | z2k | z2k 的速度 |
|---|---|---|---|
| `git status`（本仓库） | 352 ms | 140 ms | 2.5 倍 |
| `find /usr/lib -type f` | 973 ms | 449 ms | 2.2 倍 |
| 用 Python 对 `/usr/lib` 全部 stat | 3616 ms | 1699 ms | 2.1 倍 |
| `pacman -Qi` | 581 ms | 302 ms | 1.9 倍 |
| 启动 `true` 300 次 | 5731 ms | 4256 ms | 1.3 倍 |
| `getcwd`（含路径转换） | 71.1 µs | 5.9 µs | 12 倍 |
| 打开并关闭文件 | 75.1 µs | 19.5 µs | 3.8 倍 |
| `fork` 后等待子进程结束 | 1.53 ms | 2.53 ms | 0.6 倍（z2k 较慢） |

测量方法见 [engine/README.md](engine/README.md) 和 `engine/bench/`。

## 与 Termux 的对比

如果你想要最大的软件仓库和 Android 上最久经考验的工具，Termux 是正确的选择。Z2Term 的目标不同：**一个作为操作手机方式的终端，全在一个 APK 中。**

| 功能对比 | Z2Term | Termux + 附加组件 |
|---|---|---|
| Linux 发行版 | Alpine / Ubuntu / Arch / Kali · 使用 `z2compat` 进行 Linux 诊断和服务管理（Arch 可检查 AUR 的 ARM64 兼容性） | 使用 `proot-distro` 安装一个 |
| Linux GUI | 应用内的 GUI 标签页，支持音视频。相同的查看器可打开远程 VNC / RDP 桌面 | 独立的 X11、VNC 或 RDP 查看器应用 |
| 通过 shell 驱动 Android | 内置（约 40 个 `z2-*` 辅助命令） | 独立的配套应用 |
| 在设备事件上运行 | 内置（`z2-when`），带有自动化标签页、运行日志和终止开关 | 独立的配套应用，通常需要第三方自动化应用 |
| 日语输入 | 内置输入法，也可选为系统键盘 | 系统键盘 |
| SSH / SFTP, FTP, WebDAV, SMB 及 `sshd` | 内置；SSH 密钥由 Android Keystore 保存 | 自行安装软件包 |

两者都是 GPL-3.0 协议，并且都不收集遥测数据

## 下载和更新

- **GitHub Releases**：从 <https://github.com/orgsonai/z2term/releases/latest> 下载 `z2term-<version>.apk` 并点击安装（允许“安装未知应用”）。不在 Google Play 上分发。
- **F-Droid**：<https://f-droid.org/packages/com.zerotoship.z2term/>。F-Droid 从源码构建并使用自己的密钥签名。⚠ 签名与 GitHub APK 不同，因此不能相互覆盖安装（切换前需先卸载；这也会移除 Linux 环境）。

首次启动时，在 设置 › Linux 环境 中选择一个发行版(从官方源获取并通过 SHA-256 验证)，应用更新永远不会再次下载它。

要更新，请选择适合的方式：

- **在应用内**：设置 → 应用信息 → 检查更新。仅当您点击按钮时才会询问 GitHub。从终端运行：`z2-update`。
- **F-Droid**：如果您是从 F-Droid 安装的，请在那里更新。
- **自动更新**：将 `https://github.com/orgsonai/z2term` 添加到 [Obtainium](https://github.com/ImranR98/Obtainium) 以一键安装新版本。

## 文档

- [手册](docs/en/HANDBOOK.md): 如何使用所有功能
- [功能列表](docs/en/FEATURES.md): 它所做的所有事情，在一份列表中
- [让 AI 操作它](docs/en/AI-BRIDGE.md) · [屏幕宏](docs/en/ACTION-MACROS.md)
- [更新日志](docs/en/CHANGELOG.md)
- [构建](docs/en/BUILD.md)

## 许可证

为本项目编写的所有内容——包括应用（`app/src/main/java/**`）、原生代码（包括执行引擎 `app/src/main/cpp/**` 以及 z2k 引擎的 `engine/**`），还有本仓库中的脚本和文档——均根据 **GPL-3.0-only** 许可证授权。
版权所有 (c) 2026 Zero to Ship。对应源码 (GPL v3 §6)：<https://github.com/orgsonai/z2term>（全文见根目录 `LICENSE`）。
唯一的例外是为本应用制作的字体 Z2 Mono（OFL-1.1）。捆绑的第三方软件、字体和词典数据遵循下表所列的各自许可证。
捆绑的第三方声明可从 设置 → OSS 许可证 中获取。

## 内置开源软件及对应源码

| 内置项 | 许可证 | 如何获取对应源码 |
|---|---|---|
| ZXing Core 3.5.3 | Apache-2.0 | [zxing/zxing 3.5.3](https://github.com/zxing/zxing/tree/zxing-3.5.3) |
| ZXing Android Embedded 4.3.0 | Apache-2.0 | [journeyapps/zxing-android-embedded v4.3.0](https://github.com/journeyapps/zxing-android-embedded/tree/v4.3.0) |
| AndroidX / Jetpack Compose | Apache-2.0 | [Android Open Source Project](https://android.googlesource.com/) |
| Kotlin 标准库 / 协程 1.7.3 | Apache-2.0 | [JetBrains/kotlin](https://github.com/JetBrains/kotlin) / [kotlinx.coroutines 1.7.3](https://github.com/Kotlin/kotlinx.coroutines/tree/1.7.3) |
| JSch / JZlib / jBCrypt | BSD-3-Clause / ISC | [mwiede/jsch](https://github.com/mwiede/jsch) / [ymnk/jzlib](https://github.com/ymnk/jzlib) / [jBCrypt](https://www.mindrot.org/projects/jBCrypt/) |
| usb-serial-for-android 3.12.0 | MIT | [mik3y/usb-serial-for-android 3.12.0](https://github.com/mik3y/usb-serial-for-android/tree/3.12.0) |
| OkHttp 5.3.0 | Apache-2.0 | [square/okhttp](https://github.com/square/okhttp) |
| Okio 3.16.2 | Apache-2.0 | [square/okio 3.16.2](https://github.com/square/okio/tree/3.16.2) |
| SMBJ 0.15.0 | Apache-2.0 | [hierynomus/smbj v0.15.0](https://github.com/hierynomus/smbj/tree/v0.15.0) |
| asn-one 0.6.0 | Apache-2.0 | [hierynomus/asn-one v0.6.0](https://github.com/hierynomus/asn-one/tree/v0.6.0) |
| MBassador 1.3.2 | MIT | [bennidi/mbassador](https://github.com/bennidi/mbassador) |
| SLF4J API 2.0.18 | MIT | [qos-ch/slf4j v2.0.18](https://github.com/qos-ch/slf4j/tree/v_2.0.18) |
| Bouncy Castle 1.85.2 | MIT | [bcgit/bc-java r1rv85v2](https://github.com/bcgit/bc-java/tree/r1rv85v2) |
| XZ for Java | 0BSD | [Tukaani XZ for Java](https://tukaani.org/xz/java.html) |
| Guava ListenableFuture 1.0 | Apache-2.0 | [google/guava](https://github.com/google/guava) |
| JetBrains Java Annotations 23.0.0 | Apache-2.0 | [JetBrains/java-annotations](https://github.com/JetBrains/java-annotations) |
| Fira Code / IBM Plex Mono / JetBrains Mono | OFL-1.1 | [tonsky/FiraCode](https://github.com/tonsky/FiraCode) / [IBM/plex](https://github.com/IBM/plex) / [JetBrains/JetBrainsMono](https://github.com/JetBrains/JetBrainsMono) |
| Z2 Mono (为本应用制作；生成器位于 `scripts/z2-mono/`) | OFL-1.1 | 本仓库 |
| SKK-JISYO.L (捆绑字典 `z2dict.txt` 的源文件) | GPL-2.0-or-later | [skk-dev/dict](https://github.com/skk-dev/dict) |
| IPADIC (mecab-ipadic 2.7.0-20070801; `kkc_lex.tsv` / `kkc_matrix.bin` / `kkc_names.tsv` 的源文件) | NAIST license | [taku910/mecab](https://github.com/taku910/mecab) |
| Mozc 词典 (可后续添加的转换词典 `kkc_mozc.dic` 的源文件；不包含在 APK 中) | BSD-3-Clause / NAIST license (源自 IPADIC 的词条) / Public Domain (源自冲绳词典的词条) | [google/mozc](https://github.com/google/mozc/tree/master/src/data/dictionary_oss) |
| 日语维基百科 (共现数据 `kkc_colloc.bloom`、频率校正 `kkc_freq.tsv`、补全词表 `kkc_predict.tsv` 及下一词表 `kkc_next.tsv` 的源文件) | CC BY-SA 4.0 | [jawiki dumps](https://dumps.wikimedia.org/jawiki/) |

从设置屏幕 → “OSS 许可证 / 对应源码”，您也可以在应用内浏览/显示此信息（许可证全文放置在 `assets/licenses/` 中）

## 分发策略

| 渠道 | 状态 |
|---|---|
| **GitHub Releases / 直接下载 APK** | 主要渠道；每个版本一个 APK |
| **F-Droid** | 已发布，使用 F-Droid 的密钥签名：<https://f-droid.org/packages/com.zerotoship.z2term/>。运行时下载 rootfs；完全源码构建的引擎（`docs/FDROID.md`） |
| **Google Play** | 暂无分发计划 |

## SSH 服务器 (sshd) 的默认行为

终端内的 `sshd` 命令默认启动为 **仅绑定 127.0.0.1 + 仅密钥认证**
（dropbear 包装，`SshdScript.kt`）。要在局域网/广域网中公开它，请明确指定：

```sh
sshd --lan          # 绑定所有网卡；如果 ~/.ssh/authorized_keys 为空则拒绝启动
Z2_SSHD_LAN=1 sshd  # 也可以通过环境变量生效
```

## 相关链接

- [Zero to Ship Project](https://github.com/orgsonai)
- [Termux](https://github.com/termux/termux-app) - 参考实现
- z2k / z2root — 包含在此仓库中的源码构建用户空间 Linux 引擎（默认 z2k；可以在 ⚙ 设置 › Linux › 执行引擎 中选择 z2root）
- [Alpine Linux](https://alpinelinux.org/) - 主要发行版

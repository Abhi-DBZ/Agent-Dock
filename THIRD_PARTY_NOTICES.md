# Third-party notices

AgentDock includes the software below. Licence texts are in [`licences/`](licences).

| Part | Version | Licence | Source |
|---|---|---|---|
| proot and its loader (`libproot.so`, `libproot-loader.so`) | 5.1.107.105, unchanged Termux build | [GPL 2.0](licences/GPL-2.0.txt) | [source](https://github.com/termux/proot/archive/v5.1.107.105.zip), [build recipe](https://github.com/termux/termux-packages/tree/master/packages/proot) |
| talloc (`libtalloc.so`) | 2.6.0, unchanged Termux build | [LGPL 3.0](licences/LGPL-3.0.txt) with [GPL 3.0](licences/GPL-3.0.txt) | [source](https://www.samba.org/ftp/talloc/talloc-2.6.0.tar.gz), [build recipe](https://github.com/termux/termux-packages/tree/master/packages/libtalloc) |
| libandroid-shmem | 0.7, unchanged Termux build | [BSD 3-Clause](licences/libandroid-shmem.txt) | [source](https://github.com/termux/libandroid-shmem/archive/refs/tags/v0.7.tar.gz) |
| terminal-emulator and terminal-view (`terminal/`) | from termux-app 0.118.3, unchanged | [Apache 2.0](licences/Apache-2.0.txt) | [source](https://github.com/termux/termux-app/tree/v0.118.3) |
| Jetpack Compose, Material 3, AndroidX, Material Icons | see `app/build.gradle.kts` | [Apache 2.0](licences/Apache-2.0.txt) | [source](https://github.com/androidx/androidx) |
| Kotlin, kotlinx.coroutines | see `build.gradle.kts` | [Apache 2.0](licences/Apache-2.0.txt) | [source](https://github.com/JetBrains/kotlin) |
| sherpa-onnx, with ONNX Runtime | 2.0.4 | [Apache 2.0](licences/Apache-2.0.txt), [MIT](https://github.com/microsoft/onnxruntime/blob/main/LICENSE) | [source](https://github.com/k2-fsa/sherpa-onnx), [ONNX Runtime](https://github.com/microsoft/onnxruntime) |
| Apache Commons Compress, IO, Lang and Codec | 1.28.0 | [Apache 2.0](licences/Apache-2.0.txt) | [source](https://github.com/apache/commons-compress) |
| MaterialKolor | 4.1.1 | [MIT](https://github.com/jordond/MaterialKolor/blob/main/LICENSE) | [source](https://github.com/jordond/MaterialKolor) |
| Jersey 15, JetBrains Mono, Share Tech Mono, VT323 (letters of the themes) | Google Fonts, unchanged | [SIL Open Font License 1.1](app/src/main/assets/licenses/fonts.txt) | [source](https://github.com/google/fonts/tree/main/ofl) |

proot runs as a separate program; AgentDock's own code is not linked with it. If a source link stops working, open an issue
and the source will be provided.

Downloaded during setup, not included: the Ubuntu base image (Canonical and others, each package under its own licence) and
Claude Code (Anthropic, under Anthropic's terms).

Downloaded only when the user wants the natural voice, not included: Parakeet TDT 110M by NVIDIA (CC BY 4.0, converted by the sherpa-onnx
project), Supertonic 3 by Supertone (OpenRAIL-M) and Silero VAD (MIT).

<p align="center">
  <img src="./docs/assets/readme-icon-rounded.svg" alt="SlayTheAmethyst 图标" width="96" height="96" />
</p>

<p align="center">
  简体中文 ｜ <a href="./docs/README.en.md">English</a>
</p>

<h1 align="center">Slay the Amethyst</h1>

<p align="center">
  一个面向 <strong>模组版 Slay the Spire</strong> 的 Android 启动器项目，在移动端运行大部分桌面版模组
</p>

<p align="center">
  <a href="https://github.com/ModinMobileSTS/SlayTheAmethystModded/releases">
    <img alt="Downloads" src="https://img.shields.io/github/downloads/ModinMobileSTS/SlayTheAmethystModded/total?label=Downloads&style=for-the-badge" />
  </a>
  <a href="#quick-start">
    <img alt="Quick Start" src="https://img.shields.io/badge/Build-Quick%20Start-6f42c1?style=for-the-badge&logo=gradle&logoColor=white" />
  </a>
  <a href="./docs/README.md">
    <img alt="Docs" src="https://img.shields.io/badge/Docs-Index-0969da?style=for-the-badge&logo=readthedocs&logoColor=white" />
  </a>
</p>

<p align="center">
  <img alt="Android API 26+" src="https://img.shields.io/badge/Android-API%2026%2B-34A853?style=flat-square&logo=android&logoColor=white" />
  <a href="https://github.com/ModinMobileSTS/SlayTheAmethystModded/issues?q=is%3Aissue+is%3Aclosed">
    <img alt="Closed Issues" src="https://img.shields.io/github/issues-closed/ModinMobileSTS/SlayTheAmethystModded?label=Closed%20Issues&color=success&style=flat-square" />
  </a>
  <a href="https://github.com/ModinMobileSTS/SlayTheAmethystModded/stargazers">
    <img alt="Stars" src="https://img.shields.io/github/stars/ModinMobileSTS/SlayTheAmethystModded?style=social" />
  </a>
  <img alt="Runtime Java 8 Bridge" src="https://img.shields.io/badge/Runtime-Java%208%20Bridge-5b4638?style=flat-square&logo=openjdk&logoColor=white" />
  <img alt="ABI arm64-v8a" src="https://img.shields.io/badge/ABI-arm64--v8a-f97316?style=flat-square" />
</p>

<p align="center">
  <a href="#highlights">核心特性</a> •
  <a href="#quick-start">快速开始</a> •
  <a href="#project-structure">项目结构</a> •
  <a href="#docs">文档导航</a> •
  <a href="#credits">致谢</a>
</p>

> [!IMPORTANT]
> 本仓库不包含私有构建依赖。构建前需确保 `build-deps/` 中具备 `desktop.jar` 与 `jre8-pojav.zip`（在线构建会自动拉取补全，离线构建请手动放置，详见 [构建与签名指南](./docs/development/build-and-signing.md)）。

<a id="highlights"></a>

## 核心特性

| 方向 | 说明 |
| --- | --- |
| 模组兼容性 | 支持真实 `ModTheSpire` / `BaseMod` / `StSLib` 生态，力求模组行为与桌面端一致 |
| 运行时隔离 | 通过适配 Android 的 JavaSE 与配套 Native 库运行游戏，避免 ART 实现差异导致的兼容问题 |
| 兼容与工具 | 内置运行时兼容补丁、创意工坊下载、Steam 云同步、AI 模组补丁编辑器与联机支持 |
| 移动端适配 | 针对触屏补充控制适配、UI 布局调整与高刷/性能诊断能力 |

<a id="quick-start"></a>

## 快速开始

### 1. 检查构建环境

```bash
python3 scripts/build/main.py doctor
```

离线环境可追加 `--no-network`。

### 2. 构建 APK

构建会自动读取 `build-deps/` 中的 `desktop.jar`（来自你自己的 Steam 游戏目录 `desktop-1.0.jar`）与 `jre8-pojav.zip`；缺失时 `ensureBuildDependencies` 会自动从 [依赖仓库](https://github.com/ModinMobileSTS/SlayTheAmethystModdedDependence/releases) 下载补全。

```bash
# Debug APK
./gradlew :app:assembleDebug

# Release APK（需配置 build-deps/release-signature/ 或 RELEASE_* 环境变量）
./gradlew :app:assembleRelease
```

APK 输出在 `app/build/outputs/apk/debug/` 与 `app/build/outputs/apk/release/`。如需向指定 Android 设备安装，请显式传入设备序列号：`./scripts/build-debug-install.sh <设备序列号>`。

> 完整的离线依赖准备、本地签名配置、资源包策略与正式发版流程，请见 [构建与签名指南](./docs/development/build-and-signing.md) 与 [发布自动化指南](./docs/development/release-automation.md)。

<a id="project-structure"></a>

## 项目结构

编译目标：`minSdk 26` / `targetSdk 33` / `compileSdk 36` / `arm64-v8a` / Java & Kotlin `1.8`。

| 路径 | 职责 |
| --- | --- |
| `app/` | 主 Android 启动器 UI、游戏运行编排、AI 编辑器、市场与设置 |
| `boot-bridge/`、`patches/gdx-patch/` | JavaSE 启动桥接与桌面兼容补丁 jar |
| `mods/` | 内置运行时兼容模组（`amethyst-runtime-compat`、`ram-saver`、`amethyst-floating-tools` 等） |
| `steam-protocol/`、`workshop-core/`、`lan-core/` | Steam 协议、创意工坊核心与虚拟组网核心库 |
| `game-probe/`、`arthas-bridge/`、`macrobenchmark/` | 游戏探针、Arthas 调试桥接与性能基准模块 |
| `godot-runtime/`、`desktop-companion/`、`online-service/`、`cloud-function/` | 小游戏引擎容器、桌面联机伴侣与后端服务 |
| `scripts/`、`tools/`、`build-deps/` | 构建/调试/测试自动化脚本、工具与本地构建输入 |
| `docs/` | 分类整理的项目文档与版本更新日志 |

<a id="docs"></a>

## 文档导航

完整分类目录见 **[文档中心索引（`docs/README.md`）](./docs/README.md)**。常用入口：

- [构建与签名指南](./docs/development/build-and-signing.md) — 构建依赖、签名目录、资源包策略与 APK 构建
- [架构总览](./docs/architecture/architecture-overview.md) & [后端启动链路](./docs/architecture/backend-startup-chain.md) — 仓库架构与启动流程
- [调试自动化与 Harness 指南](./docs/development/debug-automation.md) — 真机调试、冒烟测试与 `stsHarnessPerfBench`
- [发布自动化指南](./docs/development/release-automation.md) — GitHub Actions 签名发版流程
- [GPU 性能诊断与配对基准](./docs/performance-display/gpu-performance-diagnostics.md) — 性能基准与诊断方法
- [市场网络模拟与连通性测试](./docs/network/market-network-testing.md) — 离线不稳定网络模拟与真实验收

<a id="credits"></a>

## 致谢

本仓库复用了并改造了 `Amethyst-Android` / `PojavLauncher` 的部分原生与 Java 桥接实现。详细归属与许可证请见 [NOTICE](./NOTICE) 和 [THIRD_PARTY_LICENSES.md](./THIRD_PARTY_LICENSES.md)。

特别感谢：

- [AngelAuraMC/Amethyst-Android](https://github.com/AngelAuraMC/Amethyst-Android) 提供了 Android JavaSE 启动器桥接方向上的重要工程基础和参考实现。
- [Alchyr/sts-ram-saver](https://github.com/Alchyr/sts-ram-saver) 为启动器内存优化提供了极大的指导，使得更多模组可以在启动器上使用。
- [bwwq/ModTheSpire](https://github.com/bwwq/ModTheSpire) 提供了本项目当前使用的 ModTheSpire 变体。
- 所有为 Slay the Spire 模组生态、启动器工具链、问题排查和公开讨论做出贡献的开发者与社区成员。

<p align="center">
  <img src="./assets/readme-icon-rounded.svg" alt="SlayTheAmethyst icon" width="96" height="96" />
</p>

<p align="center">
  <a href="../README.md">简体中文</a> | English
</p>

<h1 align="center">Slay the Amethyst</h1>

<p align="center">
  An Android launcher for <strong>modded Slay the Spire</strong>, built to run most desktop mods on mobile.
</p>

<p align="center">
  <a href="https://github.com/ModinMobileSTS/SlayTheAmethystModded/releases">
    <img alt="Downloads" src="https://img.shields.io/github/downloads/ModinMobileSTS/SlayTheAmethystModded/total?label=Downloads&style=for-the-badge" />
  </a>
  <a href="#quick-start">
    <img alt="Quick Start" src="https://img.shields.io/badge/Build-Quick%20Start-6f42c1?style=for-the-badge&logo=gradle&logoColor=white" />
  </a>
  <a href="./README.md">
    <img alt="Docs Index" src="https://img.shields.io/badge/Docs-Index-0969da?style=for-the-badge&logo=readthedocs&logoColor=white" />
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
  <img alt="Java 8 bridge" src="https://img.shields.io/badge/Runtime-Java%208%20Bridge-5b4638?style=flat-square&logo=openjdk&logoColor=white" />
  <img alt="ABI arm64-v8a" src="https://img.shields.io/badge/ABI-arm64--v8a-f97316?style=flat-square" />
</p>

<p align="center">
  <a href="#highlights">Highlights</a> •
  <a href="#quick-start">Quick Start</a> •
  <a href="#project-structure">Project Structure</a> •
  <a href="#docs">Docs</a> •
  <a href="#credits">Credits</a>
</p>

> [!IMPORTANT]
> This repository does **not** ship private build dependencies. Builds read `desktop.jar` and `jre8-pojav.zip` from `build-deps/` (online builds download them automatically; place them manually for offline builds — see [Build & Signing Guide](./development/build-and-signing.md)).

<a id="highlights"></a>

## Highlights

| Area | What this project focuses on |
| --- | --- |
| Mod compatibility | Targets real `ModTheSpire` / `BaseMod` / `StSLib` stacks to match desktop mod behavior |
| JavaSE runtime | Runs an Android-adapted JavaSE runtime and matching native libraries instead of ART to avoid compatibility gaps |
| Launcher ecosystem | Built-in compatibility patches, Steam Workshop downloads, Steam Cloud sync, AI mod patch editor, and virtual LAN support |
| Mobile adaptation | Touch control & UI adaptations, display-region controls, high-refresh-rate and performance diagnostics |

<a id="quick-start"></a>

## Quick Start

### 1. Check your environment

```bash
python3 scripts/build/main.py doctor
```

Pass `--no-network` to skip network checks in offline environments.

### 2. Build APKs

Builds read `build-deps/desktop.jar` (copied from your own Steam `desktop-1.0.jar`) and `build-deps/jre8-pojav.zip`. When missing, `ensureBuildDependencies` automatically downloads the bundle from [SlayTheAmethystModdedDependence](https://github.com/ModinMobileSTS/SlayTheAmethystModdedDependence/releases).

```bash
# Debug APK
./gradlew :app:assembleDebug

# Release APK (requires build-deps/release-signature/ or RELEASE_* env vars)
./gradlew :app:assembleRelease
```

APK outputs live under `app/build/outputs/apk/debug/` and `app/build/outputs/apk/release/`. To install on an authorized Android device, pass the explicit device serial: `./scripts/build-debug-install.sh <device-serial>`.

> For offline dependency setup, local signing directories, resource-pack policies, and CI release workflows, see [Build & Signing Guide](./development/build-and-signing.md) and [Release Automation Guide](./development/release-automation.md).

<a id="project-structure"></a>

## Project Structure

Targets: `minSdk 26` / `targetSdk 33` / `compileSdk 36` / `arm64-v8a` / Java & Kotlin `1.8`.

| Path | Responsibility |
| --- | --- |
| `app/` | Main Android launcher UI, runtime orchestration, AI editor, Workshop market, and settings |
| `boot-bridge/`, `patches/gdx-patch/` | JavaSE boot bridge and desktop compatibility patch jar |
| `mods/` | Bundled runtime compatibility mods (`amethyst-runtime-compat`, `ram-saver`, `amethyst-floating-tools`, etc.) |
| `steam-protocol/`, `workshop-core/`, `lan-core/` | Steam protocol, Workshop core, and virtual networking libraries |
| `game-probe/`, `arthas-bridge/`, `macrobenchmark/` | Game probe, Arthas debugging bridge, and benchmark modules |
| `godot-runtime/`, `desktop-companion/`, `online-service/`, `cloud-function/` | Minigame engine container, desktop companion, and backend services |
| `scripts/`, `tools/`, `build-deps/` | Build/debug/test automation scripts, helper tools, and local build inputs |
| `docs/` | Categorized documentation and release notes |

<a id="docs"></a>

## Documentation

Browse the full categorized index in **[Documentation Index (`docs/README.md`)](./README.md)**. Common entry points:

- [Simplified Chinese README](../README.md)
- [Build & Signing Guide](./development/build-and-signing.md) — Dependencies, signing setup, resource packs, and APK builds
- [Architecture Overview](./architecture/architecture-overview.md) & [Backend Startup Chain](./architecture/backend-startup-chain.md)
- [Debug Automation & Harness Guide](./development/debug-automation.md) — Device automation, smoke tests, and `stsHarnessPerfBench`
- [Release Automation Guide](./development/release-automation.md) — GitHub Actions signed release workflow
- [GPU Performance Diagnostics](./performance-display/gpu-performance-diagnostics.md) — Paired GPU benchmarks and profiling
- [Market Network Testing](./network/market-network-testing.md) — Offline unstable-network simulation and live acceptance tests

<a id="credits"></a>

## Credits

This repository reuses and adapts parts of the `Amethyst-Android` / `PojavLauncher` native and Java bridge work. See [NOTICE](../NOTICE) and [THIRD_PARTY_LICENSES.md](../THIRD_PARTY_LICENSES.md) for attribution and licensing details.

Special thanks:

- [AngelAuraMC/Amethyst-Android](https://github.com/AngelAuraMC/Amethyst-Android) for foundational Android JavaSE launcher bridging ideas and prior engineering work.
- [Alchyr/sts-ram-saver](https://github.com/Alchyr/sts-ram-saver) for major guidance on launcher memory optimization, making more mods usable in the launcher.
- [bwwq/ModTheSpire](https://github.com/bwwq/ModTheSpire) for the ModTheSpire variant currently used by this project.
- The wider Slay the Spire modding and launcher community for issue reports, experiments, and tooling that helped make this practical.

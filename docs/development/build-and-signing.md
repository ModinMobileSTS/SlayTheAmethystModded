# 构建与签名指南

本文档说明 Slay the Amethyst 的构建依赖准备、本地签名配置、资源包策略，以及 Debug / Release APK 的完整构建方式。

## 1. 构建依赖（`build-deps/`）

构建过程只读取仓库内的 `build-deps/` 目录，不需要配置 Steam 路径或环境变量。

必需文件：

| 文件 | 来源 |
| --- | --- |
| `build-deps/desktop.jar` | 从自己的 Steam 安装复制 `steamapps/common/SlayTheSpire/desktop-1.0.jar` 并重命名为 `desktop.jar` |
| `build-deps/jre8-pojav.zip` | https://github.com/ModinMobileSTS/SlayTheAmethystModdedDependence/releases/download/pojav-jre8/jre8-pojav.zip |

两个文件均可以手动放入 `build-deps/`。**若构建时发现缺失，`ensureBuildDependencies` 会自动从依赖包下载并解压补全**（默认地址 `build-deps.tar.gz`，内含上述两个文件）：

```text
https://github.com/ModinMobileSTS/SlayTheAmethystModdedDependence/releases/download/deps-20260305/build-deps.tar.gz
```

- 可用 `-PbuildDeps.bundleUrl=<url>` 覆盖下载地址。
- 离线构建时请预先手动放入文件。

相关下载源：

- 构建依赖包（含 `desktop.jar` 与 `jre8-pojav.zip`）：[ModinMobileSTS/SlayTheAmethystModdedDependence](https://github.com/ModinMobileSTS/SlayTheAmethystModdedDependence/releases)
- 原生库市场：[ModinMobileSTS/SlayTheAmethystResource](https://github.com/ModinMobileSTS/SlayTheAmethystResource)

> [!NOTE]
> `ModTheSpire.jar`、`BaseMod.jar`、`StSLib.jar` 等核心模组 jar 由应用资源打包提供，不会在构建时从外部模组源动态解析。

### 运行时资源包策略

- **slim APK**：在需要时从固定的 GitHub/Gitee `resources-v1.7` 链接下载运行时资源包。
- **full APK**：将同版本归档内置在 APK 中供离线首次安装。
- 两种 APK 使用相同的本地资源仓库；只要 `resourcePack.version` 不变，应用升级会复用已安装的 generation，不会重新下载。资源包不随本仓库 CI 发版。架构细节见 [外部运行时资源包](../architecture/external-resource-pack.md)。

## 2. 环境检查

一键检查工具链、网络连通性与依赖是否就绪（类似 `flutter doctor`）：

```bash
python3 scripts/build/main.py doctor
```

该命令会探测 Maven Central / Google Maven / Gradle Plugin Portal / foojay 以及依赖包下载地址的可达性；离线环境可用 `--no-network` 跳过网络检测。

## 3. 签名配置

可选在 `build-deps/` 下放置签名目录（放置后所有 checkout 的 debug 签名保持一致，release 无需配置环境变量）：

- `build-deps/debug-signature/`：覆盖 AGP 默认 debug keystore。
- `build-deps/release-signature/`：release 签名。

两个目录结构相同，包含 keystore 文件与一个 `signing.properties`：

```properties
# build-deps/release-signature/signing.properties
storeFile=keystore.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

规则说明：

- `storeFile` 省略时默认 `keystore.jks`；`keyPassword` 省略时默认等于 `storePassword`。
- Release 构建优先读取 `RELEASE_STORE_FILE` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD` 环境变量及 `release.*` Gradle 属性，全部为空时才读取 `build-deps/release-signature/`。
- Release APK 强制使用 release 密钥，并启用 APK Signature Scheme v1（JAR）和 v2；未配置 release 密钥时构建会直接失败，不会回退到 debug 签名。

## 4. 构建调试版 APK

```bash
./gradlew :app:assembleDebug
# Windows PowerShell
.\gradlew.bat :app:assembleDebug
```

在 Linux / macOS 或 Git Bash 中，如已明确授权安装到某台 Android 设备，必须传入该设备的具体序列号（即使只有一台设备在线也不能省略）：

```bash
./scripts/build-debug-install.sh <设备序列号>
```

> [!CAUTION]
> 不指定设备或指定 `auto` 会直接拒绝，不自动选择设备。真机测试不会自动安装应用；会自动部署/卸载的 Gradle connected、托管设备测试任务已禁用，默认只做本地编译和 JVM/mock 测试。设备操作规范见 [AGENTS.md](../../AGENTS.md)。

## 5. 构建签名发布版 APK

> [!IMPORTANT]
> 正式发版建议使用 [发布自动化指南](./release-automation.md) 中的流程构建，以避免签名不一致问题。

推荐将签名配置放在 `build-deps/release-signature/` 后直接构建：

```bash
./gradlew :app:assembleRelease
```

也可以改用标准 Android 签名环境变量（优先级高于签名目录）：

```powershell
$env:RELEASE_STORE_FILE="C:\path\to\release-signing.jks"
$env:RELEASE_STORE_PASSWORD="..."
$env:RELEASE_KEY_ALIAS="..."
$env:RELEASE_KEY_PASSWORD="..."
.\gradlew.bat :app:assembleRelease
```

## 6. 产物路径与平台目标

APK 输出目录：

- Debug：`app/build/outputs/apk/debug/`
- Release：`app/build/outputs/apk/release/`

平台与编译目标：

- `minSdk 26` / `targetSdk 33` / `compileSdk 36`
- ABI：`arm64-v8a`
- Java / Kotlin 字节码目标：`1.8`

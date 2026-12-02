# 模组包安装与旧版兼容

- 游戏运行目录对齐到 `sts/steamapps/common/SlayTheSpire/`，与创意工坊目录 `sts/steamapps/workshop/content/<App ID>/<Workshop ID>/` 保持与桌面 Steam 一致的相对路径（`../../workshop/content/<App ID>/<Workshop ID>`）。旧版升级时自动同盘原子迁入 `desktop-1.0.jar`、`ModTheSpire.jar`、存档、偏好设置、`mods/`、`texPacks/` 及第三方模组在旧工作目录下生成的自定义目录；`mods_library/`、`mod_packages/`、`home/`、日志与启动器索引保留在 `sts/` 不动，无需重写模组启用与优先级记录。
- 启动准备与拉起 JVM 前自动同步标准 Steam 元文件与库定位：`sts/steamapps/common/SlayTheSpire/steam_appid.txt`、`sts/steamapps/appmanifest_646570.acf`、`sts/steamapps/workshop/appworkshop_646570.acf`（仅统计物理位于 `sts/steamapps/workshop/content/646570/<id>/` 的工坊条目且排除启动器内已禁用的纯非 JAR 内容包，不为未迁移旧库捏造假目录；并在应用内部存储缓存各工坊目录体积，目录未变更时跳过递归扫描）、全量工坊清单 `sts/.steam_workshop_catalog.tsv` 以及 `libraryfolders.vdf`（写入 `sts/steamapps/` 与 `sts/home/.steam/steam/{steamapps,config}/`、`sts/home/.local/share/steam/steamapps/`，以普通文件指向 `sts/` 绝对路径，避免 Android 外部存储 FUSE 符号链接限制），同时为游戏进程注入 `SteamAppId=646570` / `SteamGameId=646570` 及 `-Damethyst.steam.*` 身份/目录属性。导出存档包时自动跳过 `home/` 下生成的 Steam 库定位文件。
- `patches/gdx-patch` 提供纯 Java 的 `com.codedisaster.steamworks.*Native` 与核心类仿真层，并将 `build.properties` 切回 `distributor=steam`，使游戏本体进入 `SteamIntegration`（`Distributor.STEAM`、`isInitialized() == true`），`SteamAPI`、`SteamApps`、`SteamUser`、`SteamFriends`、`SteamUserStats`、`SteamUGC`、`SteamRemoteStorage`、`SteamUtils` 及其他 Steamworks 接口均可在无桌面原生库环境下安全运行，同时在 MTS 模式下与 `amethyst-runtime-compat` 的成就和 Rich Presence 通道互不冲突。当 `-Damethyst.steam.workshop_catalog` 指向的清单文件存在时，`SteamUGC` 将其视为权威清单，不再补扫物理目录，从而与启动器侧非 JAR 内容包开关保持一致。
- MTS 运行期通过轻量同源清单注入 `Loader.WORKSHOP_INFOS`（冷启动在 `Loader.runMods` 入口、热启动在 `MtsPatchCacheBootstrap.preparePrepackagedLaunch` 均在任何模组初始化前完成）：暴露已安装的工坊条目（含未启用 JAR 工坊模组、已启用的无 JAR 工坊内容包与旧 `mod_packages/workshop/`，排除启动器内已禁用的纯非 JAR 内容包，并按原版 MTS 规则过滤 `tool`/`tools` 标签、以小写十六进制格式输出 `WorkshopInfo.id` 对齐桌面版 `SteamPublishedFileID.toString()`），与 `SteamUGC` 视图保持一致，同时继续跳过 `SteamWorkshop` 子进程 fork 与 `Loader.getAllMods` 全量 JAR 扫描，避免破坏 `MtsPatchCache` 缓存秒开。
- 创意工坊新安装统一写入 `sts/steamapps/workshop/content/<App ID>/<Workshop ID>/`，保留 Steam 原有文件名、层级、大小写、空目录及原始标签；启动器索引外置在 `sts/mod_packages/steam-layout/<App ID>/<Workshop ID>/`，不写入 Steam 文件树。本地导入的新安装写入 `sts/mod_packages/local/`。含可加载 JAR 的工坊包走现有导入修补流程；不含 JAR 的工坊包统一作为通用创意工坊内容包直接发布，不做针对 Texture Replacer 或特定模组的特判。非 JAR 内容包的启用状态独立持久化在 `sts/enabled_workshop_content_packages.txt`（新下载默认关闭，升级前已有内容包首次刷新自动迁移保留开启），在模组列表中的外观与开关、启动配置（Profile）切换、文件夹全选/归类、已启用数量统计、收藏、别名重命名及模组关联等行为与普通模组保持一致。包含可识别 MTS JAR 的本地 ZIP 可以连同旁置文件导入；不自动探测 ZIP 以外的本地归档格式。
- `sts/mods_library` 里的已有 JAR、`sts/steamapps/common/SlayTheSpire/texPacks` 里的已有贴图包，以及旧版写入 `sts/mod_packages/workshop/` 的工坊包仍原地读取并继续通过现有 `.mts_mod_file_list`、`.workshop` 清单与缓存快启链路加载，不需要迁移。新旧 JAR 共用启用名单、优先级、分组和加载逻辑；同一工坊条目在新旧两处同时存在且更新时间相同时优先暴露 Steam 目录。新包文件在暂存与校验完成后才原子发布；更新同条目时替换旧树并继承原启用状态、显式优先级、收藏和备注。
- Texture Replacer 等依赖 `Loader.WORKSHOP_INFOS` 或 `SteamUGC` 的模组直接从启动清单读到原本的 Workshop ID、标题、标签和内容目录，在游戏内对应模组配置面板中原生启用、关闭和排序（启动器不再单独读写 `pack_order.json` 或对贴图包做特殊分流）。混合包的 JAR 和旁置资源可以同时使用。不按模组名、简介或 ID 特判。
- 快启缓存（`MtsPatchCache`，`schema|10`）改为原位只读加载原始模组 JAR，并通过 `mod-sources.tsv` 按 `Loader.MODINFOS` 顺序记录真实原路径与极小的按模组补丁覆盖包（`package/override-<index>.jar`，仅在存在指向该模组的 `OUTJAR` 补丁类时生成）；命中缓存时自动将 `Loader.MODINFOS[i].jarURL` 及被覆盖类的 `CodeSource` 还原为原始模组 JAR 路径。因此不再整包复制未改动模组 JAR，带旁置资源的包与同名 JAR 模组均支持快启，无需回退普通启动。
- 若旧安装已经缺少原包的外置资源，需重新下载该条目；启动器不会猜测重建已删除的文件。

## 手动迁移旧库

模组页右上角的「迁移旧版模组」打开列表，不自动联网。每个已匹配的 Workshop 条目可单独迁移，也可用「一键迁移」调度所有符合条件的条目。默认最多同时处理 5 个，返回模组页不会取消队列；条目可以单独重试，在开始替换旧文件前可取消。没有可靠 ID、归属冲突或目标不明的条目显示原因，继续从 `mods_library` 加载。既有 `texPacks` 不动。

迁移从 Steam 同步完整的最新可用版本，不依赖旧版下载清单，也不会将不同版本的 JAR 和旁置资源混用。目标为 `sts/steamapps/workshop/content/<App ID>/<Workshop ID>/`，保留 Steam 原有文件名、大小写、子目录和空目录，下载日志和启动器索引不写入 Steam 文件树。可加载 JAR 走现有的 Android 兼容修补流程。

每个条目独立校验与提交。只有确认新版 JAR 能对应旧版并发布成功，才接替旧库路径和模组设置，不存旧版备份；目标里来源不明的文件不覆盖。安装提交前发生失败或取消，旧文件保留；安装提交中断后，按事务日志回退或恢复设置。游戏启动会等迁移队列结束。退出启动器进程不会自动恢复下载队列。

打开列表时扫描旧库；单项开始和提交前只复核该条目的源文件、Workshop 归属及目标冲突。下载缓存清理和新版文件树索引生成不占用提交锁，同一条目内多个 JAR 的索引失效合并处理。

迁移卡片立即更新状态；同一 200 毫秒窗口内成功的迁移只请求一次主模组列表刷新。页面暂时未接收时保留最后的刷新请求。

迁移任务共用 HTTP 连接池，Steam 的公共服务器列表可复用两分钟。5 项迁移合计最多同时发起 8 个 SteamPipe 分块请求，单项仍受下载线程设置约束；直链不占分块名额。每项仍单独确认最新版并使用独立匿名会话，不复用版本清单或账户会话。普通工坊下载不受迁移分块额度限制。

迁移并行请求 SteamPipe 的清单授权码和 CDN 列表。Steam 明确标记为公开、文件名未加密且有整文件 SHA-1 的条目，才尝试不取 Depot key；无密钥处理的分块必须通过大小和校验和检查，所在文件还必须通过整文件 SHA-1 校验。分块需要解密时仍通过 Steam 授权取密钥，加密文件名及其他条目不走免取密钥路径。

SteamPipe 迁移由固定数量的工作协程领取分块，不会为每个分块预先创建协程。分块校验后直接写入空的暂存文件树，不再生成 `.chunks` 副本。同一分块只下载一次，可写入多个文件或位置；所有位置写完后仍逐文件校验，再进入安装流程。该路径不支持断点续传，普通工坊下载保留原有分块缓存。

迁移仍用独立副本检查 JAR。执行阶段若没有要运行的修补，校验后保留原下载文件，不再复制；有修补时仅创建一份工作副本，校验通过后同盘原子替换暂存 JAR。普通导入不走这个优化路径。

开发者设置 → 实验功能 →「回滚上一版模组迁移」仅把旧实现写入 `mod_packages/migrated` 的 JAR 送回 `mods_library`，并恢复路径关联。不会覆盖同名文件，也不会碰正常导入或已经处于 Steam 结构的条目；重复运行不会重复移动已恢复的模组。

## 原包回归

`ModImportPlannerReservedCoreTest.steamCorpusKeepsOriginalPathsAndIndexesOnlyModJars` 接受 `STS_WORKSHOP_TEST_CORPUS` 指向本地原包目录（含 `<id>.cli.log` 下载结果及对应原包），输出逐项 `package-test-results.tsv`。用离线 Gradle 测试运行；使用支持 UTF-8 的主机 locale。

本次导入、文件树和启动清单验证：47/47（普通 JAR 32，纯贴图 10，JAR 加贴图 3，JAR 加自管旁置文件 2）。包括官方示例、芙莉莲、柊镜柊司、Wisumite、劣人 TV、旧版猎宝皮肤和 Mint 新版。测试会删除下载暂存目录后比对安装树及旁置文件字节，并检查已安装 JAR 的读取和 Workshop 清单。**它不执行第三方模组代码，不证明 Android 上的选人动画、骨骼、贴图渲染或不同模组之间的相容性。**

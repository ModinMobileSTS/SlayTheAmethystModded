# Steamworks4j (`com.codedisaster.steamworks`) 仿真实现总览

本文档汇总 `desktop-1.0.jar` 内置的 `com.code-disaster.steamworks4j:steamworks4j:1.9.0`（包名 `com.codedisaster.steamworks`，共 89 个顶层类）在 Slay the Amethyst（Android）中的纯 Java 仿真覆盖范围与实现程度。

## 架构说明

- **实现位置**：[patches/gdx-patch/src/main/java/com/codedisaster/steamworks/](../../../patches/gdx-patch/src/main/java/com/codedisaster/steamworks/) 共包含 23 个 Java 文件（覆写上游含 `native` 方法的 22 个类 + 新增核心运行时 `AmethystSteamRuntime`），其余 67 个纯 Java 包装类、枚举、句柄、DTO 与回调接口直接透传复用 `desktop-1.0.jar`。
- **零 JNI 保证**：[SteamworksEmulationTest.java](../../../patches/gdx-patch/src/test/java/com/codedisaster/steamworks/SteamworksEmulationTest.java) 校验 `com.codedisaster.steamworks.*` 中不存在任何残留 `native` 方法，保证游戏本体及第三方模组调用 Steamworks4j API 时不会触发 `UnsatisfiedLinkError`。
- **宿主协同**：游戏启动前由 [SteamEnvironmentSync.kt](../../../app/src/main/java/io/stamethyst/backend/launch/SteamEnvironmentSync.kt) 注入 `-Damethyst.steam.*` JVM 属性并同步 VDF/ACF 与目录清单；运行期通过文件 IPC 与启动器侧的 `SteamFriendsSyncService`、`SteamUserStatsSyncService`、`SteamAchievementSyncService`、`SteamGamePresenceService` 等模块联动。

### “是否实现”口径说明

| 标记 | 含义 |
| --- | --- |
| **是** | 完整实现（纯 Java 实现完整语义，或透传上游纯 Java 类后可完整工作） |
| **部分** | 核心高频接口已实质可用（含本地持久化或与真实 Steam CM/CDN 联动），其余冷门/平台受限接口为安全占位 |
| **仅占位** | 为消除 JNI 依赖与避免调用阻塞，仅保留安全默认值/空操作或失败回调，无对应 Steam 业务功能 |

---

## 一、Steam4j 模块总表

| steam4j 名称 | 用途 | 是否实现 | 实现程度 |
| --- | --- | --- | --- |
| `SteamAPI` | Steamworks 生命周期初始化/销毁、原生库加载入口、运行态查询与回调循环（`runCallbacks`） | 是 | **完整实现（纯 Java）**。`loadLibraries`/`skipLoadLibraries` 标记就绪；`restartAppIfNecessary` 返回 `false`；`init`/`shutdown`/`isSteamRunning` 维护运行态并加载本地统计；`runCallbacks` 驱动头像就绪轮询与异步回调队列；`printDebugInfo` 输出仿真信息；`releaseCurrentThreadMemory` 为安全 no-op。 |
| `SteamSharedLibraryLoader` | 桌面端解压并加载 `steam_api` / `steamworks4j` 原生动态库 | 仅占位 | **按设计旁路**。`loadLibrary` 为空操作，`getSdkLibraryPath`/`getSdkRedistributableBinPath` 返回 `""`；纯 Java 仿真层不依赖原生库。 |
| `SteamInterface` | 所有 Steam 子系统基类，负责回调句柄释放与 `ByteBuffer`/数组合法性校验 | 是 | **完整实现**。改用 `AmethystSteamRuntime.unregisterCallback` 注销回调，完整保留 `checkBuffer`（非空且 DirectBuffer）与 `checkArray` 校验逻辑。 |
| `SteamID` | 64 位 SteamID 封装、合法性校验与 AccountID 提取 | 是 | **完整实现**。纯 Java 实现 `isValid`（非零且低 32 位 AccountID 非零）、`getAccountID`、`createFromNativeHandle`；继承上游 `SteamNativeHandle` 的 `equals`/`hashCode`/`getNativeHandle`。 |
| `SteamApps` (`SteamAppsNative`) | 查询应用订阅与所有权、BuildID、游戏语言、DLC 状态及反作弊/网吧标记 | 部分 | **核心信息完整，DLC 未实现**。已实现 `isSubscribed`、`isSubscribedApp`（匹配 AppID `646570`）、`getAppOwner`、`getAppBuildId`（默认 `10130779`）、`getCurrentGameLanguage`（系统属性/Locale 映射 15 种语言）、`getAvailableGameLanguages` 及安全默认标记；DLC 查询固定返回 `false`/`0`，安装/卸载为空操作。 |
| `SteamUser` (`SteamUserNative`) | 获取当前登录用户 `SteamID`、应用许可检查、会话认证票据与 Steam 语音录制/编解码 | 部分 | **身份与许可可用，票据/语音为占位**。`getSteamID` 返回启动器注入的真实登录 SteamID64（未登录回退为 `76561198000000001`）；`userHasLicenseForApp` 匹配当前 AppID 返回 `HasLicense`；`beginAuthSession` 固定返回 `OK`；加密票据回调 `FAIL`；语音与 AuthTicket/联机广播返回 `NoData`/`0`/空操作。 |
| `SteamFriends` (`SteamFriendsNative`) | 本人昵称/状态、好友列表与资料、按需好友头像、Rich Presence 富状态、Overlay 与 Coplay | 部分 | **好友列表 + 头像 + 陌生人排行榜昵称 + Rich Presence 实质可用，Overlay/邀请/Coplay 为占位**。好友列表、昵称、关系与在线状态来自启动器经真实 Steam CM（EMsg 767/766/815）同步的 `.steam_friends_catalog.tsv`；排行榜中的非好友玩家昵称会随条目拉取经 EMsg 815 自动预取并缓存（不污染好友列表）；小/中/大头像支持按需经 `.steam_avatar_request` 唤醒启动器下载解码为 RGBA 并触发 `onAvatarImageLoaded`（已在 ChaofanMod 好友牌真机验证）；Rich Presence 支持读写并在 `vanilla` 模式下自动写 `.rich_presence_state` 同步至 Steam（`mts` 模式由 `RichPresenceBridge` 同步）；Overlay/邀请/Coplay/他人 Rich Presence 为占位。 |
| `SteamUtils` (`SteamUtilsNative`) | AppID、运行时长、服务器时间、图片尺寸与 RGBA 像素读取、APICall 状态、Overlay/Steam Deck 检测与手柄键盘 | 部分 | **基础查询与头像图片读取完整，Overlay/Deck 键盘为占位**。`getAppID`、`getSecondsSinceAppActive`/`ComputerActive`、`getConnectedUniverse`（`Public`）、`getServerRealTime`、`isAPICallCompleted`、`getImageWidth`/`Height`/`Size`/`RGBA` 均完整可用（`getImageRGBA` 保持调用方 `ByteBuffer` 位置与原生 JNI 一致）；`getIPCountry` 固定 `"US"`；Overlay/Steam Deck/浮动键盘返回 `false`；覆写公开类 `SteamUtils` 以兼容 `RenamePopup`/`SeedPanel`。 |
| `SteamUGC` (`SteamUGCNative`) | 创意工坊已订阅物品枚举、安装目录/大小/状态、UGC 详情异步查询及工坊发布/订阅/投票/收藏 | 部分 | **本地已安装工坊只读查询完整，云端写操作占位**。基于 `.steam_workshop_catalog.tsv` 与 `steamapps/workshop/content/646570/` 目录扫描，完整支持 `getNumSubscribedItems`、`getSubscribedItems`、`getItemState`（`Subscribed \| Installed`）、`getItemInstallInfo`（含真实路径与大小）、`getItemDownloadInfo`、`downloadItem`、`createQuery*`/`sendQueryUGCRequest`/`getQueryUGCResult`/`requestUGCDetails`；查询过滤 setter 返回 `true` 但不执行过滤；发布/更新/取消订阅/删除异步回调 `FAIL`，投票/收藏/游玩时长回调 `OK` 占位。 |
| `SteamUserStats` (`SteamUserStatsNative`) | 玩家统计数据（Int/Float）、成就读写与持久化、全球统计、排行榜与当前在线人数 | 是 | **核心能力完整闭环（本地 + 真实 Steam CM 读写）**。`requestCurrentStats`、Int/Float 个人统计、成就读写/重置及 `storeStats` 持久化到 `.steam_emu_stats.properties` 并按模式同步 Steam 成就；启动时自动通过真实 CM（EMsg 818/819）静默拉取个人数值统计，开启启动器「Steam 排行榜与统计上传」开关（默认关闭）后经 CM（EMsg 5466/821，含 `crc_stats` 冲突重试、`incrementonly` 防回退与成就位域隔离）同步个人数值统计（支持 `storeStats()` 显式提交及 `runCallbacks()` 1.5s 防抖自动刷写）；`requestGlobalStats` / `getGlobalStat*` / `getGlobalStatHistory*` 经真实 CM（EMsg 7901/7902 + 二进制 VDF Schema 解析）返回全球累计与历史数据；`getNumberOfCurrentPlayers` 经 EMsg 5592/5593 返回实时在线人数；`findLeaderboard` / `findOrCreateLeaderboard` / `downloadLeaderboardEntries*` / `getDownloadedLeaderboardEntry` 经 EMsg 5416–5419 返回真实榜单与 `details`（支持 Global / GlobalAroundUser / Friends / Users，并经 EMsg 815 预取陌生人昵称）；`uploadLeaderboardScore` 默认维持本地安全回调，开启开关后经真实 CM（EMsg 5414/5415）提交分数与 `details`。 |
| `SteamRemoteStorage` (`SteamRemoteStorageNative`) | Steam 云存储文件读写/异步读写/列举/删除/配额，以及旧版基于 RemoteStorage 的 UGC 上传下载 | 部分 | **隔离目录文件同步/异步读写完整，流式写入与旧版 UGC 未实现**。读写隔离在 `sts/.steam_remote_storage/`（带路径穿越校验），完整实现同步/异步读写、列举、删除、时间戳、大小与 100 MB 模拟配额；不直连 Steam Cloud（本体云存档由启动器 `SteamCloudSyncRepository` 独立接管）；流式写入、`fileShare` 与旧版 UGC 接口为占位。 |
| `SteamController` (`SteamControllerNative`) | Steam Input 手柄连接枚举、Action Set、数字/模拟输入、震动、LED 与体感数据 | 仅占位 | **纯 Stub**。`init` 返回 `false`，`shutdown` 返回 `true`，连接数为 `0`，其余动作/震动/灯效/体感均为空操作或返回 `0`/`""`/`-1`；同时 `gdx-patch` 将游戏侧 `SteamInputHelper` 降级为最小空实现。 |
| `SteamMatchmaking` (`SteamMatchmakingNative`) | 联机大厅（Lobby）列表搜索、创建、加入/离开、大厅元数据、聊天消息、邀请与收藏服务器 | 仅占位 | **纯 Stub + 防卡死异步回调**。`requestLobbyList` 回调空列表（`0`），`createLobby` 回调 `FAIL`，`joinLobby` 回调错误码 `5`；其余大厅元数据、成员、聊天与收藏服务器方法全部返回 `0`/`false`/`""` 或空操作。 |
| `SteamMatchmakingServers` (`SteamMatchmakingServersNative` + 4 个 `*Response`) | 互联网/局域网/好友/收藏/历史/观战服务器浏览器查询及单服 Ping/玩家/规则查询 | 仅占位 | **纯 Stub**。4 个 `*Response` 抽象基类（`ServerList`/`Ping`/`Players`/`Rules`）已移除 JNI 改为纯 Java 回调注册；所有列表查询、详情与 A2S 查询均返回 `0`/`false` 或空操作。 |
| `SteamNetworking` (`SteamNetworkingNative`) | Steam P2P 联机数据包收发、P2P 会话管理、连接状态查询与中继开关 | 仅占位 | **纯 Stub**。`allowP2PPacketRelay` 返回 `true`，其余收发与会话接口全部返回 `false` 并将消息大小置 `0`（Android 联机通过局域网/EasyTier 实现，不走 Steam P2P）。 |
| `SteamHTTP` (`SteamHTTPNative`) | 经由 Steam 客户端发起同步或流式 HTTP 请求与读取响应头/响应体 | 仅占位 | **纯 Stub**。`createCallback` 注册回调，`releaseHTTPRequest` 返回 `true`，其余创建/配置/发送/读取均返回 `0`/`false`。 |
| `SteamScreenshots` (`SteamScreenshotsNative`) | 向 Steam 截图库写入/添加截图、触发/Hook 截图与添加位置/用户/工坊标签 | 仅占位 | **纯 Stub**。`createCallback` 注册回调，其余截图写入、触发、Hook 与标记方法均返回 `0`/`false` 或空操作。 |
| `AmethystSteamRuntime`（内部新增） | 纯 Java Steamworks 仿真运行时核心，统一管理状态、回调队列、目录缓存与文件 IPC | 是 | **核心引擎**。承载所有 `*Native` 类的状态与逻辑，位于 `patches/gdx-patch/src/main/java/com/codedisaster/steamworks/AmethystSteamRuntime.java`。 |
| 其余 67 个上游纯 Java 类 | 对外 Facade 包装类、`*Callback` / `*CallbackAdapter`、句柄、枚举、DTO、异常与 `Version` | 是 | **100% 透传复用**。直接保留 `desktop-1.0.jar` 中的 `steamworks4j 1.9.0` 纯 Java 定义，自动委派至上述纯 Java `*Native` 实现。 |

---

## 二、部分实现子系统的细粒度能力对照

对于上表中标记为“**部分**”的 7 个核心子系统，下表进一步拆分具体 API 组的实现状态：

| steam4j 名称 | 用途 | 是否实现 | 实现程度 |
| --- | --- | --- | --- |
| `SteamApps.isSubscribed` / `isSubscribedApp` / `getAppOwner` / `getAppBuildId` | 检查游戏订阅归属、所有者 SteamID 与构建版本 | 是 | 完整实现。`app_id`（默认 `646570`）、`build_id`（默认 `10130779`）与 `steam_id` 由启动器注入。 |
| `SteamApps.getCurrentGameLanguage` / `getAvailableGameLanguages` | 获取当前 Steam 游戏语言及支持语言列表 | 是 | 完整实现。优先读 `-Damethyst.steam.language`，缺失时按 JVM `Locale` 映射 15 种语言。 |
| `SteamApps.isDlcInstalled` / `getDLCCount` / `installDLC` / `uninstallDLC` / `getEarliestPurchaseUnixTime` | DLC 检测、安装/卸载与购买时间查询 | 仅占位 | 固定返回 `false`/`0` 或空操作。 |
| `SteamUser.getSteamID` / `userHasLicenseForApp` | 获取当前登录用户 SteamID64 与应用授权状态 | 是 | 完整实现。已登录账号返回真实 SteamID64，未登录回退为离线 ID `76561198000000001`。 |
| `SteamUser.getAuthSessionTicket` / `beginAuthSession` / `requestEncryptedAppTicket` / `getEncryptedAppTicket` | 会话认证票据与加密应用票据 | 仅占位 | `beginAuthSession` 固定返回 `OK(0)`；票据生成返回 `0`/`false`，加密票据异步回调 `FAIL`。 |
| `SteamUser.startVoiceRecording` / `getAvailableVoice` / `getVoice` / `decompressVoice` / `getVoiceOptimalSampleRate` | Steam 语音录制与音频解压 | 仅占位 | 采样率固定返回 `24000`，其余返回 `VoiceResult.NoData(3)` 或空操作。 |
| `SteamFriends.getPersonaName` / `setPersonaName` / `getPersonaState` | 当前玩家昵称读写与在线状态 | 是 | 完整实现。读取 `-Damethyst.steam.persona_name`（可被 `setPersonaName` 覆写并异步回调 `OK`），在线状态固定 `Online`。 |
| `SteamFriends.getFriendCount` / `getFriendByIndex` / `getFriendRelationship` / `getFriendPersonaState` / `getFriendPersonaName` | 枚举好友列表及读取好友关系、状态与昵称 | 是 | 真实联动。读取启动器经 Steam CM 同步落盘的 `.steam_friends_catalog.tsv`，支持按 `FriendFlags` 位掩码过滤并自动排除自身；随文件 mtime/size 热重载；同时内置有界陌生人昵称缓存（LRU 2048），排行榜中非好友玩家的 `getFriendPersonaName` 命中经 EMsg 815 预取的真实昵称而不污染好友枚举。 |
| `SteamFriends.getSmallFriendAvatar` / `getMediumFriendAvatar` / `getLargeFriendAvatar` / `requestUserInformation` | 按需获取好友头像句柄并异步回调 `onAvatarImageLoaded` | 是 | 真实联动。命中 `steam-friend-avatars/<hash>_<size>.rgba` 时同步返回句柄；未命中返回 `-1` 并写 `.steam_avatar_request` 触发启动器下载解码，就绪后由 `runCallbacks()` 派发回调（超时 20s，冷却 60s，最多 64 个并发待拉取）。 |
| `SteamFriends.setRichPresence` / `clearRichPresence` / 本人 `getFriendRichPresence*` | 设置与读取当前玩家 Steam 富状态 | 是 | 完整实现。内存维护 KV；`vanilla` 模式下自动原子写入 `.rich_presence_state` 上传 Steam CM；`mts` 模式由 `amethyst-runtime-compat` 的 `RichPresenceBridge` 负责同步。 |
| `SteamFriends.getFriendGamePlayed` / `activateGameOverlay*` / `inviteUserToGame` / `getCoplayFriend*` / 他人 Rich Presence | Steam Overlay 弹窗、游戏邀请、好友在玩信息与共同游玩记录 | 仅占位 | 返回 `false`/`0`/`""` 或空操作。 |
| `SteamUtils.getImageWidth` / `getImageHeight` / `getImageSize` / `getImageRGBA` | 根据头像图像句柄读取尺寸与 RGBA8888 原始像素 | 是 | 完整实现。校验 12 字节 `AVTR` 头与尺寸上限（≤512×512），使用 `dest.duplicate()` 写入以保留调用方 `position`/`limit`。 |
| `SteamUtils.getAppID` / `getSecondsSinceAppActive` / `getConnectedUniverse` / `getServerRealTime` / `isAPICallCompleted` | 基础应用/时间信息与 APICall 完成态查询 | 是 | 完整实现。`getServerRealTime` 返回本机秒级时间；`isAPICallCompleted` 对正句柄返回已完成无失败。 |
| `SteamUtils.isOverlayEnabled` / `isSteamRunningOnSteamDeck` / `showFloatingGamepadTextInput` / `dismissFloatingGamepadTextInput` / `setOverlayNotificationPosition` / `setWarningMessageHook` | Overlay 状态、Steam Deck 检测、手柄浮动键盘与警告回调 | 仅占位 | 检测与浮动键盘均返回 `false`，位置设置与钩子启用为空操作；`getIPCountry` 固定 `"US"`。 |
| `SteamUGC.getNumSubscribedItems` / `getSubscribedItems` / `getItemState` / `getItemInstallInfo` / `getItemDownloadInfo` / `downloadItem` | 查询已订阅工坊物品列表、安装路径、磁盘大小与状态 | 是 | 完整实现（本地目录）。聚合 `.steam_workshop_catalog.tsv` 与 `steamapps/workshop/content/646570/` 物理目录，返回 `Subscribed \| Installed` 与真实路径/字节数。 |
| `SteamUGC.createQueryUserUGCRequest` / `createQueryAllUGCRequest` / `createQueryUGCDetailsRequest` / `sendQueryUGCRequest` / `getQueryUGCResult` / `requestUGCDetails` / `releaseQueryUserUGCRequest` | 异步查询工坊条目详情（标题、标签、更新时间、大小等） | 部分 | 本地目录查询完整，分页与筛选简化。第 1 页返回本地全部已安装工坊项（>1 页返回空）；`description`/`url`/`votes`/`previewURL`/`metadata`/统计字段为空或 `0`；16 个查询过滤 setter 返回 `true` 但未实际筛选。 |
| `SteamUGC.createItem` / `startItemUpdate` / `setItem*` / `submitItemUpdate` / `subscribeItem` / `unsubscribeItem` / `deleteItem` / `setUserItemVote` / `getUserItemVote` / `*Favorites` / `*PlaytimeTracking*` | 工坊物品创建/发布/更新、订阅/取消订阅/删除、收藏/投票与时长统计 | 仅占位 | `subscribeItem` 仅本地已安装项回调 `OK`；创建/更新/取消订阅/删除回调 `FAIL`；收藏/投票/时长统计回调 `OK` 占位；`startItemUpdate`/`setItem*` 返回 `0`/`false`。 |
| `SteamUserStats.requestCurrentStats` / `getStat*` / `setStat*` / `isAchieved` / `setAchievement` / `clearAchievement` / `getNumAchievements` / `getAchievementName` / `resetAllStats` / `storeStats` | 统计与成就的读写、持久化与 Steam CM 同步 | 是 | 真实联动。本地持久化至 `sts/.steam_emu_stats.properties`（原位原子替换）；`SteamAPI.init()` 静默预拉取且 `requestCurrentStats()` 主动经 EMsg 818/819 拉取 Steam 个人数值统计并合并（不覆盖本地脏写入）；开启启动器「Steam 排行榜与统计上传」开关后，`storeStats()` 与 `runCallbacks()` 1.5s 防抖自动刷写（及 `shutdown()` 退出前刷写）通过 EMsg 5466/821 上传数值统计（严格排除成就 bitfield、`crc_stats` 过期自动重试一次、`incrementonly` 防回退）；成就同步仍由 `SteamAchievementSyncService` 独立负责。 |
| `SteamUserStats.findLeaderboard` / `findOrCreateLeaderboard` / `getLeaderboard*` / `downloadLeaderboardEntries*` / `getDownloadedLeaderboardEntry` | Steam 排行榜查找、元信息读取与条目拉取 | 是 | 真实联动。经 `.steam_userstats_request` / `transient/steam-userstats-ipc/` 与启动器 `SteamUserStatsSyncService` 联动（含启动预热 CM、CM 列表与榜单 ID 跨局磁盘缓存、交互/后台线程池隔离及只读断线自动重试），调用真实 Steam CM（EMsg 5416–5419）返回榜单 ID、总条目数、排序/显示方式与条目列表（含 `details` 小端 int 数组），支持 `Global` / `GlobalAroundUser` / `Friends` / `Users` 四种查询，并自动经 EMsg 815 预取非好友玩家昵称；离线或超时 25s 自动回调失败/空结果防卡死。 |
| `SteamUserStats.requestGlobalStats` / `getGlobalStat*` / `getGlobalStatHistory*` / `getNumberOfCurrentPlayers` | 全球累计/历史统计与实时在线人数查询 | 是 | 真实联动。通过真实 Steam CM（EMsg 7901/7902 + 818/819 二进制 VDF Schema 解析并缓存 `stat_id <-> name`）返回全球累计值与按天历史数组（支持 `long`/`double`）；`getNumberOfCurrentPlayers` 经 EMsg 5592/5593 返回实时在线人数。 |
| `SteamUserStats.uploadLeaderboardScore` | 向 Steam 排行榜提交新分数与附带 `details` | 是（默认关闭，需手动开启） | 真实联动（受独立开关保护）。默认关闭时保持只读本地安全回调，不向 Steam 写入；在启动器「设置 → Steam 服务」开启「Steam 排行榜与统计上传」（带协议风险确认弹窗，登出时自动重置关闭）且已登录正式 Steam 账号后，经真实 CM（EMsg 5414/5415 `ClientLBSSetScore`）上传分数、方法（`KeepBest`/`ForceUpdate`）及最多 64 个 int `details`，回调真实 `scoreChanged` / `globalRankNew` / `globalRankPrevious` 并刷新本地条目总数缓存。 |
| `SteamRemoteStorage.fileWrite` / `fileRead` / `fileWriteAsync` / `fileReadAsync` / `fileReadAsyncComplete` / `fileExists` / `filePersisted` / `fileDelete` / `fileForget` / `getFile*` / `getQuota` / `*CloudEnabled*` | 云存储文件同步/异步读写、列举、删除与配额查询 | 是（本地隔离） | 本地目录完整实现。所有文件读写隔离在 `sts/.steam_remote_storage/`（防止路径穿越与干扰启动器云存档同步），支持异步分片读与 100 MB 配额返回，但不直接联网上传 Steam Cloud。 |
| `SteamRemoteStorage.fileShare` / `fileWriteStream*` / `ugcDownload` / `ugcRead` / `getCachedUGC*` / `publishWorkshopFile` / `*PublishedFileUpdate*` | 云文件分享、流式写入与旧版 UGC 接口 | 仅占位 | `fileShare` 异步回调 `FAIL`，流式写入与旧版 UGC 全部返回 `0`/`false` 或空句柄。 |

---

## 三、启动器属性与 IPC 文件联动清单

| 配置/文件通道 | 生产者 / 消费者 | 对应 steam4j 模块 | 说明 |
| --- | --- | --- | --- |
| `-Damethyst.steam.app_id` / `build_id` / `steam_id` / `persona_name` / `language` / `game_dir` / `sts_root` / `leaderboard_upload_enabled` | `SteamEnvironmentSync` → `AmethystSteamRuntime` | `SteamAPI`、`SteamApps`、`SteamUser`、`SteamFriends`、`SteamUtils`、`SteamUserStats` | 启动游戏 JVM 时注入的身份、运行环境参数与排行榜/统计上传开关 |
| `sts/.steam_workshop_catalog.tsv` (`-Damethyst.steam.workshop_catalog`) | `SteamEnvironmentSync` → `AmethystSteamRuntime` | `SteamUGC` | Base64 TSV 创意工坊已安装清单（ID、标题、目录、更新时间、标签、大小） |
| `sts/steamapps/...` (`steam_appid.txt`、`appmanifest_646570.acf`、`appworkshop_646570.acf`、`libraryfolders.vdf`) | `SteamEnvironmentSync` → MTS / 模组 | 磁盘级 Steam 布局仿真 | 兼容 ModTheSpire `SteamSearch` 与直接读取 Steam VDF/ACF 的模组 |
| `sts/.steam_friends_catalog.tsv` (`-Damethyst.steam.friends_catalog`) | `SteamFriendsSyncService` / `SteamFriendsStore` → `AmethystSteamRuntime` | `SteamFriends` | 经真实 Steam CM 同步并按账号隔离的好友快照（ID、关系、昵称、状态、40 位头像 Hash） |
| `sts/.steam_avatar_request` + `transient/steam-friend-avatars/*.rgba` | `AmethystSteamRuntime` ⇄ `GameSessionCoordinator` + `SteamFriendsSyncService` | `SteamFriends`、`SteamUtils` | 游戏按需写请求，启动器 `FileObserver` 触发下载并解码为 `AVTR`+RGBA8888 缓存 |
| `sts/.steam_userstats_request` + `transient/steam-userstats-ipc/resp_*.tsv` | `AmethystSteamRuntime` ⇄ `GameSessionCoordinator` + `SteamUserStatsSyncService` | `SteamUserStats`、`SteamFriends` | 排行榜查找/条目拉取（含陌生人昵称预取）与分数上传（开关开启时）、个人统计读写、全球统计（含二进制 VDF Schema 缓存）与实时在线人数异步 IPC 通道 |
| `sts/.steam_emu_stats.properties` | `AmethystSteamRuntime` 自管理 | `SteamUserStats` | 本地统计（`i.*`/`f.*`）与成就状态（`a.*`）持久化文件 |
| `sts/.achievement_sync_request` | `AmethystSteamRuntime`（vanilla）/ `AchievementBridge`（mts）→ `SteamAchievementSyncService` | `SteamUserStats` | 成就解锁同步至真实 Steam 账号与游戏内弹窗通知 |
| `sts/.rich_presence_state` | `AmethystSteamRuntime`（vanilla）/ `RichPresenceBridge`（mts）→ `SteamGamePresenceService` | `SteamFriends` | 富状态上传至真实 Steam CM（EMsg 7501） |
| `sts/.steam_remote_storage/` | `AmethystSteamRuntime` 自管理 | `SteamRemoteStorage` | 模组调用 `SteamRemoteStorage` 时的独立沙箱目录，与本体云存档隔离 |

---

## 四、上游 89 个顶层类覆盖归类

1. **在 `patches/gdx-patch` 中覆写实现（22 个）**：
   - 核心与基类：`SteamAPI`、`SteamSharedLibraryLoader`、`SteamInterface`、`SteamID`、`SteamUtils`
   - `*Native` 桥接类（13 个）：`SteamAppsNative`、`SteamControllerNative`、`SteamFriendsNative`、`SteamHTTPNative`、`SteamMatchmakingNative`、`SteamMatchmakingServersNative`、`SteamNetworkingNative`、`SteamRemoteStorageNative`、`SteamScreenshotsNative`、`SteamUGCNative`、`SteamUserNative`、`SteamUserStatsNative`、`SteamUtilsNative`
   - 服务器查询响应基类（4 个）：`SteamMatchmakingPingResponse`、`SteamMatchmakingPlayersResponse`、`SteamMatchmakingRulesResponse`、`SteamMatchmakingServerListResponse`
2. **在 `patches/gdx-patch` 中新增（1 个）**：
   - `AmethystSteamRuntime`
3. **直接透传复用 `desktop-1.0.jar` 上游纯 Java 类（67 个）**：
   - 公开子系统 Facade（12 个）：`SteamApps`、`SteamController`、`SteamFriends`、`SteamHTTP`、`SteamMatchmaking`、`SteamMatchmakingServers`、`SteamNetworking`、`SteamRemoteStorage`、`SteamScreenshots`、`SteamUGC`、`SteamUser`、`SteamUserStats`
   - 回调接口与适配器（22 个）：`SteamCallbackAdapter`、`SteamAPIWarningMessageHook` 及 10 组 `Steam*Callback` / `Steam*CallbackAdapter`（`Friends`、`HTTP`、`Matchmaking`、`Networking`、`RemoteStorage`、`Screenshots`、`UGC`、`User`、`UserStats`、`Utils`）
   - 句柄、枚举、数据结构、异常与版本（33 个）：`SteamNativeHandle`、`SteamNativeIntHandle`、`SteamAPICall`、`SteamAuth`、`SteamAuthTicket`、`SteamResult`、`SteamUniverse`、`SteamException`、`Version`、`SteamController*`（7 个句柄/数据类）、`SteamHTTPRequestHandle`、`SteamLeaderboard*`（3 个）、`SteamMatchmakingGameServerItem`、`SteamMatchmakingKeyValuePair`、`SteamMatchmakingServerNetAdr`、`SteamServerListRequest`、`SteamServerQuery`、`SteamPublishedFileID`、`SteamPublishedFileUpdateHandle`、`SteamScreenshotHandle`、`SteamUGCDetails`、`SteamUGCFileWriteStreamHandle`、`SteamUGCHandle`、`SteamUGCQuery`、`SteamUGCUpdateHandle`

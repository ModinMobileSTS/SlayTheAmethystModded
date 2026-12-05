# 文档中心

本目录按主题分类维护 Slay the Amethyst 的架构设计、功能实现、性能诊断、开发运维与调研文档。

返回仓库主页：[简体中文 README](../README.md) ｜ [English README](./README.en.md)

## 目录总览

| 目录 | 主题 |
| --- | --- |
| [`architecture/`](#architecture) | 系统架构总览、启动链路与跨模块专题设计 |
| [`development/`](#development) | 构建与签名、真机调试自动化、本地 ADB 与发版流程 |
| [`ai-agent/`](#ai-agent) | 内置 AI Agent、AI 模组补丁编辑器与 LLM 接入 |
| [`steam-workshop/`](#steam-workshop) | Steam 协议/CM 会话、云同步、成就复刻与创意工坊市场 |
| [`network/`](#network) | HTTP 加速传输、市场网络测试与 EasyTier 虚拟组网 |
| [`runtime-compat/`](#runtime-compat) | MTS 启动缓存、运行时日志、JVM 信号评估与模组兼容 |
| [`performance-display/`](#performance-display) | GPU 性能诊断、浮层、高刷/帧率投票与显示区域适配 |
| [`launcher-ui/`](#launcher-ui) | 启动器界面、设置搜索、模组管理与快速导入存储 |
| [`minigame/`](#minigame) | Godot 小游戏集成、旧版 SlingBreak 存档迁移与历史原型 |
| [`research/`](#research) | 前期技术调研与可行性评估 |
| [`release/module.md`](./release/module.md) / `release/note/` | 更新日志模块规范与各版本 GitHub Release 更新日志 |
| `prototypes/` / `assets/` | 界面交互 HTML 原型与文档静态资源 |

---

<a id="architecture"></a>

## 系统架构（`architecture/`）

- [架构总览](./architecture/architecture-overview.md) — 仓库级模块关系与可维护架构图
- [后端启动链路](./architecture/backend-startup-chain.md) — 从运行时桥接初始化到游戏入口的完整启动链路
- [架构汇报顺序建议](./architecture/presentation-flow.md) — 主报告与专题架构图汇报组织建议
- [外部运行时资源包](./architecture/external-resource-pack.md) — slim / full APK 共用的外部资源包安装与升级机制
- [Runtime Compat 补丁域专题](./architecture/runtime-compat-architecture.md) — ModTheSpire 兼容补丁域组织方式
- [Workshop 与 Steam 协议栈专题](./architecture/workshop-steam-architecture.md) — App、共享库、Steam 协议与内容下载边界
- [反馈、诊断与 GitHub 链路专题](./architecture/feedback-diagnostics-architecture.md) — 诊断打包、Issue 提交与通知闭环
- [诊断日志归并方案](./architecture/diagnostics-log-consolidation.md) — 设备端诊断目录与反馈归档结构归并提案

<a id="development"></a>

## 开发、构建与发版（`development/`）

- [构建与签名指南](./development/build-and-signing.md) — `build-deps/` 依赖准备、签名目录、资源包策略与 APK 构建
- [调试自动化与 Harness 指南](./development/debug-automation.md) — Gradle ADB 任务、Python Harness 与性能基准
- [发布自动化指南](./development/release-automation.md) — GitHub Actions 签名发版与 Release Notes 流程
- [Local ADB MCP](./development/local-adb.md) — 仓库隔离无线 ADB 工具与 MCP 说明

<a id="ai-agent"></a>

## AI Agent 与模组编辑器（`ai-agent/`）

- **核心架构与执行**：
  - [AI Patch Mod Workflow](./ai-agent/ai-agent-patch-mod.md) — AI 模组补丁编辑、编译与打包完整工作流
  - [Agent Request Lifecycle & Budgets](./ai-agent/ai-agent-request-lifecycle.md) — 单次执行的请求取消、超时与预算控制
  - [AI Agent 模型预算与压缩模型接线](./ai-agent/ai-agent-model-budgets.md) — 上下文预算策略与压缩模型路由
  - [AI Agent 会话压缩](./ai-agent/ai-agent-compaction.md) — 上下文摘要压缩与时间线机制
  - [AI Agent 上下文增量存储](./ai-agent/ai-agent-context-storage.md) — SQLite 增量上下文持久化协议
  - [AI Agent 效率修复整合](./ai-agent/ai-agent-efficiency.md) — 效率优化总览与流式降级策略
  - [AI Agent 局部编辑与准备流程](./ai-agent/ai-agent-local-editing.md) — 局部文本编辑工具与虚拟文件路径视图
  - [Agent 源码与类路径缓存](./ai-agent/ai-agent-source-caching.md) — 反编译源码与编译 classpath 缓存
  - [AI Agent 图片输入](./ai-agent/ai-agent-vision.md) — 视觉输入与图片消息转换
  - [Agent 读取游戏本体资源](./ai-agent/ai-agent-game-resources.md) — `source="game"` 游戏本体资源只读访问
  - [内置 Agent 消息 inbox](./ai-agent/ai-agent-inbox.md) — 运行中消息队列（queue）与转向（steer）
  - [Agent 提问（`ask_user`）](./ai-agent/agent-ask-user.md) — 聊天底部交互式提问卡片
- **编辑器界面与 LLM 配置**：
  - [模组编辑器菜单](./ai-agent/ai-editor-menu.md) — 全屏菜单导航与转场交互
  - [AI 编辑器跨模组代码查看](./ai-agent/ai-editor-cross-mod-inspection.md) — 跨模组与已安装补丁代码检索
  - [LLM Settings Storage](./ai-agent/llm-settings-storage.md) — 加密配置与降级存储一致性
  - [LLM HTTP Diagnostics](./ai-agent/llm-http-diagnostics.md) — LLM 请求错误与反代/路由诊断
- **测试与基准**：
  - [AI 对话加载增长测试](./ai-agent/ai-conversation-loading-benchmark.md) — 对话加载耗时基准测试
  - [AI 编辑器请求缓存验收](./ai-agent/ai-editor-cache-testing.md) — Prompt 缓存编排、统计与验收
  - [AI 编辑器压缩验收](./ai-agent/ai-editor-compaction-testing.md) — 手动触发压缩验收测试
  - [AI Patch Catalogue Network Verification](./ai-agent/ai-patch-catalogue-network-testing.md) — 补丁目录网络与加速测试

<a id="steam-workshop"></a>

## Steam 与创意工坊（`steam-workshop/`）

- **Steam 协议与仿真**：
  - [Steam CM 会话与退出登录](./steam-workshop/steam-cm-session-lifecycle.md) — 进程共享 CM 会话生命周期与账号隔离
  - [Steam CM 节点优选与手动 A/B 测试](./steam-workshop/steam-cm-node-selection.md) — CM 节点优选策略与评测
  - [玩家网络环境模拟与 CM 可用性验证](./steam-workshop/steam-cm-network-simulation.md) — CM 弱网仿真与可用性验证
  - [Steamworks4j 仿真实现总览](./steam-workshop/steam4j-emulation.md) — `com.codedisaster.steamworks` 纯 Java 仿真覆盖范围
- **云同步与成就**：
  - [Steam Cloud Synchronization](./steam-workshop/steam-cloud-sync.md) — Steam 云存档同步引擎与冲突策略
  - [Steam 云控制锁 ANR 排查记录](./steam-workshop/steam-cloud-control-anr.md) — 跨进程文件锁导致启动器 ANR 归因
  - [Steam 桌面版成就通知复刻](./steam-workshop/steam-achievement-notification.md) — 桌面版右下角成就弹窗规范与实现
- **创意工坊市场**：
  - [市场 AI 搜索](./steam-workshop/workshop-ai-search.md) — 市场页只读工坊搜索对话
  - [市场浏览记录](./steam-workshop/workshop-browsing-history.md) — 本地浏览记录去重与入口行为
  - [市场模组的继续安装与下载状态](./steam-workshop/workshop-mod-installation.md) — 下载/待修补/待更新状态与安装交互
  - [模组包安装与旧版兼容](./steam-workshop/workshop-package-installation.md) — 工坊相对路径对齐与模组包兼容
  - [Steam 订阅同步与手动入队](./steam-workshop/workshop-subscription-sync.md) — 订阅同步策略与手动入队规则

<a id="network"></a>

## 网络加速与联机（`network/`）

- [HTTP 加速传输层](./network/network-acceleration.md) — GitHub / Steam 请求的 `RoutedHttpTransport` 路由设计
- [市场网络模拟与连通性测试](./network/market-network-testing.md) — 离线 20 项网络故障模拟与真实连通性验收
- [EasyTier 虚拟组网接入方案与开发计划](./network/easytier-virtual-network-plan.md) — 启动器内置虚拟组网方案
- [EasyTier UDP 直连配置](./network/easytier-direct-connections.md) — Android 端与桌面伴侣统一 UDP 直连参数

<a id="runtime-compat"></a>

## 运行时与模组兼容（`runtime-compat/`）

- [MTS Startup Cache Strategies](./runtime-compat/mts-startup-cache-strategies.md) — ModTheSpire 模组启动缓存与 cache-hit 优化
- [Android MTS Console Logging](./runtime-compat/mts-console-logging.md) — 异常刷屏日志保护与控制台输出机制
- [JVM Signal Fast-Path Evaluation](./runtime-compat/jvm-signal-fast-path-evaluation.md) — JVM 信号快路径机制评估记录
- [“更大的 UI”与桌面模组的兼容性](./runtime-compat/vanilla-larger-ui-mod-compat.md) — 大 UI 布局改写对桌面模组的影响边界
- [桌面原版开启触屏后的模组行为变化](./runtime-compat/vanilla-touchscreen-mod-compat.md) — `Settings.isTouchScreen` 与混合触屏兼容策略
- [Spire Biomes Fog Import Patch](./runtime-compat/spire-biomes-fog-import-patch.md) — Spire Biomes 着色器导入补丁说明
- [Grimm 小红帽选牌抽搐未完成记录](./runtime-compat/grimm-redhood-card-reward-twitch-unfinished.md) — 通用修复尝试记录与当前专用补丁状态

<a id="performance-display"></a>

## 性能、帧率与显示（`performance-display/`）

- [GPU 性能诊断与配对基准](./performance-display/gpu-performance-diagnostics.md) — Arthas 诊断模块与开关配对基准方法
- [游戏性能浮层](./performance-display/performance-overlay.md) — 性能浮层预设、样式与位置配置
- [Experimental Force High Refresh Rate](./performance-display/force-high-refresh-rate.md) — 实验性强制高刷新率开关说明
- [刷新率诊断](./performance-display/refresh-rate-diagnostics.md) — 独立十阶段刷新率诊断页面
- [Frame-Rate Drop After Touch Inactivity](./performance-display/touch-idle-frame-rate.md) — 无触控后掉帧现象调查与分析
- [View / Compose 显式高刷投票](./performance-display/view-frame-rate-voting.md) — Android 15+ View/Compose 帧率投票接入
- [Game Display Region](./performance-display/game-display-region.md) — 游戏四角显示区域编辑器

<a id="launcher-ui"></a>

## 启动器界面与交互（`launcher-ui/`）

- [Shared Launcher Banner](./launcher-ui/launcher-banner.md) — 启动器共享顶部毛玻璃横幅设计
- [Launcher Dialog Scrolling](./launcher-ui/dialog-scrolling.md) — 弹窗滚动与横屏短视口布局约束
- [设置搜索原地编辑](./launcher-ui/settings-search.md) — 搜索结果直接复用设置控件编辑
- [模组页布局](./launcher-ui/mod-page-layout.md) — 经典布局与紧凑布局切换说明
- [Mod Display Sorting](./launcher-ui/mod-display-sorting.md) — 模组列表排序方式与持久化行为
- [启动器模组配置编辑](./launcher-ui/mod-configuration-editor.md) — 实验性模组配置文件编辑器说明
- [大模组库刷新优化与测试说明](./launcher-ui/mod-library-refresh-testing.md) — 大量模组扫描刷新优化与回归验证
- [快速导入源文件生命周期](./launcher-ui/quick-start-import-storage.md) — 快速导入 `desktop-1.0.jar` 的暂存与清理规则

<a id="minigame"></a>

## 小游戏（`minigame/`）

- [Godot 小游戏正式集成](./minigame/godot-minigame.md) — 下载式 Godot 引擎与 PCK 正式更新流程
- [Godot 双包原型（历史）](./minigame/godot-minigame-prototypes.md) — 早期 debug 双包验证原型说明
- [SlingBreak 旧存档迁移](./minigame/slingbreak-save-migration.md) — 从旧版 Web 小游戏向 Godot 迁移存档流程
- [SlingBreak Legacy WebView Native Audio](./minigame/slingbreak-native-audio.md) — 已退役 Web 小游戏的原生音频桥接记录

<a id="research"></a>

## 技术调研（`research/`）

- [AI Agent 修改模组技术调研](./research/ai-agent-mod-technical-assessment.md) — AI 模组编辑架构评估报告
- [云端 LLM + 本地 Agent 环境技术调研](./research/cloud-llm-local-agent-research.md) — 云端模型 + 端侧受控工具架构调研
- [现成 Agent 工具调研](./research/existing-agent-tools-research.md) — 第三方 Agent 框架嵌入可行性对比
- [模组硬编码文本翻译技术调研](./research/mod-translation-research.md) — 第三方模组硬编码文本多语言翻译方案调研

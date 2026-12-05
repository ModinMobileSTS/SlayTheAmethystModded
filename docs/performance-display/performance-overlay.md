# 游戏性能浮层

入口：**设置 → 性能 → 性能浮层**，设置搜索中的同名入口打开同一页面。

- 保留原来的开启开关；旧版本开启状态不变。未配置显示项时默认「仅 FPS」、整个游戏窗口左下角、14sp、背景不透明度 68%、饱和度 100%。
- 四档预设：仅 FPS、FPS 详情、CPU / GPU、完整信息；可逐项自定义，至少保留一项。支持四角预设与自由自定义位置（可在设置预览区直接拖动，或通过水平 / 垂直百分比滑块微调）、10–22sp 字号、背景透明度与色彩饱和度。关闭不清除选择，恢复启动器默认设置会同时重置这些选项。
- 位置坐标基于整个 `gameHost` 窗口的可移动范围（`[0, parentSize - hudSize]`）按百分比映射，保证不同分辨率与屏幕比例下均不超出边界；四角预设依然零边距紧贴物理边缘，不跟随游戏渲染内容区、分辨率缩放或导航栏安全区缩进。Android 窗口内绘制，不申请系统悬浮窗权限。
- 所有档位共用同一绘制代码，黑底、标签配色与排版一致；高度只由字号决定（1.55 倍字体像素高度），不会因信息数量、曲线或核心柱图改变。超宽裁切，不缩放或换行。不接收触摸，不再长按展开旧诊断标签。
- 设置预览使用同一原生绘制组件，明确标注模拟读数；模拟不可用开关只影响预览，不保存为采集设置。

## 数据边界

- FPS：真实 GL swap 计数的时间差，约每秒采样；首个样本、计数器重置或采集不可用时为 `--`。最低/最高与最多 90 点曲线统计当前前台采样段，暂停后重新建立基线，不把后台时间当成掉帧。
- CPU 占用与各核心：读取 `/proc/stat` 相邻计数差；频率读取可访问的 `scaling_cur_freq`，显示当前各核最高频率及本次观测峰值。Android 禁止访问时显示 `--`。
- GPU 占用：仅识别可访问的 Qualcomm KGSL busy 接口；温度仅识别明确标识为 GPU 的 thermal 节点。没有相应接口或权限时显示 `--`，不伪造数据。
- RAM：Android `ActivityManager.MemoryInfo` 的系统已用/总量；JVM：既有运行时堆快照；RSS：当前游戏进程 `/proc/self/status`，不拿 PSS 充当 RSS。
- GPU 资源：既有纹理/帧缓冲资源汇总，明确标为 `MB EST`，不代表独立显存。选择该指标时才额外开启资源摘要（深度诊断原有采集不变）。
- GC：选择时开启既有 JVM GC 日志，读取最近一分钟事件频率；不足一分钟时按观测时间折算，没有可用日志则为 `--`。
- 仅 FPS 模式不启动硬件/内存采样线程。其他指标按需在后台线程低频读取，暂停、隐藏、销毁时停止；不在绘制回调中读文件。
- 深度诊断仍收集帧环和 incident，不再绘制 mod 侧的第二个旧 HUD；可见浮层统一由 Android 层负责，关闭浮层不会因诊断开启而强制显示。

## 验证

```sh
./gradlew :app:testDebugUnitTest --tests 'io.stamethyst.config.PerformanceOverlaySettingsTest' --tests 'io.stamethyst.performance.*' --offline
./gradlew :app:compileDebugAndroidTestKotlin --offline
```

`PerformanceOverlaySettingsInstrumentedTest` 覆盖真实设置页的预设/自定义、关闭保留选择、预览贴边与各档位高度；
`PerformanceOverlayViewInstrumentedTest` 覆盖原生组件不同字号/全部指标高度、裁切、贴边及触摸穿透。
Android 测试需要另行授权的设备执行，源码编译不等于实际界面、设备采集或游戏运行验收。

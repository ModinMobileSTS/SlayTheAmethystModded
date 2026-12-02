# 市场浏览记录

- 市场右上角使用与模组页一致的三点下拉菜单。「订阅的模组」保留原来的登录可见性；「浏览记录」不依赖 Steam 登录。
- 仅打开模组详情时记一次浏览，覆盖普通市场、AI 搜索、ID 直达、作者作品和依赖跳转。搜索结果展示、自动补全元数据和下载本身不计入浏览。
- 浏览记录按最近打开顺序排列，以 App ID 和 Workshop ID 去重，重复查看置顶，最多保留 200 条。详情元数据更新只补全既有记录，不改变排序，也不会重新加入已清空的记录。
- 记录保存在应用内部 `workshop/browse-history.json`，沿用 `WorkshopJsonFileStore` 的文件锁、原子写入和备份恢复。仅保存市场卡片元数据，简介最多 1000 字符；重启后可离线查看列表，封面沿用现有图片缓存，详情和下载仍需要网络。
- 记录页通过 `WorkshopScreen` 的 History 模式直接复用市场列表及 `WorkshopItemCard`，包括评分、订阅数、详情跳转、下载状态、下载按钮和依赖确认。不另建历史卡片。返回记录页时重读本地记录和安装状态，不请求工坊浏览列表。
- 记录页的清空操作需确认，仅清除本地浏览记录及其恢复副本，不影响模组、订阅或搜索关键词记录。
- 记录页仅保留顶部「浏览记录」标题，不显示副标题、列表上方重复标题或条目计数，也不显示右上角下载中心按钮。返回、清空与模组卡片自身的下载操作保持不变；市场和订阅页的展示不受影响。

离线验证：

```sh
./gradlew :app:testDebugUnitTest \
  --tests 'io.stamethyst.backend.workshop.WorkshopBrowseHistoryStoreTest' \
  --tests 'io.stamethyst.ui.workshop.WorkshopDownloadStateRefreshTest' \
  --tests 'io.stamethyst.ui.workshop.WorkshopDownloadPreparationTest' \
  --tests 'io.stamethyst.ui.SearchHistoryStoreTest' \
  --tests 'io.stamethyst.backend.workshop.WorkshopDetailUpdateTest' \
  --tests 'io.stamethyst.backend.workshop.WorkshopMetadataStoreTest' \
  --tests 'io.stamethyst.model.WorkshopModStateParityTest' \
  :app:compileDebugAndroidTestKotlin --console=plain
```

2026-11-28：上述 59 项 JVM 测试全部通过（新增历史存储测试 14 项），Android 测试 Kotlin 编译通过；未安装应用或运行设备测试。

`WorkshopHeaderInstrumentedTest` 覆盖登录前后三点菜单、两个入口回调、菜单自动收起及窄屏搜索模式布局。`WorkshopBrowseHistoryInstrumentedTest` 覆盖 AI 卡片摘要接入、ViewModel 本地读取与清空后迟到元数据不恢复记录。`WorkshopHistoryTopBarInstrumentedTest` 覆盖浏览记录精简顶栏、返回/清空回调，以及订阅页副标题和下载中心不受影响。真机测试需另行授权，编译通过不等于已经在设备执行。

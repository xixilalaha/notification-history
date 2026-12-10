# 通知历史

独立 Android App，包名 `com.example.notificationhistory`。与耳诵分别安装、分别运行，不依赖三星组件。

## 功能

- 使用系统通知使用权接收通知，持续保存到手机本地。
- 永久保留已保存的记录，支持暂停记录、单条删除、清空全部。
- 按接收顺序显示通知快照，时间统一显示完整年月日，跨年也可区分；支持关键词搜索、按应用筛选、详情和复制。
- 同一个通知 key 的内容更新分别保存，保留系统实际送达的中间版本。
- MessagingStyle 保存每次回调提供的全部消息；InboxStyle 保存各行文字。
- 通知栏清除通知只更新“已移除”状态，不删除历史。
- 列表使用 Paging 3：每页 60 条，预取 15 条，显示缓存目标 240 条；移出缓存的页滚回时重新读取，数据库历史不删除。
- 通过通知 id 游标双向翻页，避免越往后查询越大的 OFFSET；统计查询独立缓存，不随每次翻页重新计算。
- 列表只读取标题/正文预览，详情按需取全文；后台差异计算后局部更新，关闭整表刷新和列表变更动画。

## 使用

1. 安装并打开“通知历史”。
2. 点击“开启通知使用权”，在系统设置中允许本应用读取通知。
3. 保持“持续记录通知”开启。之后不需要一直打开界面。
4. 默认一直保留，删除功能位于通知详情及右上角“管理”。

如果系统限制后台运行，需要在手机设置中允许应用后台活动/自启动。应用没有录音、无障碍、root 或网络权限。记录只保存在 App 私有的 `noBackupFilesDir`，不参与云备份，通知正文不会写入日志。卸载应用或清除应用数据会删除记录。

## 记录边界

- 只能保存系统实际交付给通知监听器的内容；应用没发通知、系统合并前未交付的中间消息、被系统隐藏的正文均无法恢复。
- 启用前的历史无法追溯。监听重连时，仅尝试补录启用期间仍留在通知栏的通知；在断连期间已消失的通知无法补回。
- 相同通知 key、通知发布时间及内容的重放会去重。普通通知文字相同但发布时间不同仍分别保存。
- 常驻/前台服务通知仅刷新时间而文字不变时会合并；内容变更仍保存新快照。
- 删除单条记录后保留不可逆事件指纹用于防止重连重放，标题、正文随记录一起删除。清空全部同时清除指纹，并推进记录时间边界，避免恢复旧通知。
- 不设置自动过期时间或条数上限；长期积累会占用存储空间。系统杀进程、撤销权限或存储故障可能造成记录空档，无法承诺绝对零遗漏。

## 构建

使用 JDK 17、Android SDK 34。通过 `local.properties` 的 `sdk.dir` 或 `ANDROID_HOME` 设置 SDK 路径。

```sh
git clone https://github.com/xixilalaha/notification-history.git
cd notification-history
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest
```

Debug 包名是 `com.example.notificationhistory.debug`，不会覆盖正式版。正式版签名需配置本地 `keystore.properties`：`storeFile`、`storePassword`、`keyAlias`、`keyPassword`。密钥与本机配置不包含在源码包中。

```sh
./gradlew :app:assembleRelease
```

## 实现

- `NotificationHistoryService`：接收通知并提取不可变文本快照；监听移除事件。
- `HistoryRepository`：顺序写入、后台查询、记录开关及 UI 更新。
- `HistoryDb`：SQLite WAL、永久记录、持久去重和按 id 分页。
- `MainActivity` / `HistoryAdapter`：搜索、应用筛选、详情与删除；`HistoryPagingSource` 提供双向分页。
- JVM 测试覆盖指纹与查询转义；真机数据库测试覆盖连续 120 条、重启持久化、删除/补录去重、常驻通知、筛选分页及消息样式提取。

相关官方说明：[Android 通知监听](https://developer.android.com/reference/android/service/notification/NotificationListenerService)、[Android 15 敏感通知内容限制](https://developer.android.com/about/versions/15/behavior-changes-all#otp-redaction)。

## 性能验证

使用独立测试包和 10,000 条长正文合成记录，验证深分页、反向翻页、全文详情、缓存回收和真实列表滚动；不向正式版数据库注入测试数据。

Android 17 真机上，来回翻页时缓存最多 240 条；连续执行 20 次手势滑动，系统 gfxinfo 统计 1,072 帧，帧耗时 P95 为 9 ms，Janky frames 为 1（0.09%）。每次跳过四屏的压力测试仍会出现较慢帧，因此这些结果不代表所有滑动方式、设备和数据量均不会卡顿。关键词包含搜索仍需扫描候选记录，大量历史下的搜索速度需单独评估。

测试必须在解锁的设备上运行，并允许测试包安装。滚动测试通过 shell 启动测试 Activity，避免部分系统拦截 instrumentation 的后台启动；测试带有等待超时。

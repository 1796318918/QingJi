# 花有谱的上岛实现与轻记的适用范围

核对对象为 [AldenHe/huayoupu-ledger](https://github.com/AldenHe/huayoupu-ledger) 的 [0.5.114-v6](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/app/build.gradle.kts#L54-L63)，提交 [ea07c24](https://github.com/AldenHe/huayoupu-ledger/commit/ea07c243198887b5c1131d29268c8ed0f7c0c13e)。本次只阅读源码与测试，未在小米 17 上运行。花有谱采用 [GPL-3.0-only](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/README.md#L120-L122)。本次没有复制它的代码、图标或业务标识。

## 哪一部分由系统显示

1. [权限和入口](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/app/src/main/java/net/ankio/ledger/capture/RecognitionLiveUpdate.kt#L28-L45)。先检查应用通知是否开启。小米焦点通知要求协议版本至少为 3 且 canShowFocus 对本包返回 true。Android 16 及以上另查 canPostPromotedNotifications()。至少一条路径可用时才尝试原生通知。
2. [通知构造](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/app/src/main/java/net/ankio/ledger/capture/RecognitionLiveUpdate.kt#L47-L90)。它请求 Android Live Updates，使用进行中状态、短文本、点击进入应用和自动超时。小米协议版本达到 3 时还会加上[小米焦点通知参数](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/app/src/main/java/net/ankio/ledger/capture/XiaomiRecognitionIsland.kt#L17-L40)。两种信息可能同时出现在同一条通知中。不能据此推断可以绕过厂商授权。
3. [时长和通知渠道](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/app/src/main/java/net/ankio/ledger/capture/RecognitionLiveUpdate.kt#L93-L113)。识别进行中最长 120 秒，成功摘要约 1 秒，失败提示约 5 秒。进度和成功摘要默认低重要性、静音、无振动。成功摘要不带操作按钮。
4. [交接](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/app/src/main/java/net/ankio/ledger/capture/RecognitionBanner.kt#L41-L90)。成功摘要结束后会取消原生通知，再显示[应用绘制的无障碍浮层](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/app/src/main/java/net/ankio/ledger/capture/RecognitionBanner.kt#L134-L149)。原生能力不可用时也能直接显示结果卡。顶部可交互卡片本身不能证明系统已经上岛。

[清单](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/app/src/main/AndroidManifest.xml#L2-L24)同时声明普通通知和 POST_PROMOTED_NOTIFICATIONS。花有谱用无障碍服务做页面识别和浮层。轻记的待办不需要复制这种高权限能力。

## 与轻记 1.5.1 对照

| 项目 | 花有谱 | 轻记 1.5.1 |
| --- | --- | --- |
| 触发场景 | 正在识别账单，随后显示短摘要 | 到点触发的单次待办 |
| Android 原生实时更新 | 请求提升，并可查询实际标志 | 未请求 |
| 小米模板 | 信息展示，静态图，模板内无操作 | 操作型，附两个按钮，岛超时 300 秒 |
| 提示方式 | 低重要性静音摘要，交互在后续浮层 | 新渠道高重要性，普通通知带完成和推迟 |

轻记旧版对本包的 canShowFocus 查询没有通过时，不会附加小米参数。缺少出事当时的系统日志和授权状态，无法判断是否曾提交过岛模板，也不能把锁屏异常归因于任何单一字段。

## 建议如何迁移

- 只借鉴能力检测、精简内容、明确超时和取消、单条去重。分别记录权限、是否具备提升条件、系统是否设置 FLAG_PROMOTED_ONGOING 和实际可见性。前几项都不能代替最后一项。[花有谱测试](https://github.com/AldenHe/huayoupu-ledger/blob/ea07c243198887b5c1131d29268c8ed0f7c0c13e/app/src/androidTest/java/net/ankio/ledger/NativeReimbursementIslandTest.kt#L52-L70)检查的是结构和通知生命周期。
- 按 [Android 使用条件](https://developer.android.com/develop/ui/views/notifications/live-update#usage-criteria)，普通到点提示适合标准通知。用户主动开启且确实进行中的限时任务才考虑实时更新。声音与完成、稍后操作需独立设计，不能依赖静音摘要。
- 任何后续验证都应先在隔离测试设备分别验证普通通知、Android 原生实时更新和[小米官方渠道](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=2131)。每次只改变一项。系统异常时立即停止，不在日用机上复现。不要把记账场景、无障碍服务或模拟岛引入待办应用。
- 轻记 1.5.2 保持本地模式，未恢复通知或闹钟。此次没有制作新 APK。

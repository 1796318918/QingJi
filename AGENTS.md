# 轻记 Android 交接

如用户提供本地 onlyagents.md，先私下阅读，禁止提交、打印内容或复制到公开文件。未提供也可构建独立测试包。

## 先读

- README.md、docs/QINGJI-GUIDE.md 和 docs/QINGJI.md 描述当前行为、升级记录和已知风险。保留 MIT 许可和第三方声明。
- Kotlin 源码在 app/src/main/java/com/chimafok/todo。入口为 MainActivity 和 ui/QingApp。清单看 Agenda、DayBoard、FindBoard。数据看 Journal、DayPlan、TaskRepository。自然语言看 memo/Assistant 和 CommandReview。专注看 FocusSpace、FocusActions。桌面看 TodayWidget、WidgetFamily。提醒看 reminders。
- 默认深色，简体中文，少说明文字。沿用现有 Compose、Material、Room、Vico 和系统组件，优先复用已有实现。延续弹性动效和触觉反馈，尊重系统关闭动画设置。

## 构建与升级

使用 JDK 21、Android SDK 37。运行 sh gradlew assemblePerf，产物在 app/build/outputs/apk/perf/app-perf.apk。2.0.0 使用 versionCode 57、app.qingji.daily.debug 和本地开发签名。覆盖升级必须匹配签名，下一版递增版本号。签名文件不在仓库。禁止提交凭据、个人备份或 APK。

Room 15、JSON 11。升级时保留迁移、既有数据和体重百分之一公斤精度。一次性未完成普通任务可进 Overdue，排除周期任务。长期排程不改截止日。父任务依赖全部子项。AI 只发送当前输入或选定笔记，修改先预览再确认。

## 最小验证

按修改范围选择测试，例如 sh gradlew testQaUnitTest --tests '*DayBoardTest'。检查当轮 XML 的案例数及错误。备份看 ExtraBackupTest，AI 看 CommandTest 和 ReviewFlowTest，专注看 FocusFinishTest，界面看 StudioPreviewTest。提醒改动在构建后运行 sh tools/check-native-alerts.sh。旧版曾出现严重锁屏异常，原因未确认。保持系统通知和普通通知回退，禁止主动亮屏、控制锁屏或壁纸。模拟结果不能证明真机上岛、息屏时效或动画性能。

[界面预览](docs/screens/preview.jpg) · [桌面组件](docs/screens/widgets.jpg) · [专注动效](docs/screens/focus.gif)

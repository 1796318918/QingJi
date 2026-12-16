# 轻记

一款深色 Android 清单应用，把待办、备忘录和体重趋势放在一起。

- **清单**支持长期任务、子任务、周期计划和自定义延后提醒。
- **自动创建**可从一句话或一篇备忘录中提取待办和体重，勾选确认后再保存。
- **体重**支持补录、周均值和趋势曲线，精确到 0.01 kg。

数据保存在手机上，支持手动备份。只有主动生成或分析时，才会将当前输入或当前备忘录、时间信息和提取指令发送给 DeepSeek。API Key 在设置中自行填写。

Android 8.0 及以上。使用 JDK 21 和 Android SDK 37.0，在项目根目录运行 `./gradlew assembleDebug`。

[使用说明](docs/QINGJI-GUIDE.md) · [MIT 许可](LICENSE) · [第三方声明](THIRD-PARTY-NOTICES.md)

基于 [chimafok/Todo-App](https://github.com/chimafok/Todo-App/tree/v1.5.0) 开发。

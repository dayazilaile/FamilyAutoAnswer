# 第三方项目研究说明

本项目在技术研究中参考了用户提供的 `ven-coder/assists` 源码包，重点研究其微信无障碍事件节点读取示例，以及 `com.google.android.accessibility.selecttospeak.SelectToSpeakService` 组件命名实验。

本 V0.4 工程没有引入 Assists Gradle 依赖，也没有复制其 `AssistsCore`、`AssistsService` 或 `OverlayAdvanced` 源文件；节点遍历和日志逻辑使用 Android SDK Accessibility API 独立实现。

上游项目仓库：<https://github.com/ven-coder/assists>
上游许可证：GPL-3.0（仅适用于上游项目及其受该许可证约束的代码）。

本项目的“特殊兼容诊断服务”只借鉴上游示例中的服务组件类名与注释所描述的实验方向；此方法在不同 Android / MIUI / 微信版本上的效果尚未验证。

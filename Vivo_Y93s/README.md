# 亲情接听 V0.8.4｜vivo Y93s 全屏 + 锁屏接听修复

从 V0.8.2 完整工程继续修改，包名不变，适配 Android 8.1.0 / Funtouch OS。

## 问题与修复
- V0.8.2 日志显示 13:43:41 处于待机的程序看到了 `answer_reject=true`、`visible_answer=true`、`strong_invite=false` 的微信全屏窗口，却没启动来电会话。旧分类器错误要求额外邀请文案或已知 VoIP Activity。
- 增加 **Y93sIncomingScreenPolicy**：要求微信窗口覆盖大部分屏幕、左下确有可操作的拒绝控件、右下确有可操作的接听控件、两个按钮高度接近。顶部消息横幅因不满足全屏几何条件，不会误判。只确认上述控件后才建立会话，不把一般微信通知当来电。
- 立即复用触发识别的 AccessibilityEvent 根节点，避免较慢的 Funtouch 在下一帧丢失有效按钮。全屏真实接听节点优先 ACTION_CLICK，旧的受保护坐标备用方式仍然存在。
- 对锁屏全屏：记录 `keyguardShowing`、`deviceLocked`、`screenInteractive`，并允许在安全锁屏之上**实际可见的微信来电按钮**走无障碍点击，**不尝试解锁或取消锁屏密码**。备用坐标触摸在锁屏状态额外要求 8 秒内见过完整左拒绝/右接听的微信全屏控件；屏幕不亮时不触摸，避免误点锁屏 PIN/紧急呼叫。锁屏上如果系统完全不提供微信窗口或不允许手势，此版本无法绕过系统。
- 详细日志新增 `Y93S_PAIRED_CALL_UI`、`Y93S_FULLSCREEN_PAIR_ACTIVE`、`Y93S_LOCK_STATE`、`DIAG_SNAPSHOT keyguard=...`、`Y93S_TOUCH_PRECHECK keyguard=...`；没有记录联系人、通知正文或界面截图。
- 微信前台横幅的接听路径不变。V0.8.4 versionCode=21，日志 `FamilyAutoAnswer_V0.8.4_Y93s_fullscreen_diagnostic.txt`。

## 验证限制
本环境未提供完整 Android SDK/Gradle 运行环境，无法执行完整 APK 编译，更没有 vivo Y93s 真机验证。纯 Kotlin 独立测试可在 `tests/` 中使用 `kotlinc` + `kotlin` 运行。

## 建议测试
1. 仅启用一个无障碍模式，通知辅助应显示已连接；清空日志。
2. 从桌面或抖音让微信视频来电弹全屏，观察接听。
3. 开启系统锁屏后保持屏幕自然点亮，在锁屏全屏微信来电时观察接听；不关闭 PIN/密码。
4. 若仍失败，导出 V0.8.4 完整日志，并标注哪通在锁屏、哪通在亮屏。

## V0.8.4 锁屏直触修复

仅针对 vivo Y93s Android 8.1：当屏幕亮着、系统仍处于锁屏状态、微信全屏接听/拒绝双按钮已通过实时几何确认时，优先向当前绿色接听按钮中心发送 125ms 无障碍触摸，而不点击整屏可点击父节点。其他机型、非锁屏全屏及顶部横幅沿用 V0.8.3。日志增加 Y93S_LOCKSCREEN_DIRECT_*。如手势完成但微信未接通，仍需真机反馈与日志判断；不会绕过 PIN/密码。

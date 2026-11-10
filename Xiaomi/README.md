# 亲情接听 V0.6（悬浮来电适配版）

本版本在 V0.5 开机恢复检测的基础上，增加微信顶部悬浮来电横幅的无障碍窗口扫描。

## 本版调整

- 保留微信全屏语音/视频来电识别与自动接听逻辑。
- 收到微信来电通知后，在短时间窗口内检查微信窗口以及 Android SystemUI / MIUI 通知浮层窗口。
- 对悬浮横幅优先查找明确的“接听/接受/接通”语义控件；部分 MIUI 横幅若将绿色操作按钮描述为“视频通话/语音通话”，仅在可点击控件且存在近期微信来电信号时作为候选。
- 不使用固定屏幕坐标猜测按钮；若图标没有可访问的语义描述，本版只记录节点，不会盲点接听/拒绝区域，需根据诊断日志继续适配。
- 保留 V0.5 的 BOOT_COMPLETED 开机状态检查。
- 日志保存在应用私有目录，不增加网络权限或数据上传功能。

## 测试建议

1. 只开启一种无障碍服务（先标准服务）。
2. 让 B 手机停留在微信聊天列表或其他应用，A 手机拨打 B 的微信视频/语音。
3. 分别测试全屏来电与顶部悬浮通知。
4. 若悬浮通知未接听，打开本 APP 导出 `FamilyAutoAnswer_V0.6_diagnostic.txt`，重点检查 `SYSTEM_OVERLAY_EVENT`、`TREE ... kind=SYSTEM_OVERLAY`、`NODE` 和 `ANSWER_CONTROL_NOT_FOUND`。
5. 再单独测试兼容服务；不要同时开启两个服务。

## 编译

使用本地 Gradle 8.9、JDK 17。进入包含 `settings.gradle.kts` 的项目根目录：

```bat
echo sdk.dir=D:/AI/Android>local.properties
D:\AI\Android\gradle-8.9\bin\gradle.bat assembleDebug
```

APK：`app\build\outputs\apk\debug\app-debug.apk`

## 安全与限制

- 不申请互联网权限，不包含广告或统计 SDK，不上传通话信息。
- 无障碍服务本身属于敏感权限，可读取已授权范围内的界面信息。
- Android/MIUI 可能不向无障碍服务暴露某些图标按钮的描述；此时本版不会猜测坐标，必须通过日志确认后再做针对性适配。

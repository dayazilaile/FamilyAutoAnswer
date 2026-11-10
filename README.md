# 亲情接听（FamilyAutoAnswer）

本仓库按设备平台保留两套**独立 Android Studio / Gradle 工程**，不要把两个工程的 `app` 模块合并。

## 目录

| 目录 | 源码版本 | 目标设备 | 说明 |
|---|---|---|---|
| `Xiaomi/` | V0.6 | 小米设备（原适配线：小米 8、Redmi K30 Pro、小米平板 5） | 这是目前归档到的最新小米线完整源码。 |
| `Vivo_Y93s/` | V0.8.4 | vivo Y93s / Android 8.1 / Funtouch OS | 这是目前归档到的最新 vivo 完整源码，包含锁屏直触修复候选。 |

## 如何打开

- 小米工程：在 Android Studio 中单独打开 `Xiaomi/`。
- vivo 工程：在 Android Studio 中单独打开 `Vivo_Y93s/`。
- 每个子目录都有自己的 `settings.gradle.kts`、根 `build.gradle.kts` 和 `app/`，请分别同步 Gradle、分别构建 APK。
- 不要从仓库最外层直接执行 Android Studio 的 Open Project；应选择对应设备子目录。

## 版本与验证状态（请注意）

### Xiaomi V0.6

- 归档记录：2026-10-30。
- 保留全屏来电识别、MIUI 顶部悬浮来电横幅扫描和开机状态检查。
- 原版本说明明确：若 MIUI 横幅按钮没有可访问的语义描述，本版只记录节点，不会盲目按坐标点击；该类横幅需要继续根据诊断日志适配。
- 这是目前能找到的最新小米线源码包，不代表所有小米设备/所有微信界面均已验证通过。

### Vivo Y93s V0.8.4

- 归档记录：2026-11-06。
- 在 V0.8.3 的全屏/横幅逻辑上，增加锁屏状态下对实时确认的微信接听按钮进行直接触摸的修复候选。
- V0.8.4 原始 README 明确：生成时没有完整 Android SDK/Gradle 环境，未执行完整 APK 编译，也没有在 vivo Y93s 真机验证。因此它是最新源码版本，不应误认为已通过真机回归。
- V0.8.3 曾有用户真机反馈，但随后仍出现锁屏接听问题；V0.8.4 是针对该问题的后续修复候选。

## 编译环境提示

- Xiaomi V0.6 原说明：JDK 17、Gradle 8.9，并在工程根目录配置 `local.properties` 中的 `sdk.dir`。
- Vivo Y93s V0.8.4 请按其 `README.md` 配置本机 Android SDK / Gradle；原始源码包没有提供 Gradle Wrapper。
- 不要把 `local.properties`、签名密钥、密码、API Token 或其他个人敏感文件提交到 GitHub。

## Git 使用建议

此仓库只存放源码和项目文档。每次让 Codex 修改时，建议先检查 diff 和测试结果，再合并 Pull Request。设备真机验证仍需在对应手机上完成。

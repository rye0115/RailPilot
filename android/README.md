# RailPilot Android（独立 APK）

将桌面版 v0.2.0 的核心闭环移植为原生 Android 应用：**Kotlin + Jetpack Compose + 系统 WebView**，包名 `com.rye0115.railpilot`。不使用 Android Studio / Playwright / Flutter / React Native。

## 功能（对齐桌面版 v0.2.0）

| 功能 | 说明 |
|---|---|
| 官方查票页 | WebView 打开 `kyfw.12306.cn/otn/leftTicket/init`，仅放行 `*.12306.cn` |
| 行程/候选车次/席别 | 控制台内查询（同源 `queryG`），勾选席别加入行程；Android Keystore 加密存储 |
| 候补计划 | 官方限额 6 单 × 3 日期 × 60 组合 × 19 人，本地编排（不代提） |
| 扫码登录 + checkUser | 官方登录页扫码；`POST /otn/login/checkUser`（`_json_att`）检测登录态 |
| 任务状态/倒计时 | 30 秒一轮低频查票、剩余时间、下轮倒计时、命中提醒（通知+震动） |
| 本地日志 | 环形缓冲 + 按日文件，自动脱敏（Cookie/证件/手机号/订单号） |
| 有票时提交一次 | 官方表单逐步核对（车次唯一性、区间、乘车人、席别、成人票、确认页复述），全部一致才点击一次；支付人工完成 |

## 安全设计（先于功能）

1. **只允许 `*.12306.cn`**：`shouldInterceptRequest`/`shouldOverrideUrlLoading` 双重拦截，非 12306 请求直接丢弃，仅记录主机名（不记录完整 URL）。
2. **不存密码**：仅支持官方页扫码登录，应用内没有密码输入。
3. **登录态只在 WebView**：Cookie/DOM 存储仅在应用私有 WebView 内；退出应用（真实 finish）自动清除；另有手动「清除登录态」。
4. **本地状态加密**：Android Keystore + EncryptedSharedPreferences（行程、候补计划、提交指纹）。
5. **不存身份证号/手机号/完整订单号**：数据模型无这些字段；日志强制脱敏。
6. **不自动支付**：引擎不访问任何支付接口；提交后停在官方确认页由人工支付。
7. **不绕过验证码**：官方页面出现验证即停止并提醒人工处理。
8. **单账号、无代理池、无设备伪装、无遥测、无第三方 IP 查询**。
9. **禁止云备份/设备迁移**：`allowBackup=false` + `dataExtractionRules` 全排除。
10. **防重复下单**：每次提交前记录指纹（candidate + 乘车人）；超时、重启、重复点击都不会自动重发，需在自检页人工确认后清除。

## 与桌面版的差异

- 订单核对（reconcile）未移植：提交一次后请在 12306 页面自行核对订单。
- 候补计划仅本地编排展示，不自动提交候补（与桌面一致）。

## 构建

环境（全部位于统一根目录，本机为 `G:\AndroidDev`；任务书原定 E 盘，本机无 E 盘，按“统一根目录、不写 C 盘”原则改用 G 盘）：

```text
G:\AndroidDev\
    jdk\            JDK 17 (Adoptium)
    sdk\            Android SDK 35 + build-tools 35.0.0 + platform-tools
    gradle\         GRADLE_USER_HOME（依赖缓存与 wrapper 发行包）
    gradle-dist\    Gradle 8.14.3 发行版（用于生成 wrapper）
    workspace\      源码工程（RailPilot 仓库，android/ 即本工程）
    output\         最终 APK
    tmp\            临时文件（含 ANDROID_USER_HOME）
    downloads\      下载的压缩包
    tools\MinGit\   便携版 git（本机未装 git）
```

构建步骤（PowerShell）：

```powershell
Set-ExecutionPolicy -Scope Process Bypass -Force
. G:\AndroidDev\env.ps1          # JAVA_HOME / ANDROID_HOME / GRADLE_USER_HOME / TEMP 全部指向 G 盘
cd G:\AndroidDev\workspace\RailPilot\android
.\gradlew.bat assembleDebug
Copy-Item app\build\outputs\apk\debug\app-debug.apk G:\AndroidDev\output\app-debug.apk -Force
```

说明：

- `gradle-wrapper.properties` 的 `distributionUrl` 使用腾讯镜像以避开 `services.gradle.org` 直连不稳定的问题，并已用**官方发行包的 SHA-256** 固定校验（`distributionSha256Sum`），镜像内容与官方一致。
- debug 签名密钥 `app\debug.keystore` 由 keytool 生成并随工程保存（标准 debug 密码），避免 AGP 在用户目录（C 盘）生成 `~/.android/debug.keystore`。
- 首次构建会通过 google()/mavenCentral() 下载依赖（Compose 等），缓存落在 `G:\AndroidDev\gradle`。

## 免责声明

本项目是个人出行辅助工具：自动化访问可能违反 12306 服务协议并触发风控；不保证购票成功，账号风险由使用者自担。所有规则以 12306 官方页面为准。

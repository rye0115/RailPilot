# RailPilot Android 独立 APK 任务书

> 这是一份**任务书**，只用于指导对方在他自己的电脑上构建 APK。
> 目标：把 `rye0115/RailPilot` 移植成独立 Android APK。
> 仓库里当前没有 Android 工程，必须新建 `android/` 工程；**不要**把 `dist/*.zip` 当成 Android 包。

---

## 0. 目标

- 新建原生 Android 工程
- 包名：`com.rye0115.railpilot`
- 技术栈：Kotlin + Jetpack Compose + Android WebView
- 产出：可安装的 `app-debug.apk`
- 所有工具、SDK、缓存、工程文件**集中放在一个根目录里，不要散落**

---

## 1. 硬性约束

- 不使用 Android Studio
- 不使用 Playwright、Tkinter、Flutter、React Native
- 只允许访问 `*.12306.cn`
- 不做自动支付
- 不绕过验证码
- 不支持多账号、代理池、设备伪装
- 不接任何 telemetry / analytics / 第三方 IP 查询
- 不保存密码、身份证号、手机号、完整订单号
- 登录态只在内存或 WebView 里，默认不落盘
- 所有文件**只放在 E 盘**，不要写 C 盘

---

## 2. 统一目录布局（必须遵守）

所有构建相关文件统一放在：

```text
E:\AndroidDev\
```

目录结构必须如下，不要散落到别处：

```text
E:\AndroidDev\
    jdk\           # JDK 17
    sdk\           # Android SDK
    gradle\        # Gradle 缓存
    workspace\     # 源码工程
        RailPilot\
            android\
    output\        # 最终 APK
    tmp\           # 临时文件
    downloads\     # 下载的压缩包
```

要求：

- JDK、SDK、Gradle 缓存、源码工程、APK 产物都必须在上述目录内
- 不要安装到 `C:\Program Files`
- 不要把缓存写到 `C:\Users\...\AppData`
- 不要在桌面、下载文件夹、临时目录里乱放工程
- 构建完成后只保留 `workspace\` 和 `output\`，其余 `tmp\`、`downloads\` 可以清理

---

## 3. 环境要求

- Windows 电脑，有 E 盘
- JDK 17
- Android SDK 35
- Android build-tools 35.0.0
- platform-tools
- Gradle 8.x

---

## 4. 安装步骤（全部走 E 盘）

如果你已经有 JDK 17，可以跳过 JDK 下载，但必须把 `JAVA_HOME` 指到 E 盘上的 JDK。

```powershell
$Root = "E:\AndroidDev"
New-Item -ItemType Directory -Force -Path `
  "$Root\downloads","$Root\jdk","$Root\sdk","$Root\gradle","$Root\workspace","$Root\output","$Root\tmp" | Out-Null

# 1) JDK 17
$jdkZip = "$Root\downloads\jdk17.zip"
Invoke-WebRequest `
  "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk" `
  -OutFile $jdkZip
Expand-Archive $jdkZip -DestinationPath "$Root\jdk"
$jdkHome = (Get-ChildItem "$Root\jdk" -Directory | Where-Object Name -like "jdk-17*" | Select-Object -First 1).FullName

# 2) Android command-line tools
$cliZip = "$Root\downloads\android-cmdline-tools.zip"
Invoke-WebRequest `
  "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip" `
  -OutFile $cliZip
Expand-Archive $cliZip -DestinationPath "$Root\sdk\_tmp"
Move-Item "$Root\sdk\_tmp\cmdline-tools" "$Root\sdk\cmdline-tools" -Force

# 3) 环境变量只指向 E 盘
[Environment]::SetEnvironmentVariable("JAVA_HOME", $jdkHome, "User")
[Environment]::SetEnvironmentVariable("ANDROID_HOME", "$Root\sdk", "User")
[Environment]::SetEnvironmentVariable("GRADLE_USER_HOME", "$Root\gradle", "User")

$env:JAVA_HOME = $jdkHome
$env:ANDROID_HOME = "$Root\sdk"
$env:GRADLE_USER_HOME = "$Root\gradle"
$env:Path = "$jdkHome\bin;$Root\sdk\cmdline-tools\latest\bin;$Root\sdk\platform-tools;$env:Path"
$env:TEMP = "$Root\tmp"
$env:TMP = "$Root\tmp"

# 4) 安装 SDK 组件
& "$Root\sdk\cmdline-tools\latest\bin\sdkmanager.bat" `
  --sdk_root="$Root\sdk" `
  "platform-tools" `
  "platforms;android-35" `
  "build-tools;35.0.0"

# 5) 接受 license
1..20 | ForEach-Object { "y" } |
  & "$Root\sdk\cmdline-tools\latest\bin\sdkmanager.bat" --licenses
```

---

## 5. 工程创建

必须把仓库克隆到统一工作目录：

```powershell
cd E:\AndroidDev\workspace
git clone https://github.com/rye0115/RailPilot.git
cd RailPilot
git switch develop
```

如果仓库里还没有 `android/`，就新建：

```powershell
New-Item -ItemType Directory -Force -Path android | Out-Null
cd android
```

工程结构：

```text
android/
  settings.gradle.kts
  build.gradle.kts
  app/
    build.gradle.kts
    src/main/AndroidManifest.xml
    src/main/java/com/rye0115/railpilot/
      MainActivity.kt
      ...
    src/main/res/
      values/strings.xml
      values/themes.xml
      xml/network_security_config.xml
```

---

## 6. 功能范围（对齐桌面版 v0.2.0 的核心闭环）

1. 打开 12306 官方查票页
2. 保存行程、候选车次、席别
3. 生成候补计划
4. 扫码登录并检测 `checkUser`
5. 显示任务状态、倒计时、安全自检
6. 生成本地日志
7. “有票时提交一次”，最终支付由用户手动完成

---

## 7. 安全要求

- 只允许 `*.12306.cn` 的网络请求
- 不保存 12306 密码
- 登录态只在内存/WebView 里
- 本地状态用 Android Keystore + EncryptedSharedPreferences
- 不保存身份证号、手机号、完整订单号
- 不自动支付
- 不支持多账号
- 不引入任何第三方 IP 查询、CDN 扫描、代理池
- 不接 telemetry

---

## 8. 构建命令

```powershell
cd E:\AndroidDev\workspace\RailPilot\android
gradlew.bat assembleDebug
```

构建完成后，把 APK 复制到统一输出目录：

```powershell
Copy-Item `
  "app\build\outputs\apk\debug\app-debug.apk" `
  "E:\AndroidDev\output\app-debug.apk" -Force
```

最终产物：

```text
E:\AndroidDev\output\app-debug.apk
```

---

## 9. 整理与清理

- `downloads\` 和 `tmp\` 只放临时文件，构建结束后可以清空
- `output\` 只放最终 APK
- `workspace\` 只放源码工程
- 不要把 JDK、SDK、Gradle、APK 散落到桌面或 C 盘
- 不要修改系统全局 PATH，只在本会话里临时追加

---

## 10. 验收标准

- APK 能安装并启动
- 能打开 12306 查票页
- 能保存行程、生成候补计划
- 能扫码登录并检测 `checkUser`
- 退出后无明文 Cookie、密码、身份证号
- 只访问 `*.12306.cn`
- 不自动支付
- 不支持多账号
- 所有构建文件都在 `E:\AndroidDev\` 下，没有散落到 C 盘

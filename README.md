# cuculus-update

中文 · [English](README_EN.md)

通过 GitHub Releases 等发布源实现 App 内自更新：检查最新版 → 断点续传下载 APK → 经 FileProvider 交给系统安装器。消费者 App **无需声明任何权限、Service 或 Provider**，全部由库 manifest 合并。

Cuculus 工具系列的 `update` 成员（取自杜鹃巢寄生）。Android 优先，命名与 API 刻意不绑定平台，为 KMP / Flutter 留位。源自 [Venera Native](https://github.com/lwtor/venera-native)。

> 完整知识库（面向 AI 一步到位接入）：[`llms.txt`](llms.txt) · [`AGENTS.md`](AGENTS.md) · [`docs/`](docs/README.md)。接入前先读 [`docs/09-llm-playbook.md`](docs/09-llm-playbook.md)，含决策树、可复制代码与验收清单。

## 环境要求

| 项 | 版本 |
|---|---|
| JDK | 17 |
| Gradle | 9.5.0（wrapper 已包含） |
| AGP | 9.3.1（内置 Kotlin，无需单独插件） |
| compileSdk / minSdk | 37 / 26 |

## 接入

**方式一：Maven Central（推荐，一行依赖）**

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("io.github.lwtor:cuculus-update:1.1.1")
    // Dispatchers.Main 实现来自 coroutines-android，POM 不会带出，需显式声明
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
```

> okhttp 5.5.0、coroutines-core 1.11.0 由 POM 自动带出；`core-ktx` 与 `work-runtime-ktx` 是运行时依赖。若版本冲突，以消费方声明为准。

**方式二：本地 AAR（无网络或离线开发时）**

```bash
sh gradlew :updater:assembleRelease
# 产物 updater/build/outputs/aar/updater-release.aar → 复制到 app/libs/
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(files("libs/updater-release.aar"))

    // AAR 不带传递依赖，需自行声明（版本见 docs/11-testing-and-build.md）
    implementation("com.squareup.okhttp3:okhttp:5.5.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
}
```

**方式三：mavenLocal（本地调试用坐标依赖）**

```bash
sh gradlew :updater:publishToMavenLocal
# 产物 ~/.m2/repository/io/github/lwtor/cuculus-update/1.1.1/
```

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenLocal()   // 须在 google()/mavenCentral() 之前
        google()
        mavenCentral()
    }
}

// app/build.gradle.kts
dependencies {
    implementation("io.github.lwtor:cuculus-update:1.1.1")
    // Dispatchers.Main 实现来自 coroutines-android，POM 不会带出，需显式声明
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
}
```

在 `Application.onCreate()` 中创建**进程唯一**的 `Updater`（不要在 Activity 属性初始化器里创建，此时 Context 尚未 attach）：

```kotlin
class MyApplication : Application() {
    lateinit var updater: Updater
        private set

    override fun onCreate() {
        super.onCreate()
        updater = Updater.create(
            applicationContext,
            UpdaterConfig(
                owner = "your-org",
                repository = "your-app",
                fileProviderAuthority = "$packageName.updater",
            ),
        )
    }
}
```

并在 `<application android:name=".MyApplication" ...>` 注册。

## 使用

```kotlin
// 检查更新
when (val check = updater.check(BuildConfig.VERSION_CODE.toLong())) {
    is UpdateCheck.Available -> showUpdate(check.versionCode, check.asset)
    is UpdateCheck.UpToDate -> showUpToDate()
    UpdateCheck.NoInstallableAsset -> showNoApk()
}

// 前台下载（WorkManager + 进度通知，离开页面/锁屏仍继续）
val apk = updater.downloadInForeground(asset)
updater.observeForegroundProgress().collect { fraction -> /* 0f..1f 或 null */ }
updater.cancelForegroundDownload()

// 或内联下载（调用方协程，字节级进度）
val apk = updater.download(asset) { progress -> render(progress.fraction) }

// 安装（返回 Launched | Failure，用户需在系统弹窗确认）
val result = updater.install(apk)

// 启动检查 + 静默预下载（须在 IO 协程调用；不抛异常）
lifecycleScope.launch(Dispatchers.IO) { updater.checkAndPrefetch(BuildConfig.VERSION_CODE.toLong()) }
updater.status.collect { status -> /* Idle | UpdateAvailable | Downloaded */ }
```

`cachedApk(versionCode)` 复用已下载 APK，仅当记录文件仍存在且为有效 APK 时返回。

## 配置

| 字段 | 默认值 | 说明 |
|---|---|---|
| `owner` / `repository` | — | GitHub 所有者 / 存放**你自己 App APK** 的仓库 |
| `fileProviderAuthority` | — | 必须等于 `${applicationId}.updater`（除非改写 manifest） |
| `scope` | `self_update` | 隔离缓存目录、SharedPreferences、通知渠道与 work 名 |
| `versionResolver` | `AssetNameSuffix()` | 从 release 解析 versionCode 的策略 |
| `strings` | 中文 | 通知渠道名/描述、标题、`String.format` 进度文案 |
| `sourceMode` | `CURRENT_REPO` | `ARTIFACT_REPO` 为共享公共制品库（多 App 用 tag 前缀区分） |
| `artifactRepo` | `null` | 制品库坐标；默认 `lwtor/cuculus-artifacts` |
| `artifactNamespace` | `null` | 共享库中的 tag 前缀；默认取 `repository` |
| `apiBaseUrl` | `https://api.github.com` | GitHub Enterprise 可覆写 |

版本解析：`AssetNameSuffix()` 读 asset 名尾部数字（`app-v1.9.3-1009003.apk` → `1009003`）；`TagScheme()` 把 `v1.9.3` 折算为 `1_009_003`；`Or(a, b)` 依次回退。只有解析出的 versionCode **严格大于**已安装版本才算更新。asset 命名契约见 [`docs/05-release-contract.md`](docs/05-release-contract.md)。

落盘于 `cacheDir/updater/<scope>/`（`.apk.part` 为续传点），记录存于 SharedPreferences `<scope>.updater`。库 manifest 合并 `INTERNET`、`ACCESS_NETWORK_STATE`、`REQUEST_INSTALL_PACKAGES`、`FOREGROUND_SERVICE(_DATA_SYNC)`、`POST_NOTIFICATIONS`、WorkManager 前台服务及 FileProvider；API 33+ 的 `POST_NOTIFICATIONS` 仍需运行时申请，未授权时下载照常、仅通知隐藏。

## 能力边界

- 不做静默安装：拉起系统安装器，用户逐次确认；**不回报安装结果**。
- 不校验签名一致性（由系统安装器判定），不做差分包，不内置 UI。
- 只读 `/releases/latest`：**草稿与预发布被排除**，仅预发布的仓库会得到 404。
- 多个 ABI asset 时按 contentType + 体积挑一个，不按设备 ABI 匹配。
- 下载失败不自动重试；再次触发时靠 `.part` 续传。

## 示例与构建

`:sample` 是经典 View 演示 App，manifest 故意不声明任何权限/provider（能跑即证明合并生效），并可在两种更新源间切换测试。完整说明见 [`docs/`](docs/README.md)。

```bash
sh gradlew :updater:testDebugUnitTest --console=plain   # 单元测试
sh gradlew :updater:assembleRelease --console=plain
sh gradlew :sample:assembleDebug --console=plain
sh gradlew :updater:publishToMavenLocal --console=plain # io.github.lwtor:cuculus-update:<updaterSdkVersion>
```

## License

Apache-2.0。见 `LICENSE` 与 `NOTICE`。

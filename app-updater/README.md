# 接入 app-updater

## 模块

将本目录的受版本控制文件复制到宿主根目录，排除 build 和本机配置。也可将 settings 中的 projectDir 指向本目录。已有同包名更新库时先比对再合并，避免重复类、Provider 和下载初始化器。宿主需提供 Android Library 与 Kotlin Android 插件、Google Maven 和 Maven Central，支持 AndroidX、JDK 17、compileSdk 36、minSdk 26 或更高。依赖和各功能源码目录见 [build.gradle.kts](build.gradle.kts)。

```kotlin
// settings.gradle.kts
include(":app-updater")
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation(project(":app-updater"))
}
```

检查[清单](src/main/AndroidManifest.xml)合并结果，特别是包可见性、安装来源权限及 FileProvider。下列代码使用 `com.example.appupdater` 包。示例变量由宿主提供，服务根地址和已核实的签名指纹格式见[分发接口](distribution/)。

## 在 Activity 内嵌入发现页

每个宿主 Activity 创建一个会话。页面随导航创建和移除，下载会话在切页时保留。在主线程执行以下步骤。

```kotlin
val session = DiscoverySession(this, origin, signerCsv)
val scale = minOf(widthPx / 1920f, heightPx / 1080f)
val panel = DiscoveryPanel(this, session, scale, Runnable {
    sidebarItem.requestFocus()
}, DiscoveryStyle(accent = accentColor))
content.addView(panel, (1524 * scale).toInt(), (1080 * scale).toInt())
```

- 将页面放在宿主内容区，由宿主提供背景和侧栏，尺寸按 1920 × 1080 pt 等比缩放。侧栏按右或确定调用 `panel.enter()`，移出或取消待进入时调用 `panel.cancelEntry()`。
- 内容区获焦时拦截 MENU，首次按下调用 `panel.manage()`，消费重复及抬起事件。返回先关闭弹层，再把焦点交回侧栏。触屏长按图标可打开相同菜单。
- 在 onResume 调用 `session.refreshInstalled()`，在 onDestroy 调用 `session.close()`。每个会话只绑定一个可见面板，避免重复创建下载队列。

仅需要弹窗的宿主可改用 `AppRecommendations.show(this, lifecycleScope, distribution)`。该方式关闭弹窗即结束会话，再次打开时对账。使用 lifecycleScope 时由宿主引入兼容的 lifecycle-runtime-ktx 及协程依赖。自更新入口见[自更新](self-update/)。

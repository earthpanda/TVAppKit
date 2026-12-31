# 应用自更新

[生命周期接入](src/TvUpdates.kt) · [底层入口](src/AppUpdater.kt) · [正式 Release](src/ReleaseSource.kt) · [更新对话框](src/UpdateDialog.kt) · [解析测试](test/ReleaseSourceTest.kt)

推荐 Java 和 Kotlin 宿主直接在 Activity.onCreate 初始化下列对象，构造时执行升级清理。分别在 onStart、onStop、onDestroy 调用同名方法和 close。设置页的检查更新按钮调用 checkNow。origin 为 HTTPS 服务根地址，手动升级直接校验当前安装包的签名。

```java
TvUpdates updates = new TvUpdates(this, "owner/repository", origin);
```

已有协程生命周期管理的宿主也可以直接使用下列接口。两种方式选一种。

```kotlin
// 直接使用底层接口时，在启动阶段清理
AppUpdater.cleanupInstalled(this)
// 进入前台
AppUpdater.checkAndPrompt(this, lifecycleScope, repository, interactive = false, distribution = distribution)
// 用户点击检查更新
AppUpdater.checkAndPrompt(this, lifecycleScope, repository, interactive = true, distribution = distribution)
```

repository 使用当前应用的 owner/repository。接入 [Distribution](../distribution/) 后，自更新按正式库存选源。已入库应用的自动检查、手动检查和 APK 下载均使用自有服务，与是否有发现页、弹窗或推荐位无关。按包名查询时，只有服务明确返回 HTTP 404 和 NO_RELEASE，自动检查才访问本应用 GitHub 最新正式 Release 直链。配置缺失、网络错误、清单或校验异常均不得换源。手动检查始终使用自有服务。未入库时自动检查静默读取正式 Release 的 `releases/latest/download/update.json`，只接受同仓库正式附件路径。兼容六字段清单，全程无需 GitHub API。服务失败时手动检查提示用户。手动检查未配置服务时提示“更新服务尚未配置”，不会切换到 GitHub。迁移旧调用时必须补上服务配置。

自更新失败或取消后从头下载。安装由系统确认，升级后的版本负责启动清理。启用这项能力不要求增加发现页。

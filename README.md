# TVAppKit

Android TV 应用的功能参考与可接入源码。可以只读一项功能，沿用宿主已有的导航和视觉设计。要直接使用时，接入完整的 `app-updater` Android Library，按需开启入口。各功能目录共用一个 Gradle 模块，单独复制一个目录通常不能编译。

## 从需求找实现

| 想做什么 | 先看这里 |
| --- | --- |
| 在导航中加入「发现」，适配按键、焦点、主题和菜单 | [发现页面](app-updater/discovery/) |
| 串行下载、暂停、继续、取消、进程重启恢复 | [下载队列](app-updater/downloads/) |
| 从服务读取推荐目录和手动更新清单 | [分发接口](app-updater/distribution/) |
| 自动检查、手动更新、升级提示 | [应用自更新](app-updater/self-update/) |
| 校验 APK、授权、打开系统安装器 | [安装与校验](app-updater/installation/) |
| 从正式签名 APK 生成十一字段 update.json | [发布工具](tools/) |

## 直接接入

1. 阅读[模块接入说明](app-updater/README.md)，核对已有更新逻辑和依赖。保留现有入口的升级路径。
2. 按需要选择嵌入页面、弹窗或自更新。推荐和自更新可以分别启用。仓库不内置应用目录、服务地址或信任证书。
3. 按[验收清单](docs/验收.md)测试真实应用。建议记录引入时的提交号，升级时对比相关目录和模块配置。

## 在本仓库验证

使用 JDK 17、Android SDK 36 和 Gradle 8.13，设置 ANDROID_HOME 或本地 sdk.dir。构建使用 AGP 8.13.2 和 Kotlin 2.3.10。在根目录执行以下命令，或从已有 Gradle Wrapper 通过 `-p` 指定本仓库目录。

```shell
gradle --no-daemon :app-updater:testDebugUnitTest :app-updater:assembleRelease
```

构建产物为 Android 库。要在电视上体验，请先接入宿主应用并提供服务配置。

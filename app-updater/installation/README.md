# 安装与校验

[安装工具](src/UpdatePackage.kt) · [推荐包校验](../distribution/src/Distribution.kt) · [共享文件范围](../src/main/res/xml/app_update_paths.xml)

推荐包校验长度、SHA-256、包名、版本号、版本名、签名与最低系统版本，并检查设备兼容性。覆盖现有应用时必须签名一致且版本号递增。安装前再次校验，授权仅针对 FileProvider 提供的安装文件。缺少安装来源权限时跳转系统设置，用户返回后再次点击安装。

自更新文件在缓存目录 app-updates，推荐包在私有文件目录 recommended。自更新成功后在下次启动调用 cleanupInstalled，推荐应用安装完成后通过 refreshInstalled 重新核对。

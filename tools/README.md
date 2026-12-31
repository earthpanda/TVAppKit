# 生成 update.json

[create_manifest.py](create_manifest.py) 只读取本地最终签名的独立 APK。需要 Python 3、Java 和 Android SDK Build Tools，确保 aapt 在 PATH 下，或传入 --aapt。工具会调用 apksigner 验签，默认查找同一版本的 lib/apksigner.jar。

```shell
python tools/create_manifest.py --repository example/project --tag v1.2.0 --apk project.apk --output update.json
```

标签应等于 APK 版本名或加 v 前缀。输出文件必须尚不存在。核对六项基础字段 schemaVersion、versionCode、versionName、apkUrl、size、sha256 和五项分发字段 distributionVersion、packageName、minSdk、supportedAbis、signerSha256。两种格式版本均为 1，ABI 和签名为数组，size 单位为字节。

通过 GitHub 网页维护正式 Release 附件，保留文件名。APK 完全不变时可以只补齐清单，务必使用原附件生成。上传后用普通下载地址复核摘要。工具不会上传或发布。

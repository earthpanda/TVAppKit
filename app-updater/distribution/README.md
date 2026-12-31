# 分发接口

[服务客户端与候选包](src/Distribution.kt) · [字段和来源测试](test/DistributionTest.kt) · [接入步骤](../README.md)

`Distribution(origin, trusted)` 接受 HTTPS 根地址和独立核对的签名证书 SHA-256 集合。推荐页面的 signerCsv 是逗号分隔的十六进制指纹，每项 64 位。调试构建可使用回环地址，明文例外应仅放在调试配置中。

| GET | 响应 |
| --- | --- |
| `/v1/recommendations?client=<当前包名>` | 顶层 items 数组，每项包含 id（包名）、name、iconUrl、release |
| `/v1/apps/<包名>/update.json` | [十一字段清单](../../tools/)，无版本时可返回 404 和 `{"code":"NO_RELEASE"}` |
| `/v1/icons/<摘要>.png` | 同源图标，最多 2 MiB，每边最多 512 像素 |
| `/v1/files/<sha256>.apk` | 同源文件，续传需要正确处理 Range 和实体标识 |

推荐条目中的 release 与手动更新清单使用相同格式，apkUrl 和 iconUrl 必须是完整同源地址。客户端过滤当前宿主及未受信任的签名，手动升级须匹配已安装包。清单来源和 GitHub 自动检查的地址规则分开校验。

推荐目录根据展示范围保留当前包。当前包的手动检查和下载走同一分发服务，自动检查仍由应用自身的 GitHub 正式版本提供。

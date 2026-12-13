# 安装包下载

> 本页已有安装包不含本次 MOD 悬浮菜单、双倍渲染及 WebDAV 上传功能。请从当前源码执行 `./build.sh --playtest` 构建。

| 文件 | 说明 | SHA256 |
| --- | --- | --- |
| [下载最新内测版（GitHub Release 资产）](https://github.com/zengzqh/huang/releases/download/playtest-077945dbc580/AurumBlade-Android14-arm64-playtest.apk) | 内测工坊更新版，API 34、arm64-v8a | `0bdfda945ca8d1e0849af5a9e1a8ad8bd7a741cc5b777327697e495689ceec8e` |
| [AurumBlade-Android14-arm64.apk](./AurumBlade-Android14-arm64.apk) | 普通版，包名 `org.aurumblade.offline`，标题“黄金之剑 64位” | `ff3a5ff8a37c94b73276581f45d641b2f98902863b8482528388415510e3aa94` |
| [仓库内旧版内测 APK](./AurumBlade-Android14-arm64-playtest.apk) | 旧版，未包含本次多词条、药水回复值和更多武器类型更新 | `a07daa877ff04d8b2d00b50a20497b2b5fd8242d51f10b892429c815c1acaf3f` |

- 内测版包含更多武器类型、每件装备最多 6 个原生词条槽（28 种可选）、药水回复值与堆叠数量自定义，以及已有的防具/物品工坊功能。原版记录上限是 6 条，不支持 28 条同时写在一件装备上。
- 内测版还包含升级点 **9,999,999**、线性纹理过滤和离线购买测试钱包；不访问网络、不提供真实内购。
- Release 包使用 GitHub Actions 新生成的签名证书。覆盖安装此前内测包可能提示签名不一致；请先卸载旧内测包，再安装新包。卸载应用会删除本地存档，请先自行备份或确认可接受。
- 普通包和内测包可以并存、存档隔离。直接安装时需允许“安装未知来源应用”。

本地有 Android SDK/NDK/JDK 时，也可运行 `./build.sh` 或 `./build.sh --playtest` 重新构建。

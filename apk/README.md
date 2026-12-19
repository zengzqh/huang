# 安装包下载

| 文件 | 说明 | SHA256 |
| --- | --- | --- |
| [下载最新内测版（GitHub Release 资产）](https://github.com/zengzqh/huang/releases/download/playtest-7ca09523bff8/AurumBlade-Android14-arm64-playtest.apk) | 双英雄联机、独立视角与独立存档，API 34、arm64-v8a | `93334b799ff4b995cb3eb1fa4c1ffe52b99ac4027dfa38749a93e37cb5b11264` |
| [旧版战灵联机（不兼容双英雄版）](https://github.com/zengzqh/huang/releases/download/playtest-ef7afe72e0a3/AurumBlade-Android14-arm64-playtest.apk) | 双人局域网合作（实验）、WebDAV 分项备份和还原，API 34、arm64-v8a | `d5ac0f6f27f851a2765126326d7137a3819959b9153706cf5b1ac19c936af8c1` |
| [上版 MOD 与 WebDAV 上传版](https://github.com/zengzqh/huang/releases/download/playtest-8924ea77c889/AurumBlade-Android14-arm64-playtest.apk) | MOD 悬浮菜单、WebDAV 上传、双倍渲染，API 34、arm64-v8a | `253c6e063057a6c63c3976f534b33fffb868d67ac795aac8a95f206eb361a842` |
| [上版内测工坊](https://github.com/zengzqh/huang/releases/download/playtest-077945dbc580/AurumBlade-Android14-arm64-playtest.apk) | 内测工坊更新版，API 34、arm64-v8a | `0bdfda945ca8d1e0849af5a9e1a8ad8bd7a741cc5b777327697e495689ceec8e` |
| [AurumBlade-Android14-arm64.apk](./AurumBlade-Android14-arm64.apk) | 普通版，包名 `org.aurumblade.offline`，标题“黄金之剑 64位” | `ff3a5ff8a37c94b73276581f45d641b2f98902863b8482528388415510e3aa94` |
| [仓库内旧版内测 APK](./AurumBlade-Android14-arm64-playtest.apk) | 旧版，未包含本次多词条、药水回复值和更多武器类型更新 | `a07daa877ff04d8b2d00b50a20497b2b5fd8242d51f10b892429c815c1acaf3f` |

- 双英雄联机要求两台手机均安装新版。各自选择本机角色，在相同地图会合，进度需两人各自 SAVE。详见[联机说明](../README.md)。
- 内测版包含更多武器类型、每件装备最多 6 个原生词条槽（28 种可选）、药水回复值与堆叠数量自定义，以及已有的防具/物品工坊功能。原版记录上限是 6 条，不支持 28 条同时写在一件装备上。
- 内测版还包含升级点 **9,999,999**、线性纹理过滤和离线购买测试钱包；新版支持手动 WebDAV 上传、还原和可信 Wi-Fi 下的双人合作，不提供真实内购。
- Release 包使用 GitHub Actions 新生成的签名证书。覆盖安装此前内测包可能提示签名不一致；卸载会删除本地存档。上版请先用 MOD 上传到 WebDAV 并记下 ZIP 文件名；确认备份成功再换版。新版可在 MOD 中选择还原内容。
- 普通包和内测包可以并存、存档隔离。直接安装时需允许“安装未知来源应用”。

本地有 Android SDK/NDK/JDK 时，也可运行 `./build.sh` 或 `./build.sh --playtest` 重新构建。

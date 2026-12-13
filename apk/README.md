# 安装包下载

| 文件 | 说明 | SHA256 |
| --- | --- | --- |
| [AurumBlade-Android14-arm64.apk](./AurumBlade-Android14-arm64.apk) | 普通版，包名 `org.aurumblade.offline`，标题“黄金之剑 64位” | `ff3a5ff8a37c94b73276581f45d641b2f98902863b8482528388415510e3aa94` |
| [AurumBlade-Android14-arm64-playtest.apk](./AurumBlade-Android14-arm64-playtest.apk) | 离线内测版，包名 `org.aurumblade.offline.playtest`，标题“黄金之剑·内测” | `a07daa877ff04d8b2d00b50a20497b2b5fd8242d51f10b892429c815c1acaf3f` |

- 两个包可同时安装，存档互相独立。
- 内测版：新角色赠送 1,000 金币 / 1,000 钻石，每次成功购买道具后金币与钻石自动刷新为 **9,999,999**。
- 内测版左上角“工坊”按钮：上一版 APK 支持自定义武器、防具、药水与物品数量/数值及单条装备词条；升级点为 **9,999,999**，并启用线性过滤的画质增强。
- 当前源代码另新增了多武器类型、单件装备 6 条词条槽和药水回复值自定义；表中 APK 尚未包含这些更新，需在 Android SDK/NDK/JDK 构建环境中重新生成。
- Android 14（目标 API 34）、仅 `arm64-v8a`、自签名；不访问网络，不提供真实内购。
- 在 GitHub 页面点开文件后选择 **Download** 即可下载；手机浏览器打开会自动触发下载。
- 直接安装 APK 时需允许“安装未知来源应用”。存档在应用私有目录，卸载或清除数据会丢失进度。

APK 为构建产物，也可以用 `./build.sh` 与 `./build.sh --playtest` 在本地重新生成。

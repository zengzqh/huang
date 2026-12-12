# 黄金之剑 · Android ARM64 离线版

适配随仓库提供的《黄金之剑》（Aurum Blade 中文版 1.0.0）。安装文件在 [apk/](./apk/README.md)：普通版 `AurumBlade-Android14-arm64.apk`，离线内测版 `AurumBlade-Android14-arm64-playtest.apk`。这是**非官方、自签名**的独立移植包，不是原版应用的覆盖更新。

## 在手机上使用

- 面向 Android 14（目标 API 34），仅包含 `arm64-v8a`。需要 ARM64 设备、触摸屏和 OpenGL ES 1.1。没有打包 ARM32 或 x86 运行库。
- 将 APK 下载到手机，点开安装。只需这一个文件，不用解压三个 ZIP 或另外放置数据包。若系统提示，请先确认安装包来源可信。也可用 `adb install AurumBlade-Android14-arm64.apk`。
- 启动“黄金之剑 64位”，等待片头结束，轻触标题画面进入菜单。横屏按比例显示，超宽屏两侧可能有黑边。左下移动，右下攻击；按系统返回键会先询问是否退出。
- **存档**：完成开场战斗和剧情，在可存档区域点右上角 `SAVE` → `YES`。重开游戏后选“继续游戏”。存档在新包 `org.aurumblade.offline` 的私有目录内，不自动读取旧版进度。退出前请手动保存；卸载或清除应用数据会丢失本地进度。
- **离线范围**：只声明振动权限。不访问网络、电话标识或共享存储，不提供内购、外部网页、服务器存档等服务。原界面可能仍能看到相关入口。

## 移植内容

原包只有 `armeabi/libGameNDKLIB.so`（32 位 ARM），没有原生源码。不能通过修改目标 SDK、重命名库文件或更换 ABI 目录使它在纯 64 位系统上运行。

1. `tools/prepare.py` 从 `lib+其他.zip` 读取指定版本的游戏库、图标和中文资源表，从 `assets.zip` 提取 3,181 个游戏资源（PNG、DAT、MP3）。不沿用旧 DEX、启动器、签名和 `.inject` 载荷。已检查 `assets附.zip`，其中的 `copy.inject` 含与游戏运行无关的私有数据，未将其或预置存档打进 APK。
2. `tools/translate.py` 根据原库的符号、代码/数据标记和跳转表，把从游戏入口可达的 1,148 个 Thumb 函数静态转为 C，再编译为真正的 AArch64 `libaurum.so`。这是针对所附版本的转换器，不是通用 APK 转换工具。
3. `native/` 在有界内存中保留游戏原有数据布局，以偏移而非截断的 64 位指针引用游戏数据。重新实现原 Android 边界、计时、字符串、GLES 与 JNI 调用。运行时不加载原 ARM32 ELF。
4. `app/` 提供新 Activity、20 Hz 渲染、两种横屏布局、双指触摸、中文文本、背景音乐和音效、前后台暂停与本地文件保存。

## 重新构建

需要 Linux x86-64、Python 3.10+、JDK 17、Android SDK Platform 34、Build Tools 34.0.0 和支持 16 KiB 页对齐的 Android NDK（建议 r27 或更新）。不需要 Gradle。原始 ZIP 保持在仓库根目录，不要重新压缩；构建会校验输入版本。

```sh
python3 -m venv .venv
. .venv/bin/activate
python3 -m pip install -r requirements.txt
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/<已安装的版本号>"
./build.sh
```

`build.sh` 默认用 NDK 的 `aarch64-linux-android26-clang`。也可通过 `ANDROID_CC` 指定等效的 Android ARM64 编译器驱动。构建结果最低 API 26、目标 API 34。中间产物位于 `build/android/`，签名与校验成功后才会替换仓库根目录的 APK。

首次本地构建默认在 `~/.android/aurum-local.p12` 生成本机测试密钥，不随仓库分发。自有签名可设置 `SIGNING_KEYSTORE`、`SIGNING_ALIAS` 和 `SIGNING_PASSWORD` 环境变量。**不同签名不能直接覆盖安装**，请妥善保管自己的签名密钥，不要提交到仓库。

## 离线内测版（购买自动刷新余额）

`./build.sh --playtest` 构建独立的内测包 `AurumBlade-Android14-arm64-playtest.apk`（包名 `org.aurumblade.offline.playtest`，标题“黄金之剑·内测”），与普通版并存安装、存档互不干扰。仅供单机内测：

- 新角色初始赠送 1,000 金币、1,000 钻石（Gem），便于首次购买。
- 每次成功购买道具后，金币与钻石自动刷新为 **9,999,999**，无需真实支付。钻石购买会立即保存；金币购买在下次保存时写入存档。
- 珍宝店顶部已加宽以容纳 7 位数余额；充值入口提示为离线内测，不会发起真实扣费或网络请求。
- 桌面验证：`./tests/smoke.sh --playtest`（双分辨率新游戏/战斗/存档/读档）及珍宝店购买后余额刷新实测均通过。

### 内测版额外功能（工坊）

内测版主界面左上角有一个半透明“工坊”按钮，点开“内测工坊”面板即可自定义装备，全部改动只写进本机存档，普通版不受影响：

- **自定义武器**：在 11 把短剑/剑/斧等武器之间切换（“下一把武器”），填入四维与词条数值，点“放入背包”直接得到一把满数值武器。新武器 1 级可用、要求属性已清空，拿到手即可装备。
- **自定义词条**：词条编号 0-27 对应游戏原有词条（0 最大HP、1 最大MP、2 最小攻击、3 最大攻击、4 防御、5-8 属性伤害、13 格挡、14 暴击率、15 暴击伤害、20 金钱、21 经验、24 魔法增幅、25 速度、27 追加伤害）。词条数值与武器攻击力同值，面板上会显示“火属性伤害 +777”这类附加行。
- **一键改数值**：“背包全部改为该数值”会把背包里已有的装备统一改成当前填写的数值与词条，方便把旧装备一起强化。
- **升级点 9,999,999**：角色面板的 `+ STAT POINT` 每帧刷新为 9,999,999，升级加点不再受上限限制。
- **画质增强**：内测版把所有纹理过滤从最近邻改为线性过滤，2012 年的低分辨率贴图在高分屏上不再有锯齿块。

## 验证与边界

- `build.sh` 运行 `apksigner verify`、`zipalign -c` 和 `tests/verify.py`，检查签名、资源、权限、JNI 导出、ELF 架构、段对齐以及不存在 ARM32 依赖和文本重定位。
- 在 Linux 上安装 C 编译器、Mesa EGL/GLES 1.x 开发文件和软件渲染驱动后，运行 `./tests/smoke.sh`。可设置 `TEST_FONT` 为一个支持中文的 TTF/OTF 文件。脚本使用同一份转换后的游戏逻辑、JNI、资源和存档代码，替换 Android 显示、音频与时钟，测试 480×320、568×320 的新游戏、开场战斗、保存、另起进程读档和角色面板。截图与日志在 `build/smoke/`。测试存档不打包。
- 本次还在 ARM64 指令模拟环境中执行了从 APK 提取的 64 位库，使用桌面 JVM 和 Mesa 离屏渲染验证了开场、战斗、存读档、移动及菜单。此项验证与桌面脚本都**不等于 Android 真机测试**。尚需在实际 Android 14 手机上确认安装、触屏、GPU 显示、声音、切后台恢复和后续关卡。

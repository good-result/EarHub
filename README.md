# 耳机中转站（EarHub）

一个纯本地的 Android 蓝牙耳机控制 App，用来替代厂商官方 App：不申请账号、不联网、不上传任何数据，所有设置直接走本机蓝牙链路下发给耳机。

包名 `com.earshub.app`，单 Activity + 程序化 UI，无第三方 UI 框架。

## 为什么做这个

手里的 roselink 方案耳机（杰理 / 物奇芯片）官方 App 需要登录、要联网、界面广告位多，而且同品牌不同型号混在同一个 App 里经常认错设备。这个 App 只做一件事：把耳机自己的控制协议走通，用一套干净界面同时管几只耳机。

## 已适配机型

| 机型 | 芯片/协议族 | 状态 |
| --- | --- | --- |
| LEITEYRE StarJoy Ultra（TWS） | 杰理 · BLE FE + SPP | 可用：降噪、音效、编码、提示音、手势、电量、游戏模式 |
| ROSE CAMBRIAN（头戴） | 杰理 · SPP | 可用：降噪、音效、编码、手势、电量 |
| ROSE CERAMICS-X | 物奇 7033 私有通道 | 连接与通道已通，帧封装仍在探测 |

## 功能

- 降噪四档（降噪 / 风噪 / 普通 / 通透，按机型实际档位显示）
- 音效预设、音频编码（LDAC / AAC / SBC 等，按设备能力给选项）
- 电量显示（左耳 / 右耳 / 充电仓，头戴只显示单值）
- 触摸手势设置（按机型给默认值，头戴没有长按行）
- 提示音等级、游戏模式、双设备连接、查找耳机
- 多设备管理：手动添加，逐个连接，不同机型头图与档位各自对应
- 外观自定义：卡片材质 / 圆角 / 间距

## 设计约束（有意为之）

- 不登录、不联网、不申请网络权限
- 不显示没读到的状态：未读到时显示横线或"读取中"，不用本地默认值冒充
- 头图只用产品图，不加任何投影阴影
- 系统返回键分层返回：子页 → 控制页 → 主页

## 电脑版（Windows）

`pc/` 下是桌面版，同样纯本地、只走 BLE：扫描 → 连接 → 读状态，支持 StarJoy Ultra 与 CAMBRIAN 的降噪、音效、编码、电量、固件。运行 `python pc/earhub_pc.py`，或用 `pc/build_exe.bat` / GitHub Actions 打包成单文件 exe。详见 [pc/README.md](pc/README.md)。

## 构建

需要 JDK 17 与 Android SDK（compileSdk 36）。

```bash
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleRelease
```

签名信息不放仓库。想打 release 包时，在项目根目录建 `keystore.properties`：

```properties
storeFile=your-release.jks
storePassword=****
keyAlias=your-alias
keyPassword=****
```

没有这个文件时会自动回退到 debug 签名，方便直接跑起来。

## 协议说明

命令帧与状态帧的细节参考了开源项目 [ZirconPods](https://github.com/Promise0102/ZirconPods) 的逆向记录（杰理 RoseLink 体系的 `setTouchKey`、`getInfo` 等），并结合本机抓包核对。协议常量在代码里做了轻度混淆，避免直接暴露明文命令表。

## 免责声明

本项目与任何耳机厂商无关，不是官方软件。所有协议均为本机蓝牙链路上的自有设备通信，仅供个人设备使用。刷写或下发命令存在风险，请自行判断。不同固件版本的行为可能不同。

## 许可

MIT

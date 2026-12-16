# 续航记录仪 · Battery Tracker

一个小米手机专用的充电与续航记录工具：插上电源就开始记，拔掉就出一份完整账单——这次充了多少毫安时、峰值功率多少、花了多久、电池温度怎么走。数据全部留在本机，没有账号、没有统计 SDK、没有联网上报。

面向小米手机（HyperOS / MIUI），实测机型小米 17 Pro Max。Jetpack Compose + Room 实现，单个 APK 约 17 MB。

## 功能

- **自动成账单**：插电即开始记录，每秒一个采样点（锁屏照采）；一次充电就是一个会话，起止电量、耗时、充入 mAh 一目了然。
- **功率与电流曲线**：峰值 / 最低 / 平均功率，双曲线可切换，时间轴按时长自适应。
- **多设备**：手机、手表各自独立建档，互不干扰历史。
- **容量标定**（仅本机手机）：电量计（`CHARGE_COUNTER`）反推满电容量与健康度，并与电流积分口径并排对账，用来判断本机电流读数是否系统性偏小。手表等没有电量计的设备不显示这张卡。
- **下次充电预测**：手机用实时电量算；手表等只能手动补录的设备，用「上次拔电电量 − 这段时间的耗电」回推此刻电量再推算，卡片上会标出回推值。
- **两套备份**：本地文件夹（SAF 授权，重启后仍有效）与局域网 FTP，随时导出 JSON。
- **读数自检**：一键抓取 `BatteryManager` 与 `/sys/class/power_supply` 的原始回报，用来排查某些机型功率恒为 0 的问题。
- **深色 / 浅色**：跟随系统，切换不闪屏、不卡顿。

## 系统要求

| 项目 | 要求 |
| --- | --- |
| 设备 | 小米手机（HyperOS / MIUI） |
| 系统版本 | 12（API 31）及以上 |
| 架构 | arm64-v8a / armeabi-v7a / x86_64（无 native 代码，纯 Kotlin） |
| 实测机型 | 小米 17 Pro Max |

## 安装

到 [Releases](../../releases) 下载最新的 `battery-tracker-vX.Y.apk` 直接安装。升级覆盖安装不会丢数据（Room 数据库在应用私有目录，卸载才会清空）。

首次打开建议做两件事：

1. 允许通知，并在系统设置里把本应用加入**电池优化白名单**——MIUI / HyperOS 会冻结后台前台服务，导致锁屏后采样断档。
2. 进「设置 → 读数自检」，确认功率、电流、温度三行都有正常数值（不是 0），再开始记录。

## 从源码构建

```bash
git clone https://github.com/a14250/battery-tracker.git
cd battery-tracker
```

在根目录新建 `local.properties`：

```properties
sdk.dir=/path/to/Android/sdk

# 可选：签名，不做 release 签名则只能出未签名包
RELEASE_STORE_FILE=keystore/your.jks
RELEASE_STORE_PASSWORD=******
RELEASE_KEY_ALIAS=******
RELEASE_KEY_PASSWORD=******
```

然后：

```bash
gradle assembleRelease      # 需要 JDK 17 + Gradle 8.5+
```

产物在 `app/build/outputs/apk/release/`。

> 仓库没有附带 Gradle Wrapper 二进制，用 Android Studio 直接打开工程，或本机装 Gradle 8.5+ 均可。
> 签名文件（`*.jks`）与 `local.properties` 已在 `.gitignore` 中排除，不会入库。

## 目录结构

```
app/src/main/java/com/battery/tracker/
├── MainActivity.kt              入口与导航
├── BatteryApp.kt                应用初始化
├── data/                        Room 实体、DAO、数据库
├── watcher/                     前台采样服务、开机自启
├── receiver/                    插拔电广播
├── ui/                          Compose 界面（首页、会话、设备、设置、图表）
├── util/                        读数归一化、会话管理、唤醒锁、自检、FTP 配置
└── backup/                      JSON 序列化、本地与 FTP 备份
```

## 权限说明

| 权限 | 用途 |
| --- | --- |
| `FOREGROUND_SERVICE` / `POST_NOTIFICATIONS` | 采样服务常驻，通知栏显示当前会话 |
| `RECEIVE_BOOT_COMPLETED` | 重启后恢复采样服务 |
| `WAKE_LOCK` | 保证采样间隔不被系统挂起 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 引导加入电池优化白名单 |
| `INTERNET` / `ACCESS_NETWORK_STATE` | 仅用于局域网 FTP 备份 |

## 隐私

应用不含任何统计、广告或崩溃上报 SDK。唯一可能的对外连接是你自己配置的 FTP 备份地址，且只在你手动点「开始备份」时发生。

## 已知限制

- MIUI / HyperOS 未加入白名单时，锁屏会冻结服务，表现为曲线断档（不补点、不编数）。
- 非小米机型不做适配承诺：部分手机（如真我 GT6）不回报 `CURRENT_NOW`，功率只能由电压 × 电流推算，缺一即不可得。
- 采样为每秒一拍、只记当时读数，不回头补采；极窄的功率尖峰仍可能落在两拍之间。
- 容量标定依赖系统提供的 `CHARGE_COUNTER`：机型不回报时为「不可标定」，界面直说，不拿百分比硬凑容量。百分比只到整数，单点反推误差约 ±0.5%。
- 1.27 之前记录的会话不含电量计读数，无法事后补算，交叉验证从 1.28 之后的新会话开始累积。
- 手表、平板等设备的「预计下次充电」是推算值：以最近一次拔电电量与时间为锚点，按平均耗电速率回推当前电量，锚点越旧误差越大；界面会同时写出估算电量，不让它看起来像实测。

## 更新日志

见 [CHANGELOG.md](CHANGELOG.md)。

## 许可

本项目代码以 [MIT](LICENSE) 协议开源。使用的第三方库遵循各自协议：AndroidX / Jetpack Compose（Apache-2.0）、Room（Apache-2.0）、Apache Commons Net（Apache-2.0）。

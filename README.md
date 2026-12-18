# 续航记录仪 · Battery Tracker

一个小米手机专用的充电与续航记录工具：插上电源就开始记，拔掉就出一份完整账单——这次充了多少毫安时、峰值功率多少、花了多久、电池温度怎么走。数据全部留在本机，没有账号、没有统计 SDK、没有联网上报。

面向小米手机（HyperOS / MIUI），实测机型小米 17 Pro Max 与小米 S1 Pro。Jetpack Compose + Room 实现，单个 APK 约 17 MB。

<img src="docs/screenshots/home.png" width="320" alt="续航记录仪 v1.29 首页">

*<sub>v1.29 首页：上方是本机续航概览（平均耗电速率 / 预计可用 / 预计下次充电），下方每台设备一张卡；手表这类没有实时读数的设备，会在预计充电时间后标出回推电量。</sub>*

## 功能

- **自动成账单**：插电即开始记录，每秒一个采样点（锁屏照采）；一次充电就是一个会话，起止电量、耗时、充入 mAh、峰值与平均功率一目了然。
- **三条曲线**：功率、电流、温度分 Tab 切换，时间轴按采样间隔自适应；相邻两点间隔超过 8 秒视为采样中断，曲线在此断开，不补点也不编数。
- **续航概览**：按近期使用记录算平均耗电速率（%/h）、满电预计可用时长、预计下次充电时间，首页一眼看完。
- **本机耗电统计**（仅本机手机）：设备详情页在「充电统计 / 耗电统计」之间切换。耗电统计给出今日 00:00 至现在的充放电曲线（蓝线耗电、绿线充电、0–100% 网格），以及今天已使用时长、亮屏使用时间、单日耗电 %、充电次数；拔电或结束充电后自动静默记录，每段记录包含平均/峰值放电功率、耗电 mAh、电量变化与亮屏时长。
- **多设备**：手机、手表各自独立建档，历史互不干扰；没有实时读数的设备可手动补录充电记录。
- **充电统计**：每次充电的起止电量、耗时、峰值 / 平均功率与充入 mAh；充入 mAh 与耗电 mAh 都按容量标定口径折算。
- **容量标定**（仅本机手机）：电量计（`CHARGE_COUNTER`）反推满电容量与健康度，并与电流积分口径并排对账，用来判断本机电流读数是否系统性偏小。手表等没有电量计的设备不显示这张卡。
- **下次充电预测**：手机用实时电量算；手表等只能手动补录的设备，用「上次拔电电量 − 这段时间的耗电」回推此刻电量再推算，卡片上会标出回推值。
- **两套备份**：本地文件夹（SAF 授权，重启后仍有效）与局域网 FTP，导出 JSON，可从备份列表直接恢复。
- **读数自检**：一键抓取 `BatteryManager` 与 `/sys/class/power_supply` 的原始回报，用来排查某些机型功率恒为 0 的问题。
- **深色 / 浅色**：跟随系统，切换不闪屏、不卡顿。

## 系统要求

| 项目 | 要求 |
| --- | --- |
| 设备 | 小米手机（HyperOS / MIUI） |
| 系统版本 | 12（API 31）及以上 |
| 架构 | arm64-v8a / armeabi-v7a / x86_64（无 native 代码，纯 Kotlin） |
| 实测机型 | 小米 17 Pro Max（2509FPN0BC，Android 17）、小米 S1 Pro（手表，手动补录） |
| 当前版本 | 1.36（versionCode 45） |

## 安装

到 [Releases](../../releases) 下载最新的 `battery-tracker-vX.Y.apk` 直接安装。升级覆盖安装不会丢数据（Room 数据库在应用私有目录，卸载才会清空）。

首次打开建议做两件事：

1. 允许通知，并在系统设置里把本应用加入**电池优化白名单**——MIUI / HyperOS 会冻结后台前台服务，导致锁屏后采样断档。
2. 进「设置 → 读数自检」，确认功率、电流、温度三行都有正常数值（不是 0），且「屏幕与解锁状态」可识别，再开始记录。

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
├── receiver/                    插拔电广播、服务复活
├── ui/                          Compose 界面（首页、会话、设备、补录、设置、图表、玻璃样式）
├── util/                        读数归一化、会话管理、容量标定、读数自检、唤醒锁、FTP 配置
└── backup/                      JSON 序列化、本地与 FTP 备份
```

## 权限说明

| 权限 | 用途 |
| --- | --- |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 采样服务常驻，通知栏显示当前会话 |
| `POST_NOTIFICATIONS` | 前台服务通知可见 |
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
- 耗电统计只属于本机手机：每 10 秒采一个点、不持唤醒锁，跟随系统休眠；熄屏深度休眠时采样会有间隔，曲线按断档断开，不插值补点。采样点保留最近 14 天，记录汇总值长期保留。
- 亮屏使用时间依赖系统 `PowerManager.isInteractive` + `KeyguardManager`，只有「亮屏且已解锁」才计入；能否识别可在「设置 → 读数自检 → 屏幕与解锁状态」确认。

## 更新日志

见 [CHANGELOG.md](CHANGELOG.md)。

## 许可

本项目代码以 [MIT](LICENSE) 协议开源。使用的第三方库遵循各自协议：AndroidX / Jetpack Compose（Apache-2.0）、Room（Apache-2.0）、Apache Commons Net（Apache-2.0）。

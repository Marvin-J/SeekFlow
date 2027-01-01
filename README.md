<p align="center">
  <img src="docs/hero.svg" width="420" alt="SeekFlow"/>
</p>

<p align="center">
  <strong>DeepSeek API 余额、消耗与用量分析</strong>
</p>

<p align="center">
  余额监控 · 按 API Key / 按项目用量 · 自然周期趋势 · 月度预算 · 桌面小组件
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android%208.0+-3DDC84?style=flat-square&logo=android" alt="Platform"/>
  <img src="https://img.shields.io/badge/Kotlin-2.0-7F52FF?style=flat-square&logo=kotlin" alt="Kotlin"/>
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose" alt="Compose"/>
  <img src="https://img.shields.io/badge/License-MIT-00B8D9?style=flat-square" alt="License"/>
  <img src="https://img.shields.io/badge/Version-2.7.0-blue?style=flat-square" alt="Version"/>
</p>

---

> **关于本项目**
>
> 这是一个 fork 自 [DavidBlon/SeekFlow](https://github.com/DavidBlon/SeekFlow) 的二次开发版本。
> 原版（2.0 系列）只做「余额 + 最近 7 天 Token」这一件事；本分支围绕「钱到底花在哪个 Key、哪个项目上」做了完整重建：
> 接入 DeepSeek 官方导出接口、增加分析页、重做概览与小组件、把打开即加载改成缓存优先的静默刷新。
>
> 当前版本：**2.7.0（versionCode 36）**

## 2.7.0 与原版 2.0 的差异

| 维度 | 原版 2.0 | 本版本 2.7.0 |
|:---|:---|:---|
| **数据维度** | 余额 + 按模型（V4 Flash / V4 Pro）Token | 余额 + **按日 / 按 API Key / 按项目** 三个维度，金额、Token、请求次数齐全 |
| **历史深度** | 只有近 7 天 | 自动同步近 **12 个月**，可查「全部历史」 |
| **分析页** | 30 天折线 + 模型占比环图 | **余额预估**（还能用几天 / 用完日期）、金额·请求次数双指标、**本周 / 上周 / 本月 / 上月 / 本年 / 全部** 六种自然周期、按 API Key 排行、按项目排行、最近告警（含说明弹窗）、**按月预算执行记录** |
| **图表标注** | 无 / 稀疏 | 短周期（本周、上周）**逐点标注**，长周期自动标出峰值、局部凸起和明显偏高的点 |
| **月度预算** | 无 | 预算进度条 + **双百分比**：已用 vs 本月已过时间，花超了变红、进度健康显示绿色；已用金额与近 12 个月趋势共用同一数据源 |
| **概览页** | 7 天 Token 柱图 | **近 14 天金额柱图**（每根柱子标当日人民币 + 周几）、当日 / 本周 / 本月三栏消耗、**近 12 个月趋势** |
| **金额口径** | 无（只有 Token） | 历史每日金额以官方 `/usage/export` 为准，当天金额用官方累计总消费 `total_costs` 求差，规避接口按 UTC 分桶导致的「差一天」 |
| **按 Key / 项目数据** | 不支持 | 用 User Token 直调官方 `/usage/export` 自动同步 zip 并解析 `amount*.csv`；也可手动导入官方 CSV |
| **小组件** | 3 种尺寸 | **6 种**：新增 1×1（正方形、纯余额）、2×1（余额 + 今日）、2×2（余额 + 今日 + 本月） |
| **打开体验** | 先显示加载页再出数据 | **缓存 / 本地库优先渲染**，后台静默刷新，只有手动刷新才显示动画 |
| **页面切换** | 左右滑动切页 | 底部按钮 + 左右滑动均可切页，两者状态实时同步 |
| **聊天功能** | 有 | **已移除**（专注监控，不再打包对话相关代码） |
| **数据库** | — | Room **v6**，含按 Key / 项目的 `key_usage` 表与 5 条迁移，兼容老版本升级 |

### 原版 2.0 界面（对比参考）

<p align="center">
  <img src="docs/概览页.jpg" width="30%" alt="2.0 概览页"/>
  <img src="docs/分析页.jpg" width="30%" alt="2.0 分析页"/>
  <img src="docs/设置页.jpg" width="30%" alt="2.0 设置页"/>
</p>

<p align="center">
  <sub>2.0：概览页是 V4 Flash / V4 Pro 两张模型卡 + 7 天 Token 柱图；分析页只有 30 天折线和模型占比；设置页只有 API Key、User Token、阈值三项。</sub>
</p>

2.7.0 的变化：

- 概览页把模型卡换成了统一的余额卡 + 当日 / 本周 / 本月消耗，柱图改为**金额**并铺满宽度（不需要左右拖动），下方新增本月预算与近 12 个月趋势。
- 分析页去掉模型占比，换成**按 API Key、按项目**的真实花费排行，趋势支持 6 种自然周期并标注关键数值。
- 设置页新增月度预算、自动同步 Key 用量、导入官方 CSV，并保留原有的阈值提醒；页面底部显示当前版本号。

### 2.7.0 界面（实机截图）

<p align="center">
  <img src="docs/overview-2.5.jpg" width="46%" alt="概览页"/>
  <img src="docs/analytics-month-2.5.jpg" width="46%" alt="分析页 · 按月查看"/>
</p>

<p align="center">
  <sub>
    <b>左 · 概览页</b>：一屏看全 —— 余额、当日 / 本周 / 本月消耗、近 14 天金额趋势（每根柱子标当日金额 + 周几）、本月预算双百分比、近 12 个月趋势。<br/>
    <b>右 · 分周 / 分月看</b>：分析页可在 <b>本周 / 上周 / 本月 / 上月 / 本年 / 全部</b> 六个自然周期之间切换，按月看整个月的花销走势，关键节点直接标金额。
  </sub>
</p>

<p align="center">
  <img src="docs/analytics-week-2.5.jpg" width="46%" alt="分析页 · 按 API Key 与按项目"/>
  <img src="docs/settings-2.5.jpg" width="46%" alt="设置页 · CSV 与自动同步"/>
</p>

<p align="center">
  <sub>
    <b>左 · 分 API Key / 分项目看</b>：每个 API Key、每个项目分别列出金额、请求次数与 Token 量；配合本周视图逐点标注，能直接看出哪个 Key、哪个项目在花钱。<br/>
    <b>右 · 导出 / 导入 / 自动同步</b>：本地历史可<b>导出 CSV</b> 备份或自行分析，也可<b>导入官方 CSV</b> 补齐数据，还可以一键<b>自动同步 Key 用量</b>（User Token 直连官方导出接口，近 12 个月）。
  </sub>
</p>

## 新增功能详解

### 1. 按 API Key / 按项目的用量

DeepSeek 平台的 `/api/v0/usage/amount`、`/usage/cost` **不支持按 API Key 过滤**（参数不同但返回一致），因此分 Key 数据只能走官方导出接口：

- 用 User Token 调用 `/api/v0/usage/export?start=&end=&tz=`，拿到 zip；
- 解析 zip 中的 `amount*.csv`（列包含 `api_key_name`、`project_name`、`type`、`price`、`amount`），按 `type` 累加命中/未命中缓存、输入、输出 Token 与请求次数，金额按 `price × amount` 计算；
- 按「日期 + Key + 模型 + 项目」写入 Room，重复同步会覆盖同一天同一组合，不会重复计数；
- 自动同步对 12 个月分段拉取，6 小时内最多触发一次；也可在设置里手动点「自动同步 Key 用量」，或用「导入用量 CSV」兜底。

### 金额口径为什么这么算

- `/usage/cost` 的**逐日分桶按 UTC 零点切**（北京时间 0–8 点的花费会被算进前一天），所以历史每日金额一律改用官方导出 `amount*.csv` 的 `price × amount`（导出按本地日期，验证过与官网一致）；
- 官方导出不含「当天」，因此当天金额用 `get_user_summary` 的**累计总消费 `total_costs`** 求差：`今天 = 当前累计 − 今天零点前累计`，基准取「导出历史合计」与「昨天最后一次刷新快照」中较大者；
- 每日**请求次数**同样以导出数据为准，避免错位一天；
- 概览、分析、预算执行、小组件全部走这套统一口径，任一页面刷新后其余页面同步更新。

### 2. 分析页

- **余额预估**：按近 14 天日均消耗推算还能用多少天、具体用完日期。
- **消耗金额 / 请求次数**切换：同一套图表两种口径。
- **六个自然周期**：本周（周一至今）、上周（完整自然周）、本月、上月、本年、全部。
- **趋势标注**：本周/上周每个点都标数值；更长的区间自动标注峰值、局部凸起和达到峰值 60% 以上的点，密集时上下错开。
- **按 API Key / 按项目**：显示花费、请求次数、Token 量以及所属项目（项目名来自官方 `project_name`）。
- **最近告警**：本地记录余额低于阈值时的提醒历史（时间 / 余额 / 阈值），标题旁的 i 图标可查看说明；同一阈值 24 小时内只记一条。
- **预算执行**：从安装当月开始，按月列出「实际消耗 / 当月预算」与完成百分比（超支红色、未超支绿色）；某月没单独设置预算则沿用上月，最新月份排在最前。

### 3. 概览页

- 近 14 天**金额**柱状图：每根柱子顶部标当日人民币（0 不显示），横轴带日与周几，今日高亮。
- **本月预算**：已用百分比与「本月已过」百分比并排，花得比时间进度快就变红，否则绿色；已用金额直接取近 12 个月趋势里本月的数据，两处永远一致，静默刷新后即同步。
- **近 12 个月趋势**：滚动显示最近 12 个月（含本月）花费柱图，跨年后不会整块归零；缺失月份自动补齐。

### 4. 桌面小组件

| 组件 | 内容 |
|:---|:---|
| SeekFlow 1×1 | 正方形，只显示余额 |
| SeekFlow 2×1 余额+今日 | 余额 + 今日消耗 |
| SeekFlow 2×2 余额+消耗 | DeepSeek 标识、余额、今日消耗、本月消耗 |
| SeekFlow 紧凑 / 经典 / 宽版 | 原版三尺寸保留 |

刷新机制：加组件、打开 App、App 内刷新时立即重绘；平时由 WorkManager 每 15 分钟后台刷新一次（受系统省电策略影响可能更慢，桌面组件无法做到秒级实时）。

### 5. 打开即用（静默刷新）

- 启动时先用本地数据库和上次缓存渲染余额、趋势、按 Key / 项目排行，**不会先弹加载页**；
- 随后在后台静默拉取最新数据并替换，若数据没变化用户几乎无感；
- 只有下拉或点右上角刷新时才显示刷新动画，并带并发保护避免重复请求。

## 架构

```
MVVM + Clean Architecture

┌─────────────────────────────────────────────┐
│                   UI Layer                   │
│  Compose Screens ← ViewModel ← StateFlow     │
│  DataRefreshBus（同步/导入后跨页刷新）        │
├─────────────────────────────────────────────┤
│               Domain Layer                   │
│  UsageRepository（聚合 + 导出同步 + 回补）    │
├─────────────────────────────────────────────┤
│                Data Layer                    │
│  DeepSeekApi · PlatformApi · Room · DataStore│
│  OfficialCsvImporter · WidgetDataCache       │
└─────────────────────────────────────────────┘
```

## 项目结构

```
app/src/main/java/com/deepseek/balance/
├── MainActivity.kt                  # 入口
├── DeepSeekApp.kt                   # Application (Hilt + WorkManager)
├── data/
│   ├── api/                         # Retrofit 接口 & 数据模型
│   │   ├── DeepSeekApi.kt           #   官方 API（余额）
│   │   └── PlatformApi.kt           #   平台 API（用量 / 导出）
│   ├── db/                          # Room v6：daily_usage + key_usage
│   ├── repository/                  # UsageRepository（含 export 同步）
│   └── worker/                      # 主数据 / 小组件刷新 Worker
├── di/                              # Hilt 依赖注入
├── ui/
│   ├── screens/                     # 概览 / 分析 / 设置
│   ├── components/                  # 余额卡、柱图、折线图、预算卡等（纯 Canvas 自绘）
│   ├── theme/                       # Material 3 主题
│   └── widget/                      # 6 种桌面小组件 + 数据缓存
└── util/                            # CSV 解析、通知、告警、刷新总线
```

## 技术栈

| 层级 | 技术 |
|:---|:---|
| UI | Jetpack Compose + Material 3（图表为 Canvas 自绘，无第三方图表库） |
| 架构 | MVVM + Hilt |
| 网络 | Retrofit + OkHttp |
| 存储 | Room（v6）+ DataStore |
| 后台 | WorkManager |
| 小组件 | AppWidget / RemoteViews |
| 语言 | Kotlin 2.0 / JDK 17 |

## 快速开始

### 环境要求

- Android Studio Ladybug+
- JDK 17
- Android SDK 35（minSdk 26）

### 构建

```bash
git clone <你的仓库地址>
cd SeekFlow
./gradlew assembleDebug
```

### 配置

首次启动后进入设置页：

| 凭证 | 获取方式 | 用途 |
|:---|:---|:---|
| **API Key** | [platform.deepseek.com/api_keys](https://platform.deepseek.com/api_keys) | 查询余额 |
| **User Token** | 浏览器 Console 执行 `localStorage.getItem('userToken')` | 查询用量、同步按 Key / 项目数据 |

> 只填 API Key 也能用余额与预算功能；填入 User Token 后解锁按日 / 按 Key / 按项目的完整统计。

## 数据来源

| 数据 | 接口 |
|:---|:---|
| 账户余额 | `GET /user/balance`（DeepSeek API） |
| 用户概览 | `GET /api/v0/users/get_user_summary`（Platform API） |
| 用量统计 | `GET /api/v0/usage/amount` + `GET /api/v0/usage/cost` |
| 按 Key / 项目用量 | `GET /api/v0/usage/export`（zip 内 `amount*.csv`） |
| 本地缓存 | Room（按日 / 按 Key + 项目聚合） |

> 平台接口均为 DeepSeek 网页端内部接口，可能随官方调整而变化；本项目只在本机保存凭证与数据，不上传任何信息。

## 版本记录

| 版本 | 主要变化 |
|:---|:---|
| 2.7.0 | 当天金额改由官方导出「今天」的行与「累计总消费 − 导出历史合计」取大值确定，修正一直比官网偏少的问题；导出同步跨天自动重跑，保证基准（历史合计）始终最新；概览 / 分析页在前台时每 60 秒静默刷新 |
| 2.6.9 | 清理历史月份被接口 UTC 分桶污染的「幽灵金额」（缺少导出记录的日期按 0 处理）；当天基准不再缓存 |
| 2.6.7 | 修复 `UserSummary.monthly_costs` 不存在导致的解析 NPE；当天金额改用官方累计总消费 `total_costs` 求差；每日请求次数改用导出数据；趋势改为近 12 个月滚动 |
| 2.6.6 | 历史每日金额改以官方导出为准（修复接口 UTC 分桶导致「差一天」） |
| 2.6.5 | 近 12 个月滚动窗口（修复跨年后趋势归零）；当天余额兜底窗口放宽到 12 小时 |
| 2.6.4 | 清理残留的余额差额行；补记只补未结算差额 |
| 2.6.3 | 版本号更新（界面无变化） |
| 2.6.2 | 告警同阈值 24 小时去重；最近告警加说明弹窗；新增按月「预算执行」面板；阈值说明去掉留空提示 |
| 2.6.1 | 设置页底部显示版本号（读取安装包实时版本） |
| 2.6.0 | 本月预算「已用」直接取全年趋势本月数据，口径统一；月份统计改按日期汇总，兼容旧数据，不再需要手动刷新 |
| 2.5.8 | 恢复左右滑动切页，与底部按钮状态同步 |
| 2.5.7 | 余额预估日均消耗改为近 14 天、与趋势图同口径（修复与手算不一致） |
| 2.5.6 | 余额卡新增「本周消耗」，当日 / 本周 / 本月同排展示 |
| 2.5.5 | 全年趋势加高；本周 / 上周逐点标注 |
| 2.5.4 | 打开时缓存优先、静默刷新；短周期逐点标注；整体留白优化 |
| 2.5.3 | 分析页改为本周 / 上周 / 本月 / 上月 / 本年 / 全部；小组件重做 |
| 2.5.2 | 消耗趋势改人民币并逐柱标注；预算双百分比配色；修复小组件加载失败 |
| 2.5.1 | 概览一屏展示；取消左右滑动切页；同步后自动刷新分析页 |
| 2.5.0 | 新增按 API Key / 项目、官方导出自动同步、全年趋势、月度预算 |

## License

```
MIT License

Copyright (c) 2025 DavidBlon
```

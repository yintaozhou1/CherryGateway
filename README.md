# 樱桃网关（Cherry Gateway）

原生 Android 本地 AI 网关，把 WorkBuddy、商汤小浣熊、Trae CN / Global 的上游账号聚合为统一的 OpenAI / Anthropic 兼容接口，仅在本机回环地址提供服务。

项目基于 [KernelSU-Style-UI-Kit](https://github.com/chenaizhang/KernelSU-Style-UI-Kit) 克隆改造（保留 Miuix / Material 双风格界面），遵循 GPL-3.0。

- 包名：`com.magpie.yingtao`
- 应用名：樱桃网关
- 最低系统：Android 13（API 33），目标 API 37
- ABI：仅 `arm64-v8a`
- 签名：仅 APK Signature Scheme v3，ZIP 16 KB 对齐
- 本仓库：https://github.com/yintaozhou1/CherryGateway
- 最新版本：[v1.0.5（versionCode 6）](https://github.com/yintaozhou1/CherryGateway/releases/tag/v1.0.5)，安装包见 [Releases](https://github.com/yintaozhou1/CherryGateway/releases)

## 功能概览

### 上游插件

| 插件 ID | 名称 | 登录方式 | 模型目录 | 额度 / 签到 |
| --- | --- | --- | --- | --- |
| `workbuddy` | WorkBuddy（中国版） | 网页授权（state 轮询）、API Key、凭证 JSON | `/v3/config` 实时目录 | 积分摘要（Credits / Extra / Total / Prepaid）、每日签到 |
| `workbuddy-ai` | WorkBuddy AI（国际版） | 同上 | 同上 | 同上 |
| `raccoon` | 商汤小浣熊 | 网页授权（环回回调）、凭证粘贴 | 小浣熊模型列表 | 每日积分池、积分余额、签到回执 |
| `trae-cn` | Trae CN | 网页授权（环回回调） | 主目录 + CN IDE 目录合并、套餐过滤 | 个人额度包 / 企业席位额度、每日签到 |
| `trae-global` | Trae Global | 网页授权（环回回调） | 国际版目录 | 美元额度 |

- 登录：网页授权一律调起系统默认浏览器（`ACTION_VIEW`，失败回退 Chrome Custom Tabs，再失败复制登录链接），应用内不再渲染登录页；授权完成由本地环回服务器（`127.0.0.1` 随机端口）或上游 state 轮询自动接续，Trae / 小浣熊 也支持粘贴回调链接兜底。
- 凭证：WorkBuddy 支持 `{auth, account}`、`accessToken/refreshToken` 蛇形与驼峰、数组与嵌套对象递归提取，拒绝 `$wbEncrypted`，按站点域名拒绝跨站导入；保存前向上游校验 API Key；refresh token 自动轮换。
- 模型：按插件分组展示与折叠，解析倍率、折扣、活动折扣与低峰时段；聊天按实际 function/config/model 构造请求。
- 插件选项：网关页展开插件卡片后可见，默认开启、可单独关闭。WorkBuddy 的「隐去 DeepSeek Harness 的名字」移植自上游 `hide_dsh`：把 DeepSeek Harness 的名字从发给 WorkBuddy 的内容里去掉（开场白，以及说明它源码目录和 Web GUI 的那几行），路径、命令、工具与工具返回值保持原样。

### 额度与签到

- 网关页账号卡片显示套餐、余额、各额度窗口进度与重置时间，支持一键「刷新额度」；刷新失败保留上次结果。
- 签到支持 WorkBuddy（`checkin-activity-status` + `daily-checkin`，5xx/10000 重试，1001/1002/1003 业务码映射）、Trae CN（`checkin_credits/status` + `claim` 并回读确认）、小浣熊（查询每日积分领取状态与积分流水回执）；结果以状态 + 回执文本展示，防止重复领取。

### 多账号路由

网关页「多账号路由」卡片选择策略，语义与 [magpie](https://github.com/yetone/magpie) 一致：

| 策略 | 配置值 | 说明 |
| --- | --- | --- |
| 额度优先 | `""`（默认） | Smart：有余量按重置时间优先，其次使用率；低余量、近用尽依次后置 |
| 按顺序 | `order` | 固定顺序 |
| 用完再换 | `drain` | 停留当前账号直到耗尽，再按顺序下一个；额度恢复不抢回 |
| 到期前逐个用完 | `pace-drain` | 按 Pace 选一个并停留，耗尽或冷却时重选 |
| 轮流 | `rotate` | 每个请求轮换下一个账号 |
| 用量少的优先 | `usage` | 按已用百分比分档，未读数不当 0% |
| 到期前用完 | `pace` | 剩余百分点 ÷ 距重置小时，最大优先，90% 分带 |
| 按权重 | `weight` | 平滑加权轮询（`cur` 累加、选最大、减总权重） |
| 免费优先 | `free` | 免费/零倍率账号优先 |
| 速度优先 | `fast` | 估算耗时 `TTFT + 200×1000/TPS`，1.1 倍分带，未测候选每 5 次探测 |

- 被限流（429）时：**排到最后**（默认，对应 `sink`）或**保持原位**。排到最后记录沉底序号，与冷却（Rest）正交，冷却到期不自动清除沉底；`rotate`、`weight` 不做沉底。
- 冷却分档：限流 1 分钟起倍增封顶 30 分钟，普通失败封顶 10 分钟；冷却中的账号由 `restLast` 统一后置。
- 失败切换：401/403/429/5xx 切换下一账号，已向客户端输出流内容后不再切换；成功记录首字延迟、TPS 与按 1 小时半衰期衰减的 token 计数。

### 会话保持（Affinity）

| 模式 | 配置值 | 说明 |
| --- | --- | --- |
| 自动（当前选中） | `""` | 一轮之内保持；跨轮需缓存读写 ≥1024 且 5 分钟内温热；Rotate 下跨轮不粘 |
| 整个会话 | `session` | 轮内、跨轮均优先原回答者 |
| 一轮之内 | `turn` | 用户新一轮由基础路由决定 |
| 关闭 | `off` | 不粘 |
| 严格 | `strict` | 仅保留绑定账号，不因冷却/配额临界/普通失败换号 |

会话键优先取显式请求头（`x-opencode-session`、`x-session-affinity`、`x-session-id`、`session_id`、`session-id`、`x-claude-code-session-id`、`x-conversation-id`、`x-magpie-session` 等），无头时取首条用户消息 SHA-256 前 24 位；绑定保存期 30 天。

### 模型白名单

模型页「模型白名单」为全局开关，具体模型按插件独立管理：展开插件分组后可分别执行全选 / 反选 / 清空，仅影响该插件模型。网关 `/v1/models` 与聊天校验同步按 `provider/model` 过滤。

### 网关接口

本地监听 `127.0.0.1:7799`（可在设置修改端口），本地密钥默认关闭，可随机生成或自定义（长度 7 位）。

- `GET /v1/models`：列出可用模型（`provider/model`）
- `POST /v1/chat/completions`：OpenAI Chat Completions，支持流式 SSE 与非流式
- `POST /v1/messages`：Anthropic Messages 兼容（转换为内部 OpenAI 形状）
- 鉴权：`Authorization: Bearer <本地密钥>`（开启本地密钥时）

## 界面结构

五页导航：主页、网关、模型、日志、设置。

- 主页：网关状态、接入地址（`http://127.0.0.1:端口`）与复制、请求统计。
- 网关：多账号路由、会话保持、各插件账号卡片（额度、签到、退出、登录方式）。
- 模型：已登录账号概览、模型白名单、按插件分组的模型列表与倍率。
- 日志：调用记录、首字延迟、TPS、token 与缓存命中率。
- 设置：端口、本地密钥、日志保留、悬浮窗、开机自启、外观（Miuix / Material、深浅色、动态取色）。

## 构建

需要 JDK 21、Android SDK Platform 37、Build Tools 37.0.0。

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

产物：`app/build/outputs/apk/release/CherryGateway_v<versionName>_<versionCode>-release.apk`

签名文件、别名与口令全部通过本地 Gradle 属性或环境变量传入，不写入仓库：`KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`。签名配置默认启用 v3、关闭 v1/v2/v4，打包 16 KB 对齐；`key.p12`、`*.p12`、`*.jks` 与 `*.apk` 已在 `.gitignore` 中忽略。

版本号在根 `build.gradle.kts` 的 `managerVersionCode` / `managerVersionName` 中维护。

## 目录结构

```text
app/src/main/java/com/magpie/yingtao/
├── core/
│   ├── net/            HTTP 客户端、环回回调服务器
│   ├── plugin/         上游插件接口与实现（WorkBuddy / Raccoon / Trae）
│   ├── gateway/        本地网关服务、多账号路由引擎
│   ├── store/          账号、设置、日志持久化
│   ├── service/        前台服务、登录等待、开机广播
│   └── float/          悬浮窗
└── ui/
    ├── screen/         主页、网关、模型、日志、设置、关于等页面
    ├── viewmodel/      GatewayViewModel、ModelViewModel 等
    ├── component/      统一风格组件（Miuix / Material）
    └── navigation3/    页面导航
```

## 协议与实现依据

上游协议依据插件源码与规格文档实现（WorkBuddy / Raccoon / Trae 的额度、签到、模型目录、聊天请求与 SSE 解析），路由、限流沉底、冷却与会话保持语义依据 magpie 源码（`internal/routes/strategies.go`、`internal/gateway/affinity.go`、`sink.go`、`fallback.go`）。

## 许可

GPL-3.0，详见 [LICENSE](LICENSE)。

# Super Log

> 以日历为中心的个人训练日志 · 本机优先 · 无需账号

Super Log 是一款原生 Android 健身记录应用：打开即见日历，在日期上安排训练，进入训练页逐组记录重量与次数，休息时用可拖动的悬浮球倒计时。数据只存在手机本地，可选接入任意 OpenAI 兼容模型作为「训练助手」，并用语音输入与它对话。

项目源码包名仍为 `com.xinghai.starlog`，应用对外名称为 **Super Log**（早期文档和截图中出现过 Star Log 的叫法，指同一应用）。

![日历、训练与我的](docs/screenshots/v1.4/overview.png)

## 功能

| 模块 | 说明 |
| --- | --- |
| 日历 | 月历首页，点击日期弹出当日操作；一天可安排多场训练，计划与实际记录共用一张卡片状态 |
| 计划 | 一次性日期计划：名称、动作、组数、重量、次数或秒数、组间休息、备注；可暂存未来日期 |
| 训练 | 实时计时与暂停，逐组勾选完成，展开/折叠动作卡片，替换、排序、删除动作与组，记录备注 |
| 休息倒计时 | 动作级组间休息，支持暂停/继续、+15 秒、跳过；App 内跨页悬浮球，无需系统权限 |
| 桌面悬浮球 | 用户主动授权后以原生前台服务显示，可在桌面上暂停、延长、跳过并返回训练；App 可见时自动隐藏 |
| 动作库 | 搜索、肌群与器械筛选、自定义动作、肌群定位图；支持 JSON 批量导入，默认不内置动作 |
| 备份 | 完整 JSON 导出/导入（兼容 v1/v2/v3），导入前全量校验、原子替换，格式错误不改动本机数据 |
| AI 排计划 | 用对话说明目标、时间和器械，助手会读取当前计划、近期完成情况和长期记忆，直接创建或调整日历计划，支持一次安排多天 |
| 训练助手 | 任意 OpenAI 兼容端点（默认 DeepSeek），可获取模型列表，支持图片/PDF 附件；通过工具查询与编辑本机训练数据和动作库 |
| 长期记忆 | 跨模型、跨话题的本机记忆，可手动增删；训练助手可写入、修订、检索 |
| 语音输入 | 可选配置讯飞语音听写，长按说话，识别结果发送给训练助手 |

<p align="center">
  <img src="docs/screenshots/v1.4/workout-start.jpg" width="250" alt="开始训练" />
  <img src="docs/screenshots/v1.4/workout.jpg" width="250" alt="训练中与 App 内休息球" />
  <img src="docs/screenshots/v1.4/rest-dialog.jpg" width="250" alt="组间休息弹窗" />
</p>

休息倒计时支持 App 内跨页悬浮球：拖动吸边，点开即可暂停、加时或跳过；授权后还可以在桌面显示原生控制面板。

## AI 辅助制定计划

在「训练助手」里用自然语言说明目标、每周可训练的时间、器械条件和当前进度，助手会：

1. 查询当前日期计划、最近几次实际训练与跨模型长期记忆；
2. 按需补充或整理动作库（可批量创建、更新动作及其肌群/器械分类）；
3. 直接创建、修改或删除日历上的训练计划，也可以一次生成整周安排。

例如：

- 「下周三练，胸背腿各一天，每次 45 分钟，家里只有哑铃和弹力带」
- 「把本周剩下的训练改成全身，强度降一点」
- 「按我上个月的卧推进度，排一个四周的周期」

<p align="center">
  <img src="docs/screenshots/v1.4/assistant-plan.jpg" width="300" alt="训练助手根据一句话生成了当天的练背计划" />
</p>

助手的写操作会立即写入本机，不弹二次确认；结果不满意可以直接让它改，或到日历里手动编辑。使用前需要在模型设置中填入自己的 API Key。

## 技术栈

- Kotlin 2.2 + Jetpack Compose（Material 3）
- Room 2.8（FTS4 会话检索）与手写迁移，schema 纳入版本管理
- Kotlin Coroutines / Flow，ViewModel + 单向状态流
- OkHttp 直连用户配置的模型服务，不经过任何自建中转
- Gradle 9.6、AGP 9.4、JDK 25 toolchain，`minSdk 34` / `targetSdk 37`

## 构建

环境要求：

- Android Studio（支持 AGP 9.4）与 Android SDK 37
- JDK 25；Gradle 会按 `gradle/gradle-daemon-jvm.properties` 自动获取匹配的 toolchain

```bash
git clone https://github.com/<your-account>/SuperLog.git
cd SuperLog

# 指向本机 SDK（该文件已被 .gitignore 忽略）
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

# Debug 构建
./gradlew :app:assembleDebug
# Windows: gradlew.bat :app:assembleDebug
```

产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

### 签名 Release

Release 签名材料不进入仓库。需要时在本地创建：

- `.signing/superlog-release.jks`，key alias 为 `superlog-release`
- `.signing/password.txt` 保存 keystore/key 密码，或设置环境变量 `SUPERLOG_RELEASE_KEY_PASSWORD`

两者任一缺失时会跳过签名，仅产出未签名包。`.signing/`、`*.jks`、`*.keystore` 均已加入 `.gitignore`。

## 配置训练助手

应用本身不内置任何 API Key，未配置时不会发起网络请求。任选一种方式：

1. **应用内配置（推荐）**：`我的 → 训练助手 → 右上角菜单 → 模型与语音设置`，填写 API 地址、模型 ID 与 API Key。密钥用 Android Keystore 生成的 AES-GCM 密钥加密后保存在本机。
2. **构建时注入**：在 `local.properties` 或环境变量中提供以下值，构建脚本会写入 `BuildConfig`，仍不会进入版本库：

```properties
DEEPSEEK_IFLYTEK_APP_ID=...
DEEPSEEK_IFLYTEK_API_KEY=...
DEEPSEEK_IFLYTEK_API_SECRET=...
```

语音输入还需要在讯飞开放平台创建「语音听写（流式版）」应用，并在同一设置页填写 AppID / APIKey / APISecret。

<p align="center">
  <img src="docs/screenshots/v1.4/model-settings.jpg" width="300" alt="模型与语音设置页" />
</p>

> 如果曾在公开环境泄露过 Key，请到对应平台作废并重新生成；`BuildConfig` 中的常量会随 APK 分发，构建时注入的密钥应视为公开信息。

## 权限说明

| 权限 | 用途 |
| --- | --- |
| `INTERNET` | 仅用于用户配置的模型服务与语音识别 |
| `RECORD_AUDIO` | 语音输入，仅长按说话时采集 |
| `POST_NOTIFICATIONS` | 休息结束提醒 |
| `SCHEDULE_EXACT_ALARM` | 准时休息提醒，未授权时退化为非精确提醒 |
| `SYSTEM_ALERT_WINDOW` | 桌面休息悬浮球，默认关闭，需用户主动开启并授权 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 在桌面持续显示休息倒计时 |
| `VIBRATE` | 休息结束振动 |

## 数据与隐私

- 训练记录、动作库、聊天记录与长期记忆保存在应用私有目录的 Room 数据库中。
- 没有账号体系、没有自建服务器、没有埋点统计或广告 SDK。
- 只有在使用训练助手或语音输入时才会联网，请求直接发往用户填写的服务地址；聊天文本、附件与语音会按所选服务商的隐私政策处理。
- JSON 备份为明文文件，由系统文件选择器保存到用户指定位置，请自行妥善保管。
- 卸载应用会删除本地数据库（除非启用了系统备份）。

## 测试

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest   # 需要已连接的设备或模拟器
```

单元测试覆盖备份编解码、日历状态机、休息计时、训练计算、动作导入与数字键盘；设备测试覆盖日历、动作选择、训练编辑、悬浮计时与 Room 迁移。历史各阶段的验证记录与截图见 [`docs/`](docs/DEVELOPMENT.md)。

## 项目结构

```text
app/src/main/java/com/xinghai/starlog/
├── MainActivity.kt          # 三个主入口、页面状态与权限编排
├── StarLogViewModel.kt      # 串行状态变更入口
├── data/                    # Room 数据库、仓库、备份与导入编解码、迁移
├── domain/                  # 日历/训练/休息计时状态机与模型
├── ai/                      # 模型网关、工具调用、长期记忆、语音输入
├── overlay/                 # 桌面悬浮球前台服务与窗口
├── notifications/           # 休息提醒与精确闹钟
└── ui/                      # Compose 界面：日历、训练、计划、动作库、助手、我的
app/schemas/                 # Room schema 快照（参与版本管理）
docs/                        # 设计说明、开发记录、验证日志与截图
scripts/                     # 图标生成、肌群路径导入脚本
```

更多设计取舍见 [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md)、[`docs/UI_DESIGN.md`](docs/UI_DESIGN.md) 与 [`app/src/main/java/com/xinghai/starlog/overlay/README.md`](app/src/main/java/com/xinghai/starlog/overlay/README.md)。

## 已知限制

- 没有云同步后端，`sync/PlanSyncGateway.kt` 仅为接口占位。
- 已完成的历史记录暂不支持编辑。
- 设备重启或系统强制停止后，悬浮球与休息提醒不会自动恢复。
- 厂商后台限制、息屏与精确闹钟策略在真机上的表现仍需逐机型验证。
- 训练助手依赖用户自备的模型服务，工具调用能力受所选模型限制。
- 未内置动作库内容，首次安装后由用户自行添加或通过 JSON/AI 导入。

## 贡献

欢迎 Issue 与 Pull Request。提交前请确保 `testDebugUnitTest` 与 `lintDebug` 通过，并避免提交任何密钥、签名文件或本机路径。

## 许可证

本项目以 [MIT License](LICENSE) 开源。第三方资源与许可见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)，包括：

- MuscleMap 人体肌群路径（MIT，© Melih Colpan）
- Nunito 字体（SIL Open Font License 1.1）

`docs/reference/` 下保存的是第三方应用的界面截图，仅用于本地设计参考，不属于本项目版权，已通过 `.gitignore` 排除在仓库之外。

---

Super Log 仅用于记录个人训练，不构成医疗或运动康复建议。

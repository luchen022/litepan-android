# literpan-android

115 网盘影视库 Android 客户端。独立 App，直连 115 Open API，不依赖 LitePan 服务端。

## 当前状态

**已通过 GitHub Actions 编译，debug APK 产出成功（22 MB）。**

| 项 | 结果 |
|---|---|
| 编译 | 成功（`assembleDebug`） |
| 产物 | `literpan-debug-apk` Artifact |
| 运行验证 | 未做（需真机安装测试） |
| 覆盖升级 | 已支持（固定签名库，配置 Secrets 后生效，见 [docs/SIGNING.md](docs/SIGNING.md)） |

## 构建（推荐用 GitHub Actions，本机不用装任何东西）

推送到 GitHub 后自动编译，产物是可安装的 debug APK。详细步骤见
[BUILD-WITH-ACTIONS.md](BUILD-WITH-ACTIONS.md)。

```bash
git remote add origin https://github.com/你的用户名/literpan-android.git
git push -u origin main
```

推送后自动发布到 **Releases** 页，直接下载 APK 安装：

**https://github.com/luchen022/litepan-android/releases/latest**

每次编译生成一个新 APK（文件名含构建号与提交 SHA），历史版本都保留在 Release 里。
签名固定（证书 SHA-256 `d4759ffa...601`），可直接覆盖升级。

也可以用 Android Studio 打开本目录直接跑，但需要本机装 JDK 17 与 Android SDK 35。

## 技术栈

| 项 | 选择 |
|---|---|
| 语言 | Kotlin |
| UI | Jetpack Compose + Material 3 |
| 数据库 | Room |
| 网络 | OkHttp + Moshi |
| 播放 | Media3 ExoPlayer |
| 图片 | Coil |
| 设置 | DataStore Preferences |
| 凭证 | EncryptedSharedPreferences |

> 说明：需求文档 2.6 节写的是 `BottomNavigationView + Fragment`，实际实现用 Compose 的
> `NavigationBar + NavHost`，两者是等价方案。Compose 版代码量更少、状态管理更直接。

## 目录结构

```
app/src/main/java/top/literpan/app/
├── LiterpanApp.kt              应用入口 + 依赖容器
├── MainActivity.kt             底部三 Tab 导航
├── data/
│   ├── local/                  Room 实体、DAO、数据库、凭证存储
│   ├── remote/                 115 API、OAuth、协议常量、错误类型
│   ├── settings/               DataStore 设置
│   ├── player/                 本地代理、播放控制
│   ├── AccountRepository.kt    账号 + 目录仓库
│   └── LibraryRepository.kt    影视库仓库
├── domain/                     NFO 解析、媒体格式工具
└── ui/
    ├── library/                影视库（海报墙、添加流程、元数据配置）
    ├── files/                  文件页（持久化目录数据）
    ├── settings/               设置页、OAuth 授权
    ├── player/                 播放页
    ├── common/                 倒计时确认框等通用组件
    └── theme/                  主题
docs/requirements.md            完整需求文档（先读这个）
```

## 关键实现说明

### 登录

走官方 OAuth 服务 `https://oauth.litepan.top`，三步：

1. `POST /api/oauth/start` → 拿 `session_id` 与 `oauth_url`
2. 浏览器打开 `oauth_url`，用户授权
3. 轮询 `GET /api/oauth/status/{session_id}` → `success` 后等 2 秒取 token

`redirect_uri` 固定在官方服务，浏览器不会跳回 App，所以必须靠轮询。实现在
`data/remote/OAuthClient.kt`、`ui/settings/OAuthLoginDialog.kt`。

Token 刷新由 App 自己调 `passportapi.115.com/open/refreshToken`，只需 `refresh_token`。

### 目录数据不是缓存

`dir_entries` / `dir_meta` 两张表存的是**持久化数据**，默认无限期有效：

- 首次进入目录才请求
- 再次进入直接读数据库，不发任何网络请求
- 只有用户点刷新按钮才强制请求
- 写操作后置 `dirty`，下次进入自动重拉
- **不参与任何自动清理**，「清除缓存」不影响它

见 `data/AccountRepository.kt` 的 `DirectoryRepository`。

### 播放必须走本地代理

115 直链 5 分钟过期且与 UA 绑定，直接交给 ExoPlayer 一定断流。
`data/player/LocalProxyServer.kt` 在 `127.0.0.1` 起一个代理：

- Range 透传给 ExoPlayer（拖进度）
- 上游 403/410 时重新取直链，最多 2 次
- 注入 UA / Referer / Accept-Encoding

### UA 必须一致

`SettingsStore.DEFAULT_UA` 是唯一的 UA 常量，取直链与代理转发共用。
用 ExoPlayer 默认 UA（`ExoPlayerLib/2.x`）会被 115 拒绝。

## 已实现

- [x] 底部三 Tab（影视库 / 文件 / 设置）
- [x] 115 OAuth 授权（start / status / confirm）
- [x] Token 刷新 + 错误码分类
- [x] 账号管理（列表、切换默认、删除、容量信息）
- [x] 影视库：多库、海报墙、选文件入库、选文件夹扫描
- [x] NFO 上传解析 + 手动填写生成 NFO
- [x] 海报单独上传
- [x] 文件页：持久化目录、刷新按钮、面包屑
- [x] 本地代理 + ExoPlayer 播放
- [x] 设置页 10 项 + 5 秒倒计时危险确认

## 未完成 / 已知限制

| 项 | 说明 |
|---|---|
| **未编译验证** | 本机无 JDK/SDK，首次编译可能有小问题需修 |
| 文件夹递归扫描 | ViewModel 里已留有入口，UI 未接「选文件夹」按钮 |
| 剧集选集列表 | 当前一个条目对应一个视频文件，未做剧集聚合 |
| 外部播放器 | 只传了 URL 与 headers extra，MX Player 的实际兼容性未测 |
| 播放进度续播 | 已存 DB，播放时未自动 seek |
| 上传 / 下载到本地 | 未实现（涉及 OSS 分片） |
| 日志导出 | 未实现 |
| 封面图 | 库封面字段已留，未接选择器 |

## 许可

本项目参考 [LitePan](https://github.com/Ponphil/LitePan) 的接口协议实现，
LitePan 采用 PolyForm Noncommercial License 1.0.0，**禁止商业用途**。

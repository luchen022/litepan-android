# 登录方案：安卓直连官方 OAuth 服务器

> 结论先行：安卓 App 直接调用 `https://oauth.litepan.top` 的三个接口完成 115 登录，不需要部署 LitePan，不需要自建任何服务端。
> 实测时间 2026-12-03，经 127.0.0.1:7890 代理访问。

---

## 一、直接回答两个问题

### 1.1 自己部署 LitePan 能不能登录 115

能。LitePan 实例的 `/api/oauth/start` 内部就是转发给 `https://oauth.litepan.top`（`internal/api/oauth.go:87-100`），最终用 LitePan 项目的 `client_id=100197577` 完成 115 授权。

但这不代表安卓需要部署 LitePan。

### 1.2 为什么安卓能直接实现

因为 `https://oauth.litepan.top` 是**公网服务**，任何客户端都能直接访问，不校验来源、不要求经过 LitePan 实例。

实测证据：

```bash
curl -X POST https://oauth.litepan.top/api/oauth/start \
  -H 'Content-Type: application/json' \
  -d '{"driver_type":"115网盘Open","server_use":true}'

# 返回 200
{"data":{"expires_in":600,
         "oauth_url":"https://passportapi.115.com/open/authorize?client_id=100197577&redirect_uri=https%3A%2F%2Foauth.litepan.top%2Fcallback-popup&response_type=code&state=<uuid>",
         "session_id":"<uuid>"},
 "success":true}

curl https://oauth.litepan.top/api/oauth/status/<session_id>
# 返回 200
{"data":{"error":null,"status":"pending","token_data":null},"success":true}

curl -X POST https://oauth.litepan.top/api/oauth/confirm-received/<session_id>
# 返回 200
{"data":{"message":"确认状态已更新"},"success":true}
```

三个接口全部可用。安卓 App 直接照调即可。

---

## 二、完整登录流程（安卓侧）

```
┌─────────────┐
│ 1. start    │ POST https://oauth.litepan.top/api/oauth/start
└──────┬──────┘ body: {"driver_type":"115网盘Open","server_use":true}
       │        ← session_id, oauth_url
       ▼
┌─────────────┐
│ 2. 授权     │ Chrome Custom Tabs 打开 oauth_url
└──────┬──────┘ 用户在 115 完成登录与授权
       │        115 把 code 回传给 oauth.litepan.top/callback-popup
       │        官方服务用 code 换 token，存内存缓存
       ▼
┌─────────────┐
│ 3. 轮询     │ GET https://oauth.litepan.top/api/oauth/status/{session_id}
└──────┬──────┘ pending → 继续；success → 取 token_data
       │        error → 失败；过期 → 重新发起
       ▼
┌─────────────┐
│ 4. 确认     │ POST .../confirm-received/{session_id}
└──────┬──────┘ 通知服务端令牌已被取走
       │
       ▼
┌─────────────┐
│ 5. 存储     │ token_data 里取 access_token、refresh_token，本地加密保存
└─────────────┘
```

### 2.1 各步骤细节

| 步骤 | 要点 |
|---|---|
| start | 响应外层有 `success` 字段，内容在 `data`。`expires_in: 600` 是会话有效期，不是 token 有效期 |
| 授权 | 用 Chrome Custom Tabs，不要用 WebView。授权页对 WebView 有环境检测风险 |
| 轮询 | 最多 30 次；前 3 次间隔 2 秒，第 4–10 次 3 秒，之后 4 秒；网络失败退避上限 10 秒 |
| 成功等待 | `status=success` 后**再等 2000 毫秒**再读 token_data，这是 115 特有的延迟 |
| 字段过滤 | 只取 `access_token`、`refresh_token`，其余丢弃 |
| 确认 | `confirm-received` 必须调用，失败可忽略但不能不调 |
| 存储 | EncryptedSharedPreferences 或 Keystore 派生密钥，禁止明文 |

轮询节奏与 2 秒等待的依据：`web/src/composables/useOAuthAuth.ts:85, 125, 132, 178-180`。

### 2.2 浏览器回不来是正常的

`redirect_uri` 固定为 `https://oauth.litepan.top/callback-popup`，且**不接受自定义 callback_url**（我传过 `literpan://oauth/callback`，服务端完全忽略）。

所以用户授权完成后会停在 LitePan 的网页上，**不会自动跳回 App**。正确做法：

- App 在后台持续轮询 `status`
- 拿到 `success` 后主动关闭 Custom Tabs，并提示用户“授权已完成”
- 不要设计 deeplink 回调，115 侧白名单不支持

---

## 三、安卓必须自己做的：Token 刷新

官方 OAuth 服务**只发 token，不负责续期**。这是安卓端唯一需要额外实现的部分。

### 3.1 刷新接口

```
POST https://passportapi.115.com/open/refreshToken
Content-Type: application/x-www-form-urlencoded

refresh_token=<你的 refresh_token>
```

实测用一个无效 token 调用，返回：

```json
{"state":0,"code":40140114,
 "message":"refresh_token 格式错误",
 "error":"refresh_token 格式错误","errno":40140114}
```

注意返回的是「格式错误」而非「缺少凭证」，说明**该接口只需要 `refresh_token`，不需要 client_secret 或其他密钥**。安卓客户端完全有能力独立完成刷新。

### 3.2 刷新策略

| 项 | 值 | 依据 |
|---|---|---|
| 访问令牌有效期 | 2 小时 | `drivers/115_Open/driver.go:47` |
| 提前刷新 | 到期前 15 分钟 | `drivers/115_Open/driver.go:48` |
| 成功响应 | `access_token` 必填，`refresh_token` 若有则轮换并保存 | `drivers/115_Open/auth.go:108-118` |
| 回写 | 新 token 立即落本地加密存储 | `drivers/115_Open/auth.go:119-126` |

### 3.3 刷新失败分类

| 错误码 | 判定 | 处理 |
|---|---|---|
| `40140115` | 致命 | 清除本地凭证，要求重新授权 |
| `40140116` | 致命 | 同上 |
| `40140119` | 致命 | 同上 |
| `40140120` | 致命 | 同上 |
| `40140117` | 可重试 | 延迟重试 |
| `40140121` | 可重试 | 延迟重试 |
| 网络超时 | 可重试 | 延迟重试 |

依据 `drivers/115_Open/auth.go:13-23`。

### 3.4 业务请求遇 401 的处理

LitePan 的做法：请求返回 `401` 或任何 `401xxx` 时，刷新一次 token 然后重试原请求（`drivers/115_Open/transport.go:69-85`）。安卓应照做，避免用户手动重新登录。

### 3.5 后台刷新

用 WorkManager 在到期前 15 分钟调度。注意：

- Android 省电策略会延迟任务，不能保证准点执行
- 兜底策略：任何一次业务请求前先检查本地 token 是否临近过期，过期则先刷新
- 刷新失败且判定为致命时，标记账号为“需重新授权”，不要静默失败

---

## 四、安卓不需要做的事

明确排除，避免实现时跑偏：

| 不需要 | 原因 |
|---|---|
| 部署 LitePan 实例 | 官方 OAuth 服务是公网服务，直接可调 |
| 自建 OAuth 回调服务 | `redirect_uri` 由 115 白名单固定，改不了也用不上 |
| 申请自己的 115 client_id | 复用 `100197577` 即可，LitePan 项目本身就是这么用的 |
| 实现账号密码登录 | 115 只有 OAuth 授权，没有密码登录接口 |
| 实现扫码登录 | 115 驱动不实现 `QRLoginProvider`，只有 Guangya/189Cloud/139Cloud/Quark 支持 |
| 经过 LitePan 实例转发 | App → 官方 OAuth 服务是直连，中间没有 LitePan |

---

## 五、安卓需要做的完整清单

1. OAuth 三步接口调用（start / status / confirm-received）
2. Custom Tabs 打开授权页 + 后台轮询 + 成功后关闭
3. `status=success` 后等待 2000 毫秒
4. token 字段白名单过滤
5. 凭证加密存储（Keystore）
6. Token 刷新：调 `passportapi.115.com/open/refreshToken`
7. 刷新错误码分类与重试策略
8. 业务请求 401 自动刷新重试
9. WorkManager 后台刷新 + 请求前检查兜底
10. 刷新致命失败时标记“需重新授权”并引导用户

---

## 六、遗留风险

| 风险 | 说明 | 建议 |
|---|---|---|
| `client_id` 非自有 | `100197577` 属于 LitePan 项目 | 个人使用无碍；对外分发需评估合规，长期可考虑自建 OAuth 服务并申请自己的 client_id |
| 依赖第三方服务 | `oauth.litepan.top` 停服则无法登录 | 把 OAuth 服务地址做成可配置项，允许用户填自己的 LitePan 实例地址作备份 |
| 会话 10 分钟过期 | 用户授权过慢会导致 `status=expired` | 提示重新发起，不复用旧 session_id |

---

## 七、参考代码索引

| 用途 | 位置 |
|---|---|
| OAuth 三步路由注册 | `internal/api/router.go:469-471` |
| OAuth 转发实现（含 driver_type 转换、callback_url 补全） | `internal/api/oauth.go:40-113` |
| 前端调用封装 | `web/src/api/oauth.ts:25-38` |
| 前端轮询与 2 秒等待 | `web/src/composables/useOAuthAuth.ts:81-201` |
| token 字段白名单 | `web/src/composables/useOAuthAuth.ts:67-79`、`web/src/components/admin/AddAccountDialog.vue:23` |
| Token 刷新实现 | `drivers/115_Open/auth.go:92-128` |
| 刷新错误码分类 | `drivers/115_Open/auth.go:13-23` |
| 请求封装与 401 重试 | `drivers/115_Open/transport.go:57-155` |
| Token 有效期常量 | `drivers/115_Open/driver.go:47-48` |
| 默认 OAuth 服务地址 | `internal/domain/settings.go:8-32` |

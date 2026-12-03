# 签名与覆盖升级

## 结论

**能覆盖更新，前提是签名固定。**已经给你生成了固定签名库，配好 Secrets 后每次构建的 APK
签名完全一致，可以直接覆盖安装升级，不需要卸载。

## 当前签名信息

| 项 | 值 |
|---|---|
| 签名库文件 | `keystore/literpan-release.p12`（**不入库**） |
| 别名（alias） | `literpan` |
| 密码 | 见 `keystore/password.txt`（**不入库**） |
| 证书 SHA-256 | `D4:75:9F:FA:F7:3F:CC:34:65:D8:A1:18:68:BB:2A:CF:CB:AD:4E:C7:DD:37:DE:E4:EC:17:E2:36:9B:40:46:01` |
| 有效期 | 2026-12-03 至 2056-11-25 |

**这个指纹就是"身份证"。**以后每次发版都可以拿它核对，只要一致就能覆盖安装。

## 必须马上做的事

### 1. 备份签名文件（最高优先级）

```
keystore/literpan-release.p12
keystore/password.txt
keystore/cert.pem
```

丢失 `literpan-release.p12` 的后果：**所有已安装用户必须卸载重装，数据全丢，且无法挽回。**
建议存三个地方：本地硬盘、密码管理器、云盘加密文件夹。

### 2. 配置 GitHub Secrets

进入仓库 → Settings → Secrets and variables → Actions → New repository secret，
添加三个：

| Secret 名称 | 值 |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | `base64 -w0 keystore/literpan-release.p12` 的输出（一整行，3568 字符） |
| `SIGNING_STORE_PASSWORD` | `keystore/password.txt` 里的内容 |
| `SIGNING_KEY_ALIAS` | `literpan` |

`SIGNING_KEYSTORE_BASE64` 的生成方式：

```bash
cd /home/luchen/projects/literpan-android
base64 -w0 keystore/literpan-release.p12
```

把输出完整复制粘贴进 Secret 值里（不要换行）。

### 3. 删掉本地临时文件

配好 Secrets 后，本地的 `keystore/` 可以只保留备份，不需要留在工程目录里。
`.gitignore` 已经排除，不会误提交。

## 覆盖安装的原理

Android 在安装时会校验两个东西：

| 校验项 | 不符的后果 |
|---|---|
| `applicationId`（包名） | 视为不同 App，无法覆盖 |
| 签名证书 | **拒绝安装**，必须先卸载旧版 |

所以只要：

- 包名不变（当前是 `top.literpan.app`，**永远不要改**）
- 签名证书不变（用上面这个固定 keystore）

就能一直覆盖升级。

## 版本号规则

Android 靠 `versionCode` 判断新旧，不靠 `versionName`：

```kotlin
versionCode = 1        // 每次发版 +1，必须递增
versionName = "1.0.0"  // 给人看的，随便改
```

当前 `versionCode = 1`。每次要发布更新时，把 `app/build.gradle.kts` 里的
`versionCode` 加 1，否则系统认为是同一个版本，某些机型会拒绝安装。

## 常见失败原因

| 报错 | 原因 | 解决 |
|---|---|---|
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 签名不一致 | 卸载旧版，或检查 Secrets 是否配好 |
| `INSTALL_FAILED_VERSION_DOWNGRADE` | `versionCode` 没递增 | 改大 `versionCode` |
| `INSTALL_FAILED_ALREADY_EXISTS` | 包名冲突 | 卸载旧版 |
| `App not installed` | 签名与旧版不同 | 卸载重装（数据会丢） |

## 如何核对签名

本地有 JDK 时：

```bash
apksigner verify --print-certs app-debug.apk
```

CI 里已经加了这一步，构建日志会打印指纹，和上表的 SHA-256 对比即可。

## 关于 debug 包

`assembleDebug` 产出的 APK 默认用 Android 的通用 debug 签名（`~/.android/debug.keystore`）。
**CI 环境每次是新的，所以默认签名的调试包每次签名不同，无法互相覆盖。**

配置了 Secrets 后，CI 会用固定 release keystore 给 debug 包签名（见 `app/build.gradle.kts`
里 debug 也指向 `signingConfigs.release`），这样即使是 debug 包也能覆盖升级。

## 想发正式版

当前只出 debug 包。要出 release 包，把 CI 的 `assembleDebug` 改成 `assembleRelease` 即可，
签名配置已经就绪。release 包体积更小、性能更好，但需要 `isMinifyEnabled` 与混淆规则调优。

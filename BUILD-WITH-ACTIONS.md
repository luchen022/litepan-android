# 用 GitHub Actions 编译（不用装 Android Studio）

本工程已配好 CI。推送代码后 GitHub 自动编译，产物是可直接安装的 APK。

## 一次性准备

### 1. 在 GitHub 建一个空仓库

打开 https://github.com/new，填名字（例如 `literpan-android`），
**不要**勾选 Add README / .gitignore / license（会冲突）。

### 2. 复制仓库地址

建好后页面上会显示，形如：

```
https://github.com/你的用户名/literpan-android.git
```

### 3. 在本机执行推送

```bash
cd /home/luchen/projects/literpan-android

git remote add origin https://github.com/你的用户名/literpan-android.git
git branch -M main
git push -u origin main
```

首次推送会要求认证。推荐用 Personal Access Token：

1. https://github.com/settings/tokens 生成 token（勾选 `repo` 权限）
2. 推送时用户名填 GitHub 用户名，密码填这个 token

## 拿 APK

推送成功后：

1. 打开仓库页面 → **Actions** 标签
2. 看到 `Build APK` 工作流在跑（约 3–6 分钟）
3. 跑完后点进那次运行，页面底部 **Artifacts** 里有 `literpan-debug-apk`
4. 下载解压，得到 `app-debug.apk`，传到手机安装

## 编译失败怎么办

Actions 跑挂了会同时上传 `build-reports` 产物（如果生成了报告）。
更直接的做法是看运行日志里的红色步骤，把报错贴出来即可。

常见首次构建问题：

| 现象 | 原因 | 处理 |
|---|---|---|
| `Unresolved reference: xxx` | 少 import 或拼错 | 加 import |
| `Cannot access 'xxx'` | 可见性/构造参数不对 | 检查函数签名 |
| `Not enough information to infer type` | 泛型推断失败 | 显式写类型 |
| `Unsupported class file major version` | JDK 版本不对 | CI 已固定 17，本地才需注意 |
| `SDK location not found` | 缺 local.properties | CI 自动处理，本地需建 |

## 手动触发

也可以不推送，直接在 Actions 页面点 **Build APK** → **Run workflow**，
但代码得先在仓库里（所以第一次仍要推一次）。

## 说明

- 当前构建的是 **debug APK**，可直接安装，未签名发布版
- debug 包带调试信息，体积略大，仅供自用测试
- 需要 release 签名包时再单独配置 keystore

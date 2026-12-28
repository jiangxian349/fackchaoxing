# 学伴 5.0.0

在 LSPosed 中启用 `com.github.yulia.fackchaoxing`，作用域只选学习通 `com.chaoxing.mobile`。保存页面并重开学习通，在 **我 → 设置 → 学伴** 配置。旧包 `com.yinshibai.chaoxingx` 和新版共用本机数据，切换时只启用其中一个。

## 练习

- 单题页短按音量加，学伴只向配置的 AI 服务请求答案。同题重答也会重新请求，可能计费。关闭“音量加答题”或“启用 AI 服务”后，音量键由系统处理。
- 多选只切换需要改变的选项。写入期间连按会合并成一次重答，等原题选项确认后再请求。选择题自动翻页默认关闭。
- AI 填空会覆盖所有空，包括手动修改、正在编辑和屏外的内容。填空和简答手动翻页。
- 整卷浏览、答题卡遮挡或切题时停止写入。学伴不会交卷。

**慢响应页面**　多选触摸后约 3.3 秒仍无变化才补发点击，之后再观察至少 1 秒。回读未确认时也会按设置轻震和翻页。页面可能漏选或反选，请核对最终选择。

## AI 服务

填写 HTTPS 地址、模型和密钥，开启“启用 AI 服务”并保存。更换地址会清空密钥。支持 Chat Completions、Anthropic Messages 和 Responses。服务商指定完整路径时可选“使用完整地址”。开启“附带题目图片”后，每次最多发送 4 张可读取的题干图和选项图。请确认有权分享这些内容。

学伴将设置加密保存在学习通的 `no_backup/cx-study-v3/settings`。升级会沿用旧版 AI 配置和控制开关，下次保存时会移除已停用功能的配置。学伴不再保存题目和答案。

## 排查

“运行离线自检”在本机检查五空解析。“测试连接”和“测试填空接口”各发送一次固定示例，可能计费。诊断日志可在“运行检查”开启。

| 状态码 | 含义 |
|---|---|
| `missing_stem` | 未读到可用题干或题图 |
| `ai_empty` / `blank_count` | 答案为空或空数不符 |
| `format` / `no_match` | 响应格式异常或找不到对应选项 |
| `option_wait` / `option_blocked` | 等待遮挡消失或等待超时 |
| `option_touch` / `option_click` | 已触摸或补发普通点击 |
| `confirmed` / `unconfirmed` | 回读成功或未确认 |
| `unconfirmed_advanced` / `unconfirmed_next_failed` | 回读未确认，翻页成功或失败 |

## 构建

使用 JDK 21、Android SDK 36、Build Tools 36.1.0、NDK 27.0.12077973、CMake 3.22.1、Rust 1.93.1、Node.js 和 Python 3.11+。配置 `JAVA_HOME`、`ANDROID_HOME`、`ANDROID_NDK_HOME`。Windows 下使用装有 MSVC 的开发者 PowerShell，在本目录运行。

```powershell
$env:CX_PYTHON = (Get-Command python).Source
python -m pip install cryptography playwright
python -m playwright install chromium
rustup target add aarch64-linux-android x86_64-linux-android
python -B scripts/verify.py --android
```

单独执行 `.\gradlew.bat :app:assembleModuleRelease` 只编译 ARM64，未签名正式包输出到 `app/build/outputs/apk/module/release/`。上面的完整检查还会构建包含 x86_64 的实验包，输出到 `app/build/outputs/apk/lab/debug/`。实验包 `dev.cx.study.lab` 使用合成数据，不申请网络权限。

[模块接口与发版](docs/modules.md) · [Android 依赖](notices/android.txt) · [Rust 依赖](notices/rust.txt) · [Apache 2.0](notices/Apache-2.0.txt)

# 模块与接口

公共逻辑随工程编译。先复用下表的入口，新增实现放在对应目录。

| 职责 | 调用入口 |
|---|---|
| 题型、提示与解码 | [Kind::rule](../core/src/answer/kind.rs) · [Page::validate、Page::decode](../core/src/answer.rs) |
| AI 协议与路由 | [ApiFormat::protocol](../core/src/client/ai.rs) · [ai_route](../core/src/client/routes.rs) |
| 请求与响应 | [solve](../core/src/engine.rs) → [request_answer](../core/src/client/ai.rs) → [extract](../core/src/client/response.rs) |
| 按键与会话 | [gesture、step](../core/src/session.rs) · [StudySession](../app/src/main/java/dev/cx/study/platform/StudySession.java) |
| Android 答题接口与 Rust 测试传输 | [AnswerSource.resolve](../app/src/main/java/dev/cx/study/platform/AnswerSource.java) · [测试 Wire](../core/tests/support/mod.rs) |
| Android 调用 Rust | [Engine](../app/src/main/java/dev/cx/study/platform/Engine.java) 封装 JSON 命令，[Native](../app/src/main/java/dev/cx/study/platform/Native.java) 调用 JNI |
| 网页识别与回读 | [dom](../core/web/dom.js) · [reader](../core/web/reader.js) · [binding](../core/web/binding.js) · [choices](../core/web/choices.js) · [blanks](../core/web/blanks.js) |
| 设置 | [SettingsWidgets](../app/src/main/kotlin/dev/cx/study/ui/SettingsWidgets.kt) → [SettingsModel](../app/src/main/kotlin/dev/cx/study/ui/SettingsModel.kt) → Engine 或 [Store](../app/src/main/java/dev/cx/study/platform/Store.java) |

## 开发约定

- 新增题型时同步 `Kind`、`Kind::rule` 和 `Page::validate`，覆盖页面识别、答案解码、写入和回读。
- 新增协议时在 [ApiFormat](../core/src/client/config.rs) 注册格式，复用请求和响应解析，用 Wire 验证地址、认证和错误处理。配置采用 camelCase，新增字段需测双向兼容。
- 网页脚本由 [web.rs](../core/src/web.rs) 统一组合，不直接联网。页面命令为 `start/apply/check/next/drop`。配对编辑框由 [writePair](../core/web/mobile.js) 统一同步隐藏字段，每次写入只发送一轮 `input/change/blur`。
- `app/src/main` 存放公共逻辑，`module` 接入宿主，`lab` 仅用于离线实验。平台层不依赖 Compose，Rust 业务层不依赖 JNI。日志只记阶段和错误码。
- Rust 和脚本用 snake_case，Java/Kotlin 文件用 PascalCase，目录与包名一致。[构建前检查](../scripts/check_contracts.py) 校验依赖方向、命令、JNI、架构与版本。

## 测试与发版

依赖见[构建说明](../README.md)。在 `cx-rust` 下执行，以下离线命令要求已有依赖缓存。

```powershell
python -B scripts/verify.py --offline --android
python -B scripts/notices.py
```

- `verify.py` 包含填空编辑器、多选延迟触摸和连按回归。加 `--baseline "旧版目录\cx-rust"` 可用旧版可信源码和合成数据验证新旧版本互读 AI 设置及控制开关。
- [gradle.properties](../gradle.properties) 统一包名、版本和 ABI。发版同步 `Cargo.toml`、`Cargo.lock` 和仓库 `VERSION`。
- 签名需在环境中提供 `CX_KEYSTORE`、`CX_KEY_ALIAS`、`CX_STORE_PASS`、`CX_SIGNER_PASS`。覆盖安装需沿用原证书。下列真机命令仅用于独立测试设备，先设置 `$serial`。

```powershell
python -B scripts/release.py --sign ./study.apk
python -B scripts/release.py ./study.apk --certificate 03cc61d8243ad8ab3c4979e82fb36cde287c36394a26ccd1b6d2d01f467077fd
adb -s $serial install -r -t ./app/build/outputs/apk/lab/debug/app-lab-debug.apk
python -B scripts/check_lab.py --serial $serial --report ./lab.json --release ./study.apk
```

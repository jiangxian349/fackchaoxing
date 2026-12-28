# 学伴 [5.0.0](VERSION)

学伴是用于学习通单题练习的 Android LSPosed 模块，支持 ARM64 宿主。核心使用 Rust，设置界面使用 Kotlin、Jetpack Compose 和 Miuix。

## 使用

1. 按[构建说明](cx-rust/README.md#构建)编译并[签名](cx-rust/docs/modules.md#测试与发版)，安装到设备。
2. 在 LSPosed 启用模块 `com.github.yulia.fackchaoxing`，作用域只选学习通 `com.chaoxing.mobile`。保存当前页面后重开学习通。
3. 在 **我 → 设置 → 学伴** 配置并启用 AI 服务。进入单题练习页，短按音量加。

支持单选、多选、判断、填空和简答。选择题可开启轻震和自动翻页。填空会覆盖已有内容，多选请核对页面最终状态。

## 数据与费用

每次触发都会向你配置的 HTTPS 服务发送当前题目，重复请求也可能计费。开启题图后，单次请求还可附带最多 4 张题干或选项图片。请仅在获准使用 AI 的练习场景中使用，并确认有权分享相关内容。

## 开发

- [配置、排查与构建](cx-rust/README.md)
- [模块接口、测试与签名](cx-rust/docs/modules.md)
- [Rust 核心](cx-rust/core/src/) · [WebView 适配](cx-rust/core/web/) · [Android 工程](cx-rust/app/)
- [Android 依赖声明](cx-rust/notices/android.txt) · [Rust 依赖声明](cx-rust/notices/rust.txt)

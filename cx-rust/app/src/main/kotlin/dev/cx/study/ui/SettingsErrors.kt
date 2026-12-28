package dev.cx.study.ui

internal fun settingsError(code:String?)=when(code){
    "url"->"地址需使用 HTTPS，不能包含账号或片段"
    "key_format"->"密钥中含空格或无效字符"
    "ai_config"->"请填写服务地址和模型名称"
    "models"->"未获取到模型列表，可手动填写模型名称"
    "timeout_config"->"超时时间应在 5 至 90 秒之间"
    "config"->"请核对 AI 服务配置"
    "network","read","server","redirect"->"无法读取响应，请检查连接和接口地址"
    "access"->"接口拒绝请求，请核对访问权限和密钥"
    "rate"->"服务繁忙，请稍后再试"
    "timeout"->"请求超时"
    "format"->"服务返回格式与预期不符"
    "ai_empty","empty"->"AI 返回了空答案"
    "blank_count"->"AI 返回的答案数量与测试空数不符"
    "fixture_mismatch"->"接口已响应，但五空测试内容不正确"
    "KEY","INTEGRITY"->"无法打开本机加密数据，原文件已保留"
    "length"->"内容过长，请缩短后重试"
    else->"操作未完成，请检查设置或存储空间"
}

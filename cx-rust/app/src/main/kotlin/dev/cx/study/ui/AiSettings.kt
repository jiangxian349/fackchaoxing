package dev.cx.study.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.extra.SuperDropdown
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable private fun Selection(vm:SettingsModel,field:String,title:String,items:List<String>,labels:List<String>){
    SuperDropdown(items=labels,selectedIndex=items.indexOf(vm.draft.optString(field)).coerceAtLeast(0),
        title=title,enabled=!vm.busy,onSelectedIndexChange={vm.edit(field,items[it])})
}

@Composable private fun Route(vm:SettingsModel) {
    val endpoint=vm.draft.optString("endpoint")
    val format=vm.draft.optString("apiFormat","auto")
    val full=vm.draft.optBoolean("apiFullUrl")
    val target=remember(endpoint,format,full){
        vm.previewRoute(endpoint, format, full)
    }
    if(target.isNotBlank()){
        Text(target,fontSize=13.sp,lineHeight=19.sp,color=MiuixTheme.colorScheme.primary)
    }
}

@Composable internal fun Ai(vm:SettingsModel){
    Section("请求方式")
    Group{
        Toggle(vm,"ai","启用 AI 服务","触发时发送当前题目",true)
        Rule()
        Toggle(vm,"vision","附带题目图片","题干和选项合计最多 4 张",draft=true)
    }
    Section("服务连接")
    Group{
        Selection(vm,"apiFormat","接口格式",listOf("auto","openai","anthropic","responses"),
            listOf("自动","OpenAI","Anthropic","Responses"))
        Rule()
        Toggle(vm,"apiFullUrl","使用完整地址","不自动补全路径",true)
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            vm.Line("endpoint","HTTPS 接口地址",keyboard=KeyboardType.Uri)
            Route(vm)
            vm.Line("apiKey","API 密钥",secret=true)
            vm.Line("model","模型名称",keyboard=KeyboardType.Ascii)
            TextButton("获取模型列表",vm::discoverModels,Modifier.fillMaxWidth(),
                enabled=!vm.busy && vm.draft.optString("endpoint").isNotBlank())
        }
        val models=vm.models
        if(models.isNotEmpty()){
            SuperDropdown(items=listOf("手动输入")+models,selectedIndex=models.indexOf(vm.draft.optString("model"))+1,
                title="可用模型",maxHeight=330.dp,enabled=!vm.busy,
                onSelectedIndexChange={models.getOrNull(it-1)?.let{model->vm.edit("model",model)}})
        }
    }
    Hint("更换地址会清空密钥。模型名称可手动填写。")
    Section("生成参数")
    Group {
        Selection(vm,"thinkingEffort","思考强度",
            listOf("auto","off","minimal","low","medium","high","xhigh","max"),
            listOf("跟随模型","关闭","极低","低","中","高","极高","最大"))
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            vm.Line("timeout","超时时间（秒）",keyboard=KeyboardType.Number)
            vm.Line("instruction","补充提示词（可选）",lines=4)
        }
    }
    Hint("测试连接会发送一条固定消息，可能计费。")
    Save(vm)
}

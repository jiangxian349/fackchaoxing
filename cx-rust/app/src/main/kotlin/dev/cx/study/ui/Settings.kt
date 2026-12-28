package dev.cx.study.ui

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.*
import dev.cx.study.BuildConfig
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable internal fun Settings(vm:SettingsModel, window:Window) {
    val page=vm.screen
    val keyboard=LocalSoftwareKeyboardController.current
    val home=rememberScrollState()
    val leave={keyboard?.hide();vm.back()}
    val pending=vm.discard
    val title=if(pending)"未保存的修改" else page.title
    BackHandler(enabled=page!=Panel.Home,onBack=leave)
    DisposableEffect(page) {
        val lock=page==Panel.Ai
        if(lock)window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose{if(lock)window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)}
    }
    Scaffold(
        modifier=Modifier.fillMaxSize().imePadding(),
        topBar={
            if(page!=Panel.Home) SmallTopAppBar(title=title,navigationIcon={
                IconButton(onClick=leave, modifier=Modifier.size(46.dp)) {
                    Icon(MiuixIcons.Basic.ArrowRight, "返回", Modifier.size(14.dp,22.dp).rotate(180f),
                        tint=MiuixTheme.colorScheme.onSurface)
                }
            })
        }
    ) {padding->
        key(page) {
            val formScroll=if(page==Panel.Home)home else rememberScrollState()
            val scroll=if(pending)rememberScrollState() else formScroll
            Box(Modifier.fillMaxSize().padding(padding),contentAlignment=Alignment.TopCenter){
                Column(Modifier.widthIn(max=680.dp).fillMaxWidth().verticalScroll(scroll)
                        .padding(horizontal=16.dp).padding(bottom=36.dp)) {
                    if(pending){
                        DiscardChanges(vm)
                        return@Column
                    }
                    if(page==Panel.Home)Heading()
                    vm.error?.let{e->
                        Text(e,modifier=Modifier.padding(14.dp),fontSize=14.sp,color=MiuixTheme.colorScheme.error)
                    }
                    if(!vm.busy && !vm.canSave)
                        TextButton(text="重新读取",onClick={vm.refresh()})
                    if(!vm.canSave && vm.busy)Hint("正在读取设置…")
                    if(vm.canSave)when(page) {
                        Panel.Home->Home(vm)
                        Panel.Ai->Ai(vm)
                        Panel.About->About(vm)
                    }
                }
            }
        }
    }
}

@Composable private fun DiscardChanges(vm:SettingsModel){
    Section(vm.screen.title)
    InfoCard(16.dp){
        TextButton("继续编辑",vm::back,Modifier.fillMaxWidth(),
            enabled=!vm.busy,colors=ButtonDefaults.textButtonColorsPrimary())
        TextButton("放弃修改",{
            vm.open(Panel.Home)
        },Modifier.fillMaxWidth(),enabled=!vm.busy,
            colors=ButtonDefaults.textButtonColors(color=MiuixTheme.colorScheme.surfaceContainer,textColor=MiuixTheme.colorScheme.error))
    }
}
@Composable private fun Entry(vm:SettingsModel,screen:Panel,subtitle:String){
    SuperArrow(title=screen.title,summary=subtitle,startAction={Glyph(screen)},enabled=!vm.busy,onClick={vm.open(screen)})
}
@Composable private fun Home(vm:SettingsModel) {
    Group{
        Toggle(vm,"enabled","音量加答题","单题页短按，再按重新请求")
        Rule()
        Toggle(vm,"haptic","AI 选择题答题后轻震")
        Rule()
        Toggle(vm,"autoNext","选择题自动翻页")
    }
    Spacer(Modifier.height(16.dp))
    Group {
        Entry(vm,Panel.Ai,if(vm.config.optBoolean("ai"))vm.config.optString("model").take(26) else "未启用")
        Rule()
        Entry(vm,Panel.About,"版本与自检")
    }
}
@Composable private fun About(vm:SettingsModel){
    Section("学伴 ${BuildConfig.VERSION_NAME} · ${android.os.Build.SUPPORTED_ABIS.first()}")
    InfoCard {
        Text(vm.updateNote.ifBlank{"离线检查填空解析"},fontSize=15.sp,lineHeight=22.sp)
        TextButton("运行离线自检",vm::diagnose,Modifier.fillMaxWidth(),enabled=!vm.busy,
            colors=ButtonDefaults.textButtonColorsPrimary())
    }
    Spacer(Modifier.height(16.dp))
    Group{Toggle(vm,"diagnostics","诊断日志","仅记录阶段和状态码")}
    if(vm.config.optBoolean("ai")){
        Section("在线检查")
        InfoCard {
            Text("向已保存的 AI 服务发送一次五空示例，可能计费。",fontSize=15.sp,lineHeight=22.sp)
            if(vm.fillTest.isNotBlank()) Text(vm.fillTest, fontSize=15.sp,color=MiuixTheme.colorScheme.primary)
            TextButton("测试填空接口",vm::checkFillService,Modifier.fillMaxWidth(),enabled=!vm.busy)
        }
    }
}

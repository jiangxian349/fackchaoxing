package dev.cx.study.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The launcher does not maintain a second copy of host settings. */
class SettingsActivity:ComponentActivity(){
    private val canOpenHost=mutableStateOf(true)
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent{
            StudyTheme{
                Scaffold{padding->
                    Box(Modifier.fillMaxSize().padding(padding),contentAlignment=Alignment.TopCenter){
                        Column(Modifier.widthIn(max=620.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)){
                            Heading()
                            InfoCard {
                                Text("学习通  ›  我  ›  设置  ›  学伴",fontSize=18.sp,fontWeight=FontWeight.Medium,
                                    color=MiuixTheme.colorScheme.primary)
                                TextButton(if(canOpenHost.value)"打开学习通" else "无法打开学习通，点此重试",
                                    ::openHost,Modifier.fillMaxWidth(),colors=ButtonDefaults.textButtonColorsPrimary())
                            }
                            Hint("找不到入口时，在 LSPosed 启用学伴，勾选学习通后重开。")
                        }
                    }
                }
            }
        }
    }
    private fun openHost(){
        try{
            val entry=packageManager.getLaunchIntentForPackage("com.chaoxing.mobile")
            if(entry!=null){startActivity(entry);canOpenHost.value=true;return}
        }catch(_:RuntimeException){}
        canOpenHost.value=false
    }
}

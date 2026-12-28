package dev.cx.study.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import dev.cx.study.BuildConfig
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

@Composable internal fun StudyTheme(content: @Composable () -> Unit) {
    val dark=isSystemInDarkTheme()
    MiuixTheme(colors=if(dark)darkColorScheme() else lightColorScheme(surface=Color(0xfff4f5f8)),content=content)
}
@Composable internal fun Heading() {
    val version = BuildConfig.VERSION_NAME
    Row(Modifier.fillMaxWidth().padding(horizontal=10.dp, vertical=20.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Text("学伴", Modifier.weight(1f), fontSize=33.sp, fontWeight=FontWeight.Medium)
        Text(if (BuildConfig.FLAVOR=="lab") "离线测试 · $version" else version,
            fontSize=14.sp, color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
@Composable internal fun Section(name:String){
    Text(name,modifier=Modifier.padding(start=15.dp,top=21.dp,bottom=9.dp),fontSize=13.sp,
        color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
@Composable internal fun Hint(text:String){
    Text(text,modifier=Modifier.padding(horizontal=15.dp,vertical=11.dp),fontSize=13.sp,lineHeight=20.sp,
        color=MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
@Composable internal fun Group(content:@Composable ColumnScope.()->Unit){
    Card(modifier=Modifier.fillMaxWidth(),cornerRadius=21.dp,content=content)
}
@Composable internal fun InfoCard(padding:Dp=18.dp,content:@Composable ColumnScope.()->Unit) {
    Group { Column(Modifier.fillMaxWidth().padding(padding),
        verticalArrangement=Arrangement.spacedBy(12.dp), content=content) }
}
@Composable internal fun Rule(){
    Box(Modifier.padding(horizontal=17.dp).fillMaxWidth().height(.5.dp)
        .background(MiuixTheme.colorScheme.onSurface.copy(alpha=.075f)))
}
@Composable internal fun Glyph(screen:Panel){
    val tint=if(screen==Panel.Ai)Color(0xff895af6) else Color(0xff63758e)
    val bg=tint.copy(alpha=if(isSystemInDarkTheme()) .25f else .12f)
    Box(Modifier.padding(end=13.dp).size(36.dp).background(bg,RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){
        Canvas(Modifier.size(23.dp)){
            scale(size.width/24f,size.height/24f,Offset.Zero){
                val draw=Stroke(width=1.8f,cap=StrokeCap.Round,join=StrokeJoin.Round)
                val path=Path()
                when(screen){
                    Panel.Ai->{
                        path.moveTo(10.5f,4f);path.quadraticTo(11.5f,12f,19f,13f)
                        path.quadraticTo(11.5f,14f,10.5f,21.5f);path.quadraticTo(9.5f,14f,2f,13f)
                        path.quadraticTo(9.5f,12f,10.5f,4f)
                        path.moveTo(18.5f,2f);path.lineTo(18.5f,7.5f);path.moveTo(15.75f,4.75f);path.lineTo(21.25f,4.75f)
                    }
                    else->{
                        drawCircle(tint,radius=9.2f,center=Offset(12f,12f),style=draw)
                        path.moveTo(5f,12f);path.lineTo(9f,12f);path.lineTo(11f,8f);path.lineTo(14f,16f);path.lineTo(16f,12f);path.lineTo(19f,12f)
                    }
                }
                drawPath(path,tint,style=draw)
            }
        }
    }
}
@Composable internal fun Toggle(vm:SettingsModel,key:String,name:String,subtitle:String?=null,draft:Boolean=false){
    val state=if(draft)vm.draft else vm.config
    SuperSwitch(title=name,summary=subtitle,checked=state.optBoolean(key),enabled=!vm.busy,
        onCheckedChange={if(draft)vm.edit(key,it)else vm.toggle(key,it)})
}
@Composable internal fun SettingsModel.Line(key:String,label:String,secret:Boolean=false,lines:Int=1,keyboard:KeyboardType=KeyboardType.Text) {
    TextField(value=draft.optString(key),enabled=!busy,modifier=Modifier.fillMaxWidth(),label=label,
        onValueChange={edit(key,when(key){
            "endpoint"->it.trim()
            "timeout"->it.filter(Char::isDigit).take(2)
            else->it
        })},
        singleLine=lines==1,maxLines=lines,
        visualTransformation=if(secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions=KeyboardOptions(keyboardType=if(secret)KeyboardType.Password else keyboard,autoCorrectEnabled=false),
        cornerRadius=14.dp,labelColor=MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
@Composable internal fun Save(vm:SettingsModel){
    if(vm.updateNote.isNotEmpty())Hint(vm.updateNote)
    Row(Modifier.padding(top=17.dp).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
        TextButton("测试连接",vm::probe,Modifier.weight(1f),enabled=!vm.busy)
        TextButton(if(vm.busy)"处理中…" else "保存",vm::applyChanges,Modifier.weight(1f),enabled=!vm.busy,colors=ButtonDefaults.textButtonColorsPrimary())
    }
}

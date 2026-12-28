package dev.cx.study.ui

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.cx.study.platform.Store
import dev.cx.study.platform.Engine
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal enum class Panel(val title: String) {
    Home("学伴"), Ai("AI 服务"), About("运行检查")
}

internal class SettingsModel(app: Application): AndroidViewModel(app) {
    private val store = Store.get(app)
    var config by mutableStateOf(JSONObject()); private set
    var draft by mutableStateOf(JSONObject()); private set
    var models by mutableStateOf<List<String>>(emptyList()); private set
    var screen by mutableStateOf(Panel.Home); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var fillTest by mutableStateOf(""); private set
    var updateNote by mutableStateOf(""); private set
    private var dirty=false
    var discard by mutableStateOf(false); private set
    var canSave by mutableStateOf(false); private set
    init { refresh() }
    private fun resetFeedback(message:String?=null){
        error=message
        updateNote=""
        fillTest=""
    }
    private fun job(action:suspend ()->Unit){
        if(busy)return
        busy=true
        resetFeedback()
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) {throw e}
            catch (e: Exception) {resetFeedback(settingsError(e.message))}
            catch (e:LinkageError) {resetFeedback("Rust 组件加载失败，请核对安装包")}
            finally {busy=false}
        }
    }
    private suspend fun <T> io(block:()->T) = withContext(Dispatchers.IO) { block() }
    fun refresh()=job {
        config=io { store.settings() }
        canSave=true
    }
    fun open(next:Panel) {
        if(!busy) show(next)
    }
    private fun JSONObject.copy()=JSONObject().also { out->keys().forEach { out.put(it,get(it)) } }
    private fun show(next:Panel) {
        resetFeedback()
        dirty=false
        discard=false
        models=emptyList()
        draft=if(next==Panel.Ai)config.copy() else JSONObject()
        screen=next
    }
    fun back(){
        if(busy)return
        when {
            discard->discard=false
            dirty->discard=true
            else->open(Panel.Home)
        }
    }
    fun edit(key:String,value:Any){
        if (busy || draft.opt(key)==value) return
        dirty=true
        val data=draft.copy()
        if(key=="endpoint") data.put("apiKey","")
        when(key){"endpoint","apiKey","apiFormat","apiFullUrl"->models=emptyList()}
        draft=data.put(key,value)
        resetFeedback()
    }
    fun toggle(key:String,value:Boolean){
        if(!canSave)return
        job {
            val data=config.copy().put(key,value)
            config=io { store.save(data) }
        }
    }
    private suspend fun <T> withDraft(block:(JSONObject)->T):T {
        val source=draft.copy()
        return io {
            source.put("timeout",source.optString("timeout").toIntOrNull() ?: throw java.io.IOException("timeout_config"))
            block(source)
        }
    }
    fun applyChanges()=job {
        config=withDraft(store::save)
        show(Panel.Home)
    }
    fun probe()=job {
        withDraft { Engine.probe(it.put("ai",true)) }
        updateNote="连接测试通过"
    }
    fun discoverModels()=job {
        models=withDraft { request->
            if(request.optString("endpoint").isBlank())throw java.io.IOException("url")
            val names=Engine.models(request.put("ai",false))
            List(names.length()){names.getString(it)}
        }
    }
    fun diagnose()=job {
        updateNote=io {
            val page=JSONObject().put("title","离线自检示例题目").put("kind","fill").put("blanks",5)
            val fields=JSONArray(listOf("甲","02","03","04","05"))
            val action=Engine.selfTest(page, fields)
            check(action.optBoolean("ok") && action.getJSONObject("action").getJSONArray("values").length()==5 && !action.optBoolean("next"))
            "自检通过 · 五空解析正常"
        }
    }
    fun checkFillService(){
        if(!config.optBoolean("ai"))return
        job {
            io { Engine.probeFill(store.settings()) }
            fillTest="五空接口测试通过，顺序和前导零均正确"
        }
    }
    fun previewRoute(endpoint:String, format:String, full:Boolean):String {
        if (endpoint.isBlank() || endpoint.length > 2048) return ""
        return try {
            val input = JSONObject().put("endpoint", endpoint).put("apiFormat", format).put("apiFullUrl", full)
            val result = Engine.route(input)
            val type = when (result.getString("format")) {
                "responses" -> "Responses"
                "anthropic" -> "Anthropic Messages"
                else -> "Chat Completions"
            }
            type + "  ·  " + result.getString("endpoint")
        } catch (_: Exception) { "" } catch (_: LinkageError) { "" }
    }
}

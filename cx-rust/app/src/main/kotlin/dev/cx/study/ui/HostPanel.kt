package dev.cx.study.ui

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
import androidx.activity.ComponentDialog
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import java.util.WeakHashMap
import java.util.function.Consumer

/** Renders in the foreground owner's process. Compose resource lookups use the
 * module's installed resources without editing the host application's assets. */
object HostPanel {
    private val panels=WeakHashMap<Activity,Page>()
    // Keep the ViewModel across an activity recreation without keeping its
    // old window, activity, editor views or secrets in a Bundle.
    private class State(a:Activity) {
        val models=ViewModelStore()
        val vm=ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory.getInstance(a.application))[SettingsModel::class.java]
    }
    private val retained=mutableMapOf<Pair<Int,Class<*>>,State>()
    private fun identity(a:Activity):Pair<Int,Class<*>> = a.taskId to a.javaClass
    private val main=Handler(Looper.getMainLooper())
    private fun night(a: Activity) =
        a.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    private class UiContext(a:Activity,info:ApplicationInfo,style:Int):ContextThemeWrapper(a,style){
        private val ui=if(info.packageName==a.packageName)a.resources else a.packageManager.getResourcesForApplication(info)
        override fun getResources():Resources=ui
        override fun getAssets()=ui.assets
        override fun getClassLoader():ClassLoader=checkNotNull(HostPanel::class.java.classLoader)
    }
    private class Page(val owner:Activity, val full:Boolean, val logger:Consumer<String>){
        val state=retained.remove(identity(owner))?:State(owner)
        val vm=state.vm
        var dialog:ComponentDialog?=null
        var disposed=false
        fun create(info:ApplicationInfo){
            val dark=night(owner)
            val style=if(dark)android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar
            val ctx=UiContext(owner,info,style)
            val box=ComponentDialog(ctx,style)
            dialog=box
            box.setOwnerActivity(owner)
            box.setCanceledOnTouchOutside(false)
            val w=checkNotNull(box.window)
            WindowCompat.setDecorFitsSystemWindows(w,false)
            @Suppress("DEPRECATION")
            if(Build.VERSION.SDK_INT<30)w.setSoftInputMode(SOFT_INPUT_ADJUST_RESIZE)
            w.setLayout(MATCH_PARENT,MATCH_PARENT)
            box.setOnDismissListener{dispose(true)}
            val content=ComposeView(box.context)
            content.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            box.setContentView(content)
            content.setContent{
                StudyTheme{
                    Settings(vm,w)
                }
            }
            box.show()
            w.setLayout(MATCH_PARENT,MATCH_PARENT)
            val bars=WindowCompat.getInsetsController(w,w.decorView)
            bars.isAppearanceLightStatusBars=!dark
            bars.isAppearanceLightNavigationBars=!dark
            logger.accept("panel_open")
        }
        fun dispose(finish:Boolean){
            if(disposed)return
            disposed=true
            panels.remove(owner)
            if(owner.isChangingConfigurations&&!owner.isFinishing){
                val key=identity(owner)
                val snapshot=state
                retained.put(key,snapshot)?.models?.clear()
                main.postDelayed({
                    if(retained[key]===snapshot)retained.remove(key)?.models?.clear()
                },30000)
            }else state.models.clear()
            val old=dialog
            dialog=null
            old?.setOnDismissListener(null)
            if(old?.isShowing==true)old.dismiss()
            if(finish&&full&&!owner.isFinishing&&!owner.isDestroyed&&!owner.isChangingConfigurations)owner.finish()
        }
    }
    @JvmStatic fun show(a:Activity,info:ApplicationInfo,logger:Consumer<String>,full:Boolean){
        if(a.isDestroyed||a.isFinishing)return
        if(panels.containsKey(a))return
        try{
            val page=Page(a,full,logger)
            panels[a]=page
            page.create(info)
        }catch(e:Throwable){
            if(e is VirtualMachineError||e is ThreadDeath)throw e
            logger.accept("panel_error_"+e.javaClass.simpleName.take(48))
            panels[a]?.dispose(false)
            if(full&&!a.isFinishing)a.finish()
        }
    }
    @JvmStatic fun visible(a:Activity)=panels[a]?.dialog?.isShowing==true
    @JvmStatic fun destroy(a:Activity){panels[a]?.dispose(false)}
}

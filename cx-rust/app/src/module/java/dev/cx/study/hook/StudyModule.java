package dev.cx.study.hook;

import android.app.Activity;
import dev.cx.study.ui.HostPanel;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/** Only the selected Android application is in scope. No system-server hooks. */
public final class StudyModule extends XposedModule {
    private static final String HOST="com.chaoxing.mobile";
    private final Set<Method> keys=new HashSet<>();
    private HostScreen foreground;
    private boolean registered;
    private boolean localReady;

    @Override public void onPackageReady(PackageReadyParam p) {
        if(registered || !p.isFirstPackage() || !HOST.equals(p.getPackageName())) return;
        registered=true;
        try{
            hook(Activity.class.getDeclaredMethod("onResume")).intercept(chain->{
                Object result=chain.proceed();
                try{resume((Activity)chain.getThisObject());}
                catch(RuntimeException|LinkageError e){status("resume_error");}
                return result;
            });
            hook(Activity.class.getDeclaredMethod("onPause")).intercept(chain->{
                try{pause((Activity)chain.getThisObject());}
                catch(RuntimeException|LinkageError e){status("pause_error");}
                return chain.proceed();
            });
            registerKey(Activity.class);
            hook(Activity.class.getDeclaredMethod("onDestroy")).intercept(chain->{
                Activity owner=(Activity)chain.getThisObject();
                if(MenuEntry.isSettings(owner)){
                    try{HostPanel.destroy(owner);}
                    catch(RuntimeException|LinkageError e){status("panel_destroy_error");}
                }
                return chain.proceed();
            });
            status("ready");
        }catch(Exception|LinkageError e){status("registration_error");}
    }
    private void registerKey(Class<?> type) throws Exception{
        Method key=type.getMethod("dispatchKeyEvent",KeyEvent.class);
        if(keys.contains(key))return;
        hook(key).intercept(chain->{
            try{
                HostScreen page=foreground;
                if(page!=null && page.owns(chain.getThisObject()) &&
                    page.dispatch((KeyEvent)chain.getArgs().get(0)))return true;
            }catch(RuntimeException|LinkageError ignored){}
            return chain.proceed();
        });
        keys.add(key);
    }
    private void resume(Activity a) {
        if(!HOST.equals(a.getPackageName())||Looper.myLooper()!=Looper.getMainLooper())return;
        if(foreground!=null)foreground.close();
        try{registerKey(a.getClass());}catch(Exception|LinkageError e){status("key_error");}
        HostScreen page=new HostScreen(a,getModuleApplicationInfo(),code->{
            if("local_ready".equals(code)){
                if(localReady)return;
                localReady=true;
            }
            status(code);
        });
        foreground=page;
        new Handler(Looper.getMainLooper()).post(()->{
            if(foreground==page)page.open();
        });
    }
    private void pause(Activity a) {
        if(foreground!=null&&foreground.owns(a)){
            foreground.close();
            foreground=null;
        }
    }
    private void status(String code) {
        try{log(Log.INFO,"CxStudy","study-v3 "+code);}
        catch(RuntimeException|LinkageError ignored){}
    }
}

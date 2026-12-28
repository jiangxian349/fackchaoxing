package dev.cx.study.hook;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import dev.cx.study.platform.Store;
import dev.cx.study.ui.HostPanel;
import android.graphics.Rect;
import android.os.*;
import android.view.*;
import android.webkit.WebView;
import dev.cx.study.platform.Native;
import dev.cx.study.platform.StudySession;
import java.util.ArrayDeque;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Owns the lifecycle of one resumed activity. Only storage and Rust warmup run
 * off-thread. No View operation runs on a Binder or network thread. */
final class HostScreen implements StudySession.Sink {
    private static final ExecutorService BACKGROUND=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Store store;
    private final ApplicationInfo moduleInfo;
    private final Consumer<String> logger;
    private Activity activity;
    private StudySession session;
    private JSONObject settings;
    private boolean scanning;
    private int failures;
    private long nextLayoutScan;
    private final ViewTreeObserver.OnGlobalLayoutListener layout=()->
        schedule(Math.max(120,nextLayoutScan-SystemClock.uptimeMillis()));
    private final Runnable scanTask=this::scan;

    HostScreen(Activity a, ApplicationInfo moduleInfo, Consumer<String> logger) {
        this.activity=a;
        this.logger=logger;
        this.moduleInfo=moduleInfo;
        this.store=Store.get(a.getApplicationContext());
    }
    boolean owns(Object a){return activity==a;}
    void open(){
        if(dead())return;
        try{
            View decor=activity.getWindow().getDecorView();
            decor.getViewTreeObserver().addOnGlobalLayoutListener(layout);
            if(MenuEntry.isSettings(activity)){
                if(MenuEntry.configPage(activity)){
                    HostPanel.show(activity,moduleInfo,logger,true);
                    return;
                }
                installEntry(0);
            }
            connect();
        }catch(RuntimeException|LinkageError e){logger.accept("startup_error");}
    }
    private void installEntry(int attempt){
        if(dead())return;
        try{
            if(MenuEntry.add(activity,moduleInfo,logger)){
                if(attempt==0)logger.accept("settings_ready");
                return;
            }
            if(attempt<4)ui.postDelayed(()->installEntry(attempt+1),300);
            else logger.accept("settings_missing");
        }catch(RuntimeException|LinkageError e){logger.accept("settings_error");}
    }
    private void connect() {
        if(dead())return;
        BACKGROUND.execute(()->{
            JSONObject status=null;
            boolean nativeOk=false;
            try{
                Native.probe();
                nativeOk=StudySession.allowed("https://chaoxing.com/");
                if(nativeOk)status=store.status();
            }catch(Exception|LinkageError ignored){}
            JSONObject reply=status;
            boolean loaded=nativeOk;
            ui.post(()->{
                if(dead())return;
                if(reply==null||!reply.optBoolean("ok")){
                    if(++failures<=2)ui.postDelayed(this::connect,1000L*failures);
                    else logger.accept(loaded?"storage_unavailable":"native_unavailable");
                    return;
                }
                settings=reply;
                logger.accept("local_ready");
                schedule(0);
            });
        });
    }

    private boolean dead(){
        return activity==null||activity.isDestroyed()||activity.isFinishing();
    }
    private void schedule(long delay){
        if(settings==null||dead()||!settings.optBoolean("enabled")||scanning)return;
        scanning=true;
        ui.postDelayed(scanTask,delay);
    }
    private void scan(){
        scanning=false;
        if(dead()||settings==null)return;
        nextLayoutScan=SystemClock.uptimeMillis()+600;
        try{
            if(!activity.hasWindowFocus()){detach();schedule(700);return;}
            WebView web=singleView(activity.getWindow().getDecorView());
            if(web==null){detach();return;}
            if(session==null||!session.matches(web)){
                detach();
                if(!StudySession.allowed(web.getUrl())){schedule(1400);return;}
                session=new StudySession(web,settings,store,this);
            }
            session.probe(ready->{});
            schedule(850);
        }catch(RuntimeException|LinkageError e){detach();}
    }
    private static WebView singleView(View root){
        ArrayDeque<View> queue=new ArrayDeque<>();
        queue.add(root);
        WebView candidate=null;
        Rect rect=new Rect();
        int visited=0;
        while(!queue.isEmpty()){
            if(++visited>5000)return null;
            View child=queue.remove();
            if(child.getVisibility()!=View.VISIBLE || child.getAlpha()<=0 || !child.isAttachedToWindow())continue;
            if(child instanceof WebView){
                if(!child.getGlobalVisibleRect(rect) || rect.width()<root.getWidth()/2 || rect.height()<80)continue;
                if(candidate!=null)return null;
                candidate=(WebView)child;
            }else if(child instanceof ViewGroup){
                ViewGroup group=(ViewGroup)child;
                for(int i=0;i<group.getChildCount();i++)queue.add(group.getChildAt(i));
            }
        }
        return candidate;
    }
    boolean dispatch(KeyEvent key){
        if(key==null || key.getKeyCode()!=KeyEvent.KEYCODE_VOLUME_UP || session==null || dead())return false;
        return session.key(key);
    }
    private void detach(){
        if(session!=null){session.close();session=null;}
    }
    void close(){
        ui.removeCallbacksAndMessages(null);
        try{
            if(activity!=null){
                ViewTreeObserver obs=activity.getWindow().getDecorView().getViewTreeObserver();
                if(obs.isAlive())obs.removeOnGlobalLayoutListener(layout);
            }
        }finally{detach();settings=null;activity=null;}
    }
    @Override public void haptic(WebView web){
        if(!dead())web.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }
    @Override public void event(String code){
        if(settings!=null && settings.optBoolean("diagnostics") && code.matches("[a-z_]{2,24}"))
            logger.accept("session."+code);
    }
}

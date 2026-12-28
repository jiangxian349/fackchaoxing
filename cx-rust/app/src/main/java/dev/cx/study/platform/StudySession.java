package dev.cx.study.platform;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.webkit.WebView;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.json.JSONObject;
import org.json.JSONTokener;

/** Android effects for the Rust session reducer. A session belongs to a single
 * foreground WebView. No JavaScriptInterface, shared file or app credential. */
public final class StudySession {
    public interface Sink {
        void haptic(WebView web);
        void event(String code);
    }

    private static final Handler UI=new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor WORKERS=new ThreadPoolExecutor(2,2,
            20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(2),new ThreadPoolExecutor.AbortPolicy());
    private static long serial;
    private final AnswerSource source;
    private final Sink sink;
    private final boolean enabled, vision, diagnostics;
    private final String url;
    private WebView web;
    private Run current;
    private long seen, down=-1;
    private boolean probing;
    private int cycle;

    public static boolean allowed(String url){
        try {
            return Engine.allowed(url);
        }catch(Exception|LinkageError e){return false;}
    }

    public StudySession(WebView target, JSONObject status, AnswerSource source, Sink sink) {
        this.web=target;
        this.url=target.getUrl();
        this.source=source;
        this.sink=sink;
        this.enabled=status.optBoolean("ok") && status.optBoolean("enabled") && allowed(url);
        this.vision=status.optBoolean("vision");
        this.diagnostics=status.optBoolean("diagnostics");
    }

    private boolean live() {
        try {
            return web!=null && enabled && web.isAttachedToWindow() && web.isShown()
                && web.hasWindowFocus() && url.equals(web.getUrl());
        } catch(RuntimeException e){return false;}
    }

    public boolean matches(WebView target) {
        return target!=null && web==target && live();
    }

    public void probe(Consumer<Boolean> done) {
        if(!live() || probing){done.accept(false);return;}
        int tick=++cycle;
        probing=true;
        try{
            web.evaluateJavascript(Native.probe(),value->{
                if(tick!=cycle)return;
                probing=false;
                boolean ready="true".equals(value)&&live();
                seen=ready?SystemClock.uptimeMillis():0;
                if(!ready&&current!=null)current.end("stale");
                done.accept(ready);
            });
            UI.postDelayed(()->{
                if(probing&&cycle==tick){cycle++;probing=false;seen=0;done.accept(false);}
            },2000);
        }catch(RuntimeException|LinkageError e){probing=false;seen=0;done.accept(false);}
    }

    public boolean key(KeyEvent key){
        if(key.getKeyCode()!=KeyEvent.KEYCODE_VOLUME_UP) return false;
        try{
            boolean ready=seen!=0 && SystemClock.uptimeMillis()-seen<2600 && live();
            boolean taken=down>=0 && down==key.getDownTime();
            JSONObject action=Engine.gesture(key, enabled, ready, taken);
            if(action.optBoolean("consume")){
                down=action.optBoolean("hold")?key.getDownTime():-1;
                if(action.optBoolean("trigger")){
                    // A dispatched toggle may still be pending in the page.
                    // Dropping it cannot cancel the page's own delayed handler.
                    if(current!=null && current.multiple && !current.committed)current.queued=true;
                    else {
                        if(current!=null)current.end("superseded");
                        current=new Run();
                        current.start(null);
                    }
                }
                return true;
            }
        }catch(Exception|LinkageError e){down=-1;}
        return false;
    }

    public void close(){
        seen=0;down=-1;cycle++;probing=false;
        if(current!=null)current.end("closed");
        web=null;
    }

    private final class Run implements Runnable {
        final String id=UUID.randomUUID().toString();
        final String seq=Long.toString(serial=Math.max(serial+1,SystemClock.elapsedRealtimeNanos()/1000));
        final Runnable timeout=()->end("timeout");
        boolean committed,multiple,queued,pulsed;
        volatile boolean stopped;
        JSONObject page,result;
        void start(String prev) throws Exception {
            UI.postDelayed(timeout,100000);
            sink.event("start");
            eval(new JSONObject().put("phase","start").put("vision",vision).put("prev",prev),raw->{
                JSONObject envelope=raw instanceof JSONObject?(JSONObject)raw:null;
                JSONObject state=new JSONObject().put("phase","start").put("signal",
                    envelope==null?String.valueOf(raw):"ready");
                JSONObject action=Engine.step(state);
                if(!action.optBoolean("ok")){end(action.optString("error"));return;}
                if(envelope==null || !"resolve".equals(action.optString("phase"))){end("invalid");return;}
                if(diagnostics){
                    // Only log fixed stage names. Never copy page data into the log.
                    switch(envelope.optString("source")){
                        case "timu":sink.event("stem_timu");break;
                        case "stem":sink.event("stem_container");break;
                        case "named":sink.event("stem_named");break;
                        case "body":sink.event("stem_body");break;
                        case "photo":sink.event("stem_image");break;
                    }
                    if(envelope.optBoolean("skippedHeading"))sink.event("skipped_heading");
                }
                page=envelope.getJSONObject("page");
                if(page.toString().length()>345000){end("length");return;}
                sink.event("resolve");
                try{WORKERS.execute(this);}
                catch(RejectedExecutionException e){end("busy");}
            });
        }
        @Override public void run(){
            if(stopped)return;
            try{
                JSONObject reply=source.resolve(page, id);
                page=null;
                UI.post(()->{
                    if(!active())return;
                    if(reply==null || !reply.optBoolean("ok") || !id.equals(reply.optString("id"))){
                        end(reply==null?"bridge":reply.optString("error","bridge"));
                        return;
                    }
                    result=reply;
                    try{
                        sink.event("apply");
                        apply(new JSONObject().put("phase","apply"));
                    }catch(Exception|LinkageError e){end("invalid");}
                });
            }catch(java.io.IOException e){
                String code="changed".equals(e.getMessage())?"changed":"storage";
                UI.post(()->end(code));
            }catch(Exception|LinkageError e){UI.post(()->end("bridge"));}
        }
        boolean active(){
            if(stopped||current!=this)return false;
            if(!live()){end("closed");return false;}
            return true;
        }
        void eval(JSONObject command, Reply callback){
            if(!active())return;
            try {
                web.evaluateJavascript(Native.script(command.put("seq",seq)),raw->{
                    if(!active())return;
                    try{
                        if(raw==null||raw.length()>700000){end("length");return;}
                        callback.accept(new JSONTokener(raw).nextValue());
                    }catch(Exception|LinkageError e){end("invalid");}
                });
            }catch(Exception|LinkageError e){end("invalid");}
        }
        void apply(JSONObject state) throws Exception{
            JSONObject action=result.getJSONObject("action");
            multiple="multiple".equals(action.optString("kind"));
            eval(new JSONObject().put("phase","apply").put("action",action),raw->step(state,raw));
        }
        void step(JSONObject state,Object raw) throws Exception{
            if(diagnostics && ("option_wait".equals(raw)||"option_touch".equals(raw)||"option_click".equals(raw)))
                sink.event((String)raw);
            state.put("signal",String.valueOf(raw)).put("haptic",result.optBoolean("haptic"))
                .put("next",result.optBoolean("next")).put("multiple",multiple);
            JSONObject effect=Engine.step(state);
            if(!effect.optBoolean("ok")){end(effect.optString("error"));return;}
            switch(effect.getString("phase")){
                case "apply":
                case "check":
                    UI.postDelayed(()->{
                        if(!active())return;
                        try{
                            if("apply".equals(effect.getString("phase")))apply(effect);
                            else eval(new JSONObject().put("phase","check"),v->step(effect,v));
                        }catch(Exception|LinkageError e){end("invalid");}
                    },effect.getLong("delay"));
                    break;
                case "commit":
                    if(committed)return;
                    boolean confirmed=effect.getBoolean("confirmed");
                    committed=true;
                    if(!pulsed&&effect.optBoolean("haptic")){
                        try{sink.haptic(web);pulsed=true;}catch(RuntimeException ignored){}
                    }
                    if(queued&&confirmed){
                        // Keep the binding until the next read verifies the original
                        // question and both confirmed samples in one WebView call.
                        stopped=true;
                        UI.removeCallbacks(timeout);
                        current=new Run();
                        current.pulsed=pulsed;
                        current.start(seq);
                    }else if(effect.optBoolean("next")){
                        UI.postDelayed(()->{
                            if(!active())return;
                            String prefix=confirmed?"":"unconfirmed_";
                            try{eval(new JSONObject().put("phase","next").put("unconfirmed",!confirmed),
                                    v->end(prefix+("advanced".equals(v)?"advanced":"next_failed")));}
                            catch(Exception e){end(prefix+"next_failed");}
                        },effect.getLong("delay"));
                    }else end(confirmed?"confirmed":"unconfirmed");
                    break;
                default:end("invalid");
            }
        }
        void end(String code){
            if(stopped)return;
            stopped=true;
            WORKERS.remove(this);
            UI.removeCallbacks(timeout);
            if(current!=this)return;
            current=null;
            try{
                if(web!=null && web.isAttachedToWindow() && url.equals(web.getUrl()))
                    web.evaluateJavascript(Native.script(new JSONObject().put("phase","drop").put("seq",seq)),null);
            }catch(Exception|LinkageError ignored){}
            sink.event(code);
        }
    }
    private interface Reply { void accept(Object value) throws Exception; }
}

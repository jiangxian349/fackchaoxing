package dev.cx.study.lab;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.webkit.*;
import dev.cx.study.platform.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.*;

/** Lab flavor exclusively. All test data originates in this APK. It takes
 * no URI, path, command, account, endpoint or answer from its caller. */
public final class ProbeActivity extends Activity {
    private static final String TAG="CxStudyLab";
    private static final String TITLE="仅限本地的合成练习题";
    private final String run=Long.toHexString(SystemClock.elapsedRealtimeNanos());
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final List<Item> items=new ArrayList<>();
    private final CountDownLatch releaseWorkers=new CountDownLatch(1);
    private final class Item implements AnswerSource, StudySession.Sink {
        final String name,kind,end;
        final int count;
        final AtomicInteger calls=new AtomicInteger();
        int pulses, round, waits, fallbackClicks;
        volatile boolean mismatch;
        Item(String test,String kind,int n,String end){
            name=test;this.kind=kind;count=n;this.end=end;
        }
        boolean is(String... list){return Arrays.asList(list).contains(name);}
        boolean queued(){return is("mobile_multi_repeat_delay","mobile_multi_change_delay");}
        boolean clickNext(){return is("mobile_multi_next_click","mobile_multi_revert_click");}
        boolean repeat(){return is("again","again_fill","again_empty","again_frame");}
        boolean frame(){return name.startsWith("frame")||is("again_frame");}
        boolean mobile(){return name.startsWith("mobile_");}
        boolean typed(){return is("frame_timu","stem_code","empty_array","heading_only","plain_code","typed_single","typed_judge");}
        boolean skippedHeading;
        String stemSource="";
        String expectedTitle(){
            if(typed()&&kind.equals("fill"))
                return TITLE+"\ndef run():\n    return read_value("+String.join(", ",Collections.nCopies(count,"_____"))+")";
            return TITLE;
        }
        boolean move(){return is("next","next_submit","next_unsafe","ignored_submit","ignored_unsafe","ignored_card")||clickNext();}
        String value(int i,int iteration){
            if(is("literal"))return i==0?"<span>测试</span>":i==1?"01.00":"X\\Y";
            return String.format(Locale.ROOT,"%02d-%02d",iteration,i);
        }
        JSONArray values(int iteration) {
            JSONArray arr=new JSONArray();
            for(int i=0;i<count-(is("partial")?1:0);i++)arr.put(value(i,iteration));
            return arr;
        }
        Object fixture(int iteration){
            switch(kind){
                case "multiple":return clickNext()?"AB":is("mobile_multi_change_delay")&&iteration==2?"ABC":"AC";
                case "judge":return is("mobile_judge_false")?"错误":"正确";
                case "text":return "12.00";
                case "fill":return values(iteration);
                default:return repeat()&&iteration==2?"C":"A";
            }
        }
        @Override public JSONObject resolve(JSONObject page, String id) throws Exception {
            int iteration=calls.incrementAndGet();
            String raw=page.toString();
            mismatch=!kind.equals(page.getString("kind")) || !expectedTitle().equals(page.getString("title")) ||
                (kind.equals("fill")&&count!=page.getInt("blanks"))||raw.contains("untouched")||
                raw.contains("手动")||raw.contains("填过的值");
            if(is("switch","remove","during_card","during_paper","frame_edit","edit")){
                CountDownLatch done=new CountDownLatch(1);
                ui.post(()->web.evaluateJavascript("returned()",v->done.countDown()));
                if(!done.await(3,TimeUnit.SECONDS))throw new IOException();
            }
            if(is("rapid")&&iteration==1)Thread.sleep(600);
            if(is("rapid")&&iteration==2)Thread.sleep(50);
            if(is("burst") && iteration<=2){
                ui.post(()->press(this));
                if(!releaseWorkers.await(5,TimeUnit.SECONDS))throw new IOException();
            }
            Object response=(is("rapid")&&iteration==2 || is("burst")&&iteration==3)?"C":fixture(iteration);
            if(typed())response=new JSONObject().put("answers",is("empty_array")?new JSONArray():
                response instanceof JSONArray?response:new JSONArray().put(response)).toString();
            JSONObject r=Engine.selfTest(page, response);
            if(is("wrong_id"))return r.put("id","different");
            if(is("mute","ignored_mute"))r.put("haptic",false);
            if(move() || queued()&&iteration==1)r.put("next",true);
            return r.put("id",id);
        }
        @Override public void haptic(WebView w){
            pulses++;
            if(is("ignored_card"))w.evaluateJavascript(
                "q('main').insertAdjacentHTML('beforeend','<div role=dialog>答题卡</div>')",null);
            // Exercise the same Android API. Hardware feedback follows system settings.
            if(is("single"))w.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        @Override public void event(String result){
            if("option_wait".equals(result)){
                waits++;
                if(name.endsWith("_wait"))web.evaluateJavascript("q('#cover').remove()",null);
                if(is("mobile_switch"))web.evaluateJavascript("q('h2').textContent='另一题';q('#cover').remove()",null);
                return;
            }
            if("option_touch".equals(result)){
                if(queued()&&round==1){press(this);press(this);}
                if(name.endsWith("_card"))web.evaluateJavascript(
                    "q('main').insertAdjacentHTML('beforeend','<div role=dialog>答题卡</div>')",null);
                return;
            }
            if("option_click".equals(result)){fallbackClicks++;return;}
            if(result.startsWith("stem_")){stemSource=result;return;}
            if("skipped_heading".equals(result)){skippedHeading=true;return;}
            if(this!=current || isStopped || Arrays.asList("start","apply","closed","superseded").contains(result))return;
            if("resolve".equals(result)){
                if(is("rapid")&&round==1)ui.postDelayed(()->press(this),50);
                if(is("burst") && round>=3){
                    if(round<5)ui.post(()->press(this));
                    else ui.post(releaseWorkers::countDown);
                }
                return;
            }
            if(repeat()&&round==1&&"confirmed".equals(result)){
                if(is("again_empty","again_frame"))web.evaluateJavascript("edit()",v->press(this));else press(this);
                return;
            }
            ui.postDelayed(()->{
                if(this!=current||isStopped)return;
                web.evaluateJavascript("read()",data->{
                    try{verify(result,new JSONObject(data));}
                    catch(Exception e){finishCase(this,false,"assertion_error");}
                });
            },is("rapid")?750:125);
        }
        void verify(String result,JSONObject state)throws Exception {
            int rounds=repeat()?2:1;
            boolean ok=!mismatch && end.equals(result) && state.getInt("submits")==0 &&
                state.getString("note").equals("untouched") && state.getString("location").isEmpty();
            boolean wrote=isFinal(end);
            boolean completed=wrote||end.startsWith("unconfirmed");
            if(repeat())ok&=calls.get()==2;
            if(is("heading_only"))ok&=calls.get()==0 && stemSource.isEmpty();
            else if(typed()){
                String from=is("stem_code")?"stem_container":is("plain_code")?"stem_body":"stem_timu";
                ok&=calls.get()==1&&skippedHeading&&from.equals(stemSource);
            }
            if(is("empty_array"))ok&="填过的值".equals(state.getJSONArray("fields").getString(0));
            ok&=pulses==((completed||queued())&&!is("mute","ignored_mute")&&!kind.equals("fill")&&!kind.equals("text")?rounds:0);
            if(is("burst"))ok&=round==5 && calls.get()==3;
            if(queued())ok&=round==3;
            ok&=state.getInt("moves")== (end.endsWith("advanced")?1:0);
            if(name.startsWith("ignored"))ok&=state.getInt("clicks")==1 && "B".equals(state.getString("chosen"));
            if(is("rapid"))ok&=calls.get()==2;
            if(is("switch","remove","during_card","during_paper","submit_option","link_option","wrong_id"))
                ok&=state.getInt("clicks")==0;
            if(!wrote && kind.equals("fill"))ok&=state.getInt("writes")==0;
            if(wrote && kind.equals("fill")){
                JSONArray expected=values(rounds);
                ok&=expected.toString().equals(state.getJSONArray("fields").toString());
                JSONArray mirrors=state.getJSONArray("mirrors");
                if(frame()&&!is("frame_alone")){
                    ok&=expected.toString().equals(mirrors.toString());
                    JSONArray events=state.getJSONArray("mirrorEvents");
                    String expectedEvents="icb"+(repeat()?"icb":"");
                    for(int i=0;i<count;i++)ok&=expectedEvents.equals(events.getString(i));
                }
                if(is("frame_mobile","again_frame","frame_edit"))ok&=state.getInt("notifications")==count;
            }else if(wrote && kind.equals("text"))ok&="12.00".equals(state.getJSONArray("fields").getString(0));
            else if(wrote||queued()){
                String chosen="multiple".equals(kind)?(clickNext()?"AB":is("mobile_multi_change_delay")?"ABC":"AC"):
                    "judge".equals(kind)?(is("mobile_judge_false")?"A":"B"):is("rapid","again","burst")?"C":"A";
                ok&=chosen.equals(state.getString("chosen"));
                String hidden="judge".equals(kind)?String.valueOf(chosen.equals("B")):
                    is("mobile_multi_order")?"CA":is("mobile_multi_comma")?"C,A":chosen;
                ok&=hidden.equals(state.getString("hidden"));
            }
            if("same".equals(end))ok&=state.getInt("clicks")==0;
            if(mobile()){
                int expectedTouches=name.endsWith("_blocked")||is("mobile_switch","mobile_multi_same")?0:
                    !kind.equals("multiple")||clickNext()||is("mobile_multi_off","mobile_multi_card")?1:
                    is("mobile_multi_partial","mobile_multi_empty")?2:is("mobile_multi_change_delay")?4:3;
                int expectedClicks=name.endsWith("_click")?expectedTouches:0;
                int expectedPaints=is("mobile_card","mobile_disable")?0:is("mobile_multi_revert_click")?2:expectedTouches;
                if(is("mobile_multi_revert_click"))ok&="B".equals(state.getString("chosen"));
                ok&=calls.get()==(queued()?2:1) && state.getInt("touches")==expectedTouches &&
                    state.getInt("ends")== (is("mobile_disable","mobile_multi_start")?0:expectedTouches) &&
                    state.getInt("paints")==expectedPaints &&
                    state.getInt("clicks")==expectedClicks && fallbackClicks==expectedClicks &&
                    waits==(name.endsWith("_blocked")?6:name.endsWith("_wait")||is("mobile_switch")?1:0);
                if(!wrote&&!queued()){
                    String hidden=is("mobile_multi_card")?"AB":is("mobile_multi_same")?"AC":
                        is("mobile_multi_duplicate")?"ACA":kind.equals("judge")?"false":"B";
                    ok&=hidden.equals(state.getString("hidden"));
                }
            }
            String debug=result+" calls="+calls+" pulse="+pulses
                    +" shape="+!mismatch+" writes="+state.optInt("writes")
                    +(mobile()?" touches="+state.optInt("touches")+" ends="+state.optInt("ends")
                    +" clicks="+state.optInt("clicks")+" paints="+state.optInt("paints")+" waits="+waits:"");
            if(!ok && frame()){
                String seq=Long.toString(SystemClock.elapsedRealtimeNanos()/1000);
                String inspect=Native.script(new JSONObject().put("phase","start").put("seq",seq));
                String apply=Native.script(new JSONObject().put("phase","apply").put("seq",seq)
                    .put("action",new JSONObject().put("kind","fill").put("values",values(1))));
                String why=apply.replace("if (!textField(active,slot.body)) return 'fillblocked';",
                    "if (!textField(active,slot.body)) {window.problem=slot.number;return 'fillblocked';}");
                web.evaluateJavascript(inspect+";window.problem=-1;const outcome="+why+";"
                    +"[outcome,window.problem,innerHeight,Array.from(document.querySelectorAll('iframe')).map(f=>{"
                    +"const b=f.contentDocument.body,d=b.getBoundingClientRect(),r=f.getBoundingClientRect(),x=d.left+d.width/2,y=d.top+d.height/2;"
                    +"return [Math.round(r.top),Math.round(r.bottom),[x,y],b.contains(f.contentDocument.elementFromPoint(x,y)),"
                    +"document.elementFromPoint(r.left+x,Math.max(0,Math.min(innerHeight-1,r.top+y)))?.tagName]})]",
                    value->finishCase(this,false,debug+" dom="+value));
            }else finishCase(this,ok,debug);
        }
    }

    private static boolean isFinal(String end){return end.equals("confirmed")||end.equals("advanced")||end.equals("next_failed");}
    private WebView web;
    private StudySession session;
    private Item current;
    private String template;
    private int at, failures, total;
    private boolean isStopped;
    private final Runnable timeout=()->finishCase(current,false,"timeout");

    private void test(String name,String kind,int n,String end){items.add(new Item(name,kind,n,end));}
    private void select(String name,String end){test(name,"single",0,end);}
    private void suite(){
        test("frame_mobile","fill",10,"confirmed");
        test("frame_edge","fill",3,"confirmed");
        test("input_edge","fill",3,"confirmed");
        for(String name:new String[]{"single","plain","mute","marker","slow","again","rapid","nested_form"})
            select(name,"confirmed");
        test("multiple","multiple",0,"confirmed");
        test("judge","judge",0,"confirmed");
        test("text","text",1,"confirmed");
        select("next","advanced");
        for(String n:new String[]{"next_submit","next_unsafe"})select(n,"next_failed");
        for(String n:new String[]{"paper","two","card"})select(n,"native_volume");
        select("off","native_volume");
        select("same","same");
        select("wrong_id","bridge");
        for(String n:new String[]{"switch","remove"})select(n,"stale");
        select("during_card","covered");
        select("during_paper","paper");
        for(String n:new String[]{"no_hidden_change","nested_hidden","ignored","regress"})select(n,"unconfirmed");
        for(String n:new String[]{"submit_option","link_option"})select(n,"unavailable");
        for(int n:new int[]{1,2,3,5,6,9,15,23})test("inputs","fill",n,"confirmed");
        for(String n:new String[]{"mixed","by_id","editable","editable_empty","alternate_fields","quiz","long","literal","edit","again_fill","again_empty"})
            test(n,"fill",5,"confirmed");
        test("locked","fill",3,"fillreadonly");
        test("wrong_owner","fill",3,"fillbinding");
        test("partial","fill",4,"blank_count");
        for(int n:new int[]{1,2,3,5,6})test("frame_mobile","fill",n,"confirmed");
        for(String n:new String[]{"frame_draft","frame_edit","again_frame","frame_zero","frame_hidden","frame_long","frame_alone"})
            test(n,"fill",5,"confirmed");
        for(String n:new String[]{"frame_missing_editor","frame_set_error","frame_sync_error","frame_separate"})
            test(n,"fill",3,"confirmed");
        test("frame_locked","fill",3,"fillreadonly");
        test("frame_wrong_owner","fill",3,"fillbinding");
        test("frame_no_id","fill",2,"fillbinding");
        test("frame_timu","fill",5,"confirmed");
        test("frame_timu","fill",9,"confirmed");
        test("stem_code","fill",5,"confirmed");
        test("empty_array","fill",5,"empty");
        test("heading_only","fill",5,"missing_stem");
        test("plain_code","fill",3,"confirmed");
        test("typed_single","single",0,"confirmed");
        test("typed_judge","judge",0,"confirmed");
        for(String n:new String[]{"mobile_touch","mobile_click","mobile_native_click","mobile_delay","mobile_wait"})select(n,"confirmed");
        select("mobile_blocked","option_blocked");
        select("mobile_switch","stale");
        select("mobile_disable","stale");
        select("mobile_card","covered");
        select("mobile_split","unconfirmed");
        for(String n:new String[]{"multi","multi_empty","multi_partial","multi_off","multi_start","multi_alt",
                "multi_group","multi_order","multi_comma","multi_wait","multi_click","multi_native_click","multi_native_touch","multi_delay"})
            test("mobile_"+n,"multiple",0,"confirmed");
        test("mobile_multi_same","multiple",0,"same");
        test("mobile_multi_blocked","multiple",0,"option_blocked");
        test("mobile_multi_card","multiple",0,"covered");
        test("mobile_multi_split","multiple",0,"unconfirmed");
        test("mobile_multi_duplicate","multiple",0,"unconfirmed");
        for(String n:new String[]{"judge","judge_tf","judge_label","judge_name","judge_group",
                "judge_false","judge_wait","judge_click","judge_delay"})
            test("mobile_"+n,"judge",0,"confirmed");
        test("mobile_judge_split","judge",0,"unconfirmed");
        select("burst","confirmed");
        test("mobile_multi_slow_delay","multiple",0,"confirmed");
        test("mobile_multi_repeat_delay","multiple",0,"same");
        test("mobile_multi_change_delay","multiple",0,"confirmed");
        test("mobile_multi_next_click","multiple",0,"advanced");
        test("mobile_multi_revert_click","multiple",0,"unconfirmed_advanced");
        select("ignored_mute","unconfirmed");
        for(String n:new String[]{"ignored_submit","ignored_unsafe","ignored_card"})
            select(n,"unconfirmed_next_failed");
    }
    private void log(String s){Log.i(TAG,run+" "+s);}
    @Override @SuppressLint("SetJavaScriptEnabled") public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        suite();
        log("BEGIN count="+items.size());
        web=new WebView(this);
        web.getSettings().setBlockNetworkLoads(true);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebViewClient(new WebViewClient(){
            @Override public void onPageFinished(WebView view,String url){
                Item item=current;
                if(item==null||!url.equals(url()))return;
                try{
                    JSONObject spec=new JSONObject().put("test",item.is("again_frame")?"frame_repeat":item.name)
                        .put("kind",item.kind).put("count",item.count);
                    if(item.is("mobile_multi_slow_delay"))spec.put("delay",1650);
                    web.evaluateJavascript("display("+spec+")",v->ui.postDelayed(()->ready(item,0),95));
                }catch(Exception e){finishCase(item,false,"html");}
            }
        });
        setContentView(web);
        worker.execute(()->{
            try{
                try(InputStream in=getAssets().open("exercise.html");ByteArrayOutputStream out=new ByteArrayOutputStream()){
                    byte[] buf=new byte[4096];int n;
                    while((n=in.read(buf))!=-1)out.write(buf,0,n);
                    template=out.toString("UTF-8");
                }
                if(!routes() || !settings())throw new IOException();
                log("SETTINGS pass routes=5");
                ui.post(this::next);
            }catch(Exception|LinkageError e){log("END fail=1 stage=settings type="+e.getClass().getSimpleName());}
        });
    }

    private boolean routes() throws Exception {
        for(String[] item:new String[][]{
            {"auto","/relay","openai","/relay/v1/chat/completions"},
            {"auto","/relay/v1/messages","anthropic","/relay/v1/messages"},
            {"anthropic","/relay/v1","anthropic","/relay/v1/messages"},
            {"responses","/relay","responses","/relay/v1/responses"},
            {"responses","/custom","responses","/custom"}}){
            String domain="https://fixture.invalid";
            JSONObject cfg=new JSONObject().put("endpoint",domain+item[1]+"?q=omitted")
                .put("apiFormat",item[0]).put("apiFullUrl",item[1].equals("/custom"));
            JSONObject r=Engine.route(cfg);
            if(!item[2].equals(r.optString("format"))||!(domain+item[3]).equals(r.optString("endpoint")))return false;
        }
        return true;
    }

    private boolean settings() throws Exception{
        Store store=Store.get(this);
        JSONObject original=store.settings();
        JSONObject draft=store.settings();
        draft.put("model","fixture").put("endpoint","https://fixture.invalid")
                .put("ai",true).put("enabled",true).put("apiKey","synthetic-only");
        if(!original.toString().equals(store.settings().toString()))return false;
        try {
            store.save(draft);
            JSONObject status=store.status();
            if(!status.optBoolean("ok")||!status.optBoolean("enabled")||
                status.has("apiKey")||status.has("revision"))return false;
            store.save(draft.put("ai",false));
            return !store.status().optBoolean("enabled");
        }finally{store.save(original);}
    }
    private String url(){return "https://practice.chaoxing.com/offline/"+run+"/"+at;}
    private void next(){
        if(isStopped)return;
        if(at>=items.size()){
            log("END total="+total+" fail="+failures);
            return;
        }
        current=items.get(at++);
        ui.postDelayed(timeout,current.is("mobile_multi_click","mobile_multi_native_click")?20000:12500);
        web.loadDataWithBaseURL(url(),template,"text/html","UTF-8",url());
    }
    private void ready(Item it,int tries){
        if(isStopped||it!=current)return;
        web.evaluateJavascript("ready()",v->{
            if(isStopped||it!=current)return;
            try{
                if(!"true".equals(v)||!web.hasWindowFocus()){
                    if(tries<24){ui.postDelayed(()->ready(it,tries+1),120);return;}
                    finishCase(it,false,"display");return;
                }
                session=new StudySession(web,new JSONObject().put("enabled",!it.is("off")).put("ok",true)
                    .put("diagnostics",it.typed()||it.mobile()),it,it);
                session.probe(eligible->{
                    if(it!=current||isStopped)return;
                    if(it.end.equals("native_volume")){
                        boolean handled=keyPair(KeyEvent.KEYCODE_VOLUME_UP);
                        finishCase(it,!eligible&&!handled&&it.calls.get()==0,"native_volume");
                    }else if(!eligible){
                        String detail=" allowed="+StudySession.allowed(web.getUrl())+" live="+session.matches(web)
                            +" correctUrl="+url().equals(web.getUrl())+" expectedAllowed="+StudySession.allowed(url());
                        String inspect=Native.probe()
                            .replace("return count===1 && !blocked;", "return [count,blocked,document.visibilityState,document.querySelectorAll('li').length];")
                            .replace("catch(_){return false;}","catch(_){return _.name+' '+_.message;}");
                        web.evaluateJavascript(inspect,x->finishCase(it,false,"ineligible"+detail+" js="+x));
                    }
                    else press(it);
                });
            }catch(Exception|LinkageError e){finishCase(it,false,"setup");}
        });
    }
    private boolean keyPair(int code){
        long t=SystemClock.uptimeMillis();
        boolean down=session.key(new KeyEvent(t,t,KeyEvent.ACTION_DOWN,code,0));
        boolean repeat=session.key(new KeyEvent(t,t+1,KeyEvent.ACTION_DOWN,code,1));
        boolean up=session.key(new KeyEvent(t,t+2,KeyEvent.ACTION_UP,code,0));
        if(down!=repeat||down!=up)throw new IllegalStateException("pair");
        return down;
    }
    private void press(Item it){
        if(isStopped||it!=current)return;
        it.round++;
        try{
            if(keyPair(KeyEvent.KEYCODE_VOLUME_DOWN)||!keyPair(KeyEvent.KEYCODE_VOLUME_UP))finishCase(it,false,"key");
        }catch(Exception e){finishCase(it,false,"pair");}
    }
    private void finishCase(Item it,boolean ok,String result){
        if(isStopped||it!=current||it==null)return;
        ui.removeCallbacks(timeout);
        total++;
        if(!ok)failures++;
        log("CASE "+at+" "+it.name+" "+it.count+" "+(ok?"PASS":"FAIL")+" expected="+it.end+" actual="+result);
        current=null;
        if(session!=null){session.close();session=null;}
        ui.postDelayed(this::next,45);
    }
    @Override public void onDestroy(){
        isStopped=true;
        ui.removeCallbacksAndMessages(null);
        if(session!=null)session.close();
        worker.shutdownNow();
        web.destroy();
        super.onDestroy();
    }
}

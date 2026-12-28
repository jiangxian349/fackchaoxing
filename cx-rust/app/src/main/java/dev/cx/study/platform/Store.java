package dev.cx.study.platform;

import android.content.Context;
import android.os.Looper;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import org.json.JSONObject;

/** Owns the encrypted settings. A save replaces the immutable request snapshot. */
public final class Store implements AnswerSource {
    private final File base,settings;
    private JSONObject config;
    private static volatile Store current;

    public static Store get(Context context) {
        Store s=current;
        if(s==null)synchronized(Store.class){
            if(current==null)current=new Store(context.getApplicationContext());
            s=current;
        }
        return s;
    }
    private Store(Context context) {
        base=new File(context.getNoBackupFilesDir(),"cx-study-v3");
        settings=new File(base,"settings");
    }
    private void worker() throws IOException {
        if(Looper.myLooper()==Looper.getMainLooper())throw new IOException("thread");
        if(!base.isDirectory()&&!base.mkdirs()&&!base.isDirectory())throw new IOException("STORAGE");
    }
    // Read under the store lock. Saves replace the snapshot and only callers
    // outside the store receive a mutable copy.
    private JSONObject snapshot() throws Exception {
        worker();
        if(config==null){
            if(AndroidVault.present(settings)){
                byte[] data=AndroidVault.read(settings);
                try {config=Engine.validate(new JSONObject(Native.string(data)));}
                finally {Arrays.fill(data,(byte)0);}
            }else{config=Engine.defaults();}
        }
        return config;
    }
    public synchronized JSONObject settings() throws Exception {
        return new JSONObject(snapshot().toString());
    }
    public synchronized JSONObject save(JSONObject value)throws Exception {
        worker();
        JSONObject normalized=Engine.validate(value);
        byte[] data=Native.utf8(normalized.toString());
        try { AndroidVault.write(settings,data); }
        finally {Arrays.fill(data,(byte)0);}
        config=normalized;
        return new JSONObject(normalized.toString());
    }
    public synchronized JSONObject status() throws Exception {
        return Engine.status(snapshot());
    }
    @Override public JSONObject resolve(JSONObject page, String id) throws Exception {
        JSONObject active;
        synchronized(this){active=snapshot();}
        JSONObject result=Engine.resolve(page,id,active);
        // Drop results from an obsolete configuration without holding a lock during I/O.
        synchronized(this){
            if(active!=config)throw new IOException("changed");
        }
        return result;
    }
}

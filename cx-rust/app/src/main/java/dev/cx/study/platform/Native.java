package dev.cx.study.platform;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.json.JSONException;
import org.json.JSONObject;

/** Android JNI boundary. Engine input and output use UTF-8, including supplementary characters. */
public final class Native {
    private Native() {}
    static { System.loadLibrary("cxstudy"); }
    private static native byte[] engine(byte[] request);
    private static native byte[] pageScript(boolean probe);
    private static final class Web {
        static final String BODY=string(pageScript(false)), PROBE=string(pageScript(true));
    }
    public static String probe(){return Web.PROBE;}
    public static String script(JSONObject command){
        return Web.BODY+"("+command.toString().replace("\u2028","\\u2028").replace("\u2029","\\u2029")+")";
    }

    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    static String string(byte[] s) { return new String(s,StandardCharsets.UTF_8); }
    static JSONObject run(JSONObject message) throws JSONException {
        byte[] input=utf8(message.toString()),output=null;
        try {
            output=engine(input);
            if(output==null) throw new JSONException("engine");
            return new JSONObject(string(output));
        } finally {
            Arrays.fill(input,(byte)0);
            if(output!=null) Arrays.fill(output,(byte)0);
        }
    }
}

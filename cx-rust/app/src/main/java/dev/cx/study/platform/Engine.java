package dev.cx.study.platform;

import android.view.KeyEvent;
import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Single owner of the Rust JSON protocol. Model calls run on a worker.
 * Session replies keep their error codes for the reducer and diagnostics. */
public final class Engine {
    private Engine() {}

    private static JSONObject op(String name) throws JSONException {
        return new JSONObject().put("op", name);
    }

    private static JSONObject checked(JSONObject input) throws JSONException, IOException {
        JSONObject result = Native.run(input);
        if (!result.optBoolean("ok")) throw new IOException(result.optString("error", "bridge"));
        return result;
    }

    static JSONObject defaults() throws Exception {
        return checked(op("defaults")).getJSONObject("config");
    }

    static JSONObject validate(JSONObject config) throws Exception {
        return checked(op("validate").put("config", config)).getJSONObject("config");
    }

    static JSONObject status(JSONObject config) throws Exception {
        return checked(op("status").put("config", config));
    }

    public static JSONArray models(JSONObject config) throws Exception {
        return checked(op("models").put("config", config)).getJSONArray("models");
    }

    public static JSONObject route(JSONObject config) throws Exception {
        return checked(op("route").put("config", config));
    }

    public static void probe(JSONObject config) throws Exception {
        checked(op("probe").put("config", config));
    }

    public static void probeFill(JSONObject config) throws Exception {
        checked(op("probeFill").put("config", config));
    }

    public static JSONObject selfTest(JSONObject page, Object fixture) throws JSONException {
        return Native.run(op("selfTest").put("page", page).put("fixture", fixture));
    }

    static JSONObject resolve(JSONObject page, String id, JSONObject config) throws JSONException {
        return Native.run(op("resolve").put("id", id).put("page", page).put("config", config));
    }

    static boolean allowed(String url) throws JSONException {
        return url != null && Native.run(op("origin").put("url", url)).optBoolean("allow");
    }

    static JSONObject gesture(KeyEvent key, boolean enabled, boolean ready, boolean taken)
            throws JSONException {
        return Native.run(op("gesture").put("enabled", enabled).put("code", key.getKeyCode())
                .put("action", key.getAction()).put("repeat", key.getRepeatCount())
                .put("page", ready).put("taken", taken));
    }

    static JSONObject step(JSONObject state) throws JSONException {
        return Native.run(state.put("op", "step"));
    }
}

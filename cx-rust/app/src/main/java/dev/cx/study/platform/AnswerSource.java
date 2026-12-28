package dev.cx.study.platform;

import org.json.JSONObject;

/** Synchronous worker-thread boundary shared by Store and the offline fixture. */
public interface AnswerSource {
    JSONObject resolve(JSONObject page, String id) throws Exception;
}

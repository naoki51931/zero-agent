package com.zeroagent.app.openrouter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

/** JVM characterization only. Mirrors createPlan after HTTP success, before any UI. */
public class InitialPlanEnvelopeTest {
    private static String extract(String text) throws JSONException {
        return new JSONObject(text).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content");
    }

    private static String envelope(String contentJson, String reason) {
        return "{\"choices\":[{\"message\":{\"content\":" + contentJson
                + "},\"finish_reason\":\"" + reason + "\"}]}";
    }

    private static final String PLAN = "企画の理解\n1. 架空の展示のテーマを決める";
    private static final String BODY = envelope(JSONObject.quote(PLAN), "stop");

    @Test public void preservesProseAndEmptyContent() throws JSONException {
        assertEquals(PLAN, extract(BODY));
        assertEquals("", extract(envelope("\"\"", "stop")));
        assertThrows(JSONException.class, () -> extract(""));
    }

    @Test public void onlyLeadingNoiseFailsOnJvm() throws JSONException {
        assertThrows(JSONException.class, () -> extract("前置き" + BODY));
        assertEquals(PLAN, extract(BODY + "後書き"));
        assertEquals(PLAN, extract(BODY + envelope("\"別案\"", "stop")));
    }

    @Test public void missingContentAndNumericContentFailOnJvm() throws JSONException {
        assertThrows(JSONException.class, () -> extract("{\"choices\":[{\"message\":{}}]}"));
        assertThrows(JSONException.class, () -> extract(envelope("42", "stop")));
    }

    @Test public void distinguishesBrokenEnvelopeFromLengthLimitedText() throws JSONException {
        assertThrows(JSONException.class, () -> extract(BODY.substring(0, BODY.length() - 1)));
        assertEquals("企画の途", extract(envelope("\"企画の途\"", "length")));
    }
}

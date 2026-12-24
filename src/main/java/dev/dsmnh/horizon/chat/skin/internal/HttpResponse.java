package dev.dsmnh.horizon.chat.skin.internal;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** 一次 HTTP 响应的最小信息。 */
public final class HttpResponse {

    public final int status;
    public final byte[] body;
    public final Map<String, String> headers;

    public HttpResponse(int status, byte[] body, Map<String, String> headers) {
        this.status = status;
        this.body = body == null ? new byte[0] : body;
        this.headers = headers == null ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new HashMap<String, String>(headers));
    }

    public String header(String name) {
        if (name == null) return null;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (name.equalsIgnoreCase(e.getKey())) return e.getValue();
        }
        return null;
    }
}

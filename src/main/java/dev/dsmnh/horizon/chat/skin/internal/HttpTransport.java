package dev.dsmnh.horizon.chat.skin.internal;

import java.io.IOException;
import java.util.Map;

/** 可替换的 HTTP 传输接口，便于单元测试使用固定响应。 */
public interface HttpTransport {

    HttpResponse get(String url, Map<String, String> headers, int maxBytes) throws IOException;
}

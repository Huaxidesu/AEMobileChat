package com.huaxidesu.gtnchat.skin.internal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** 基于 HttpURLConnection 的轻量传输实现，限制响应大小与重定向次数。 */
public final class UrlConnectionTransport implements HttpTransport {

    private static final int MAX_REDIRECTS = 3;
    private final int connectTimeout;
    private final int readTimeout;

    public UrlConnectionTransport(int connectTimeout, int readTimeout) {
        this.connectTimeout = connectTimeout;
        this.readTimeout = readTimeout;
    }

    @Override
    public HttpResponse get(String url, Map<String, String> headers, int maxBytes) throws IOException {
        String current = url;
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            URLConnection raw = new URL(current).openConnection();
            if (!(raw instanceof HttpURLConnection)) throw new IOException("unsupported protocol: " + current);
            HttpURLConnection conn = (HttpURLConnection) raw;
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(connectTimeout);
            conn.setReadTimeout(readTimeout);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept-Encoding", "gzip");
            conn.setRequestProperty("User-Agent", "AEMobileChat/SkinCache");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            int status = conn.getResponseCode();
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || redirect == MAX_REDIRECTS) throw new IOException("too many redirects");
                URL next = new URL(new URL(current), location);
                String protocol = next.getProtocol();
                if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
                    throw new IOException("unsupported redirect protocol");
                }
                current = next.toString();
                continue;
            }
            Map<String, String> responseHeaders = new HashMap<String, String>();
            for (Map.Entry<String, java.util.List<String>> e : conn.getHeaderFields().entrySet()) {
                if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty()) {
                    responseHeaders.put(e.getKey(), e.getValue().get(0));
                }
            }
            byte[] body = new byte[0];
            if (status >= 200 && status < 300 && status != 204) {
                InputStream in = conn.getInputStream();
                if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) in = new GZIPInputStream(in);
                body = readLimited(in, maxBytes);
                in.close();
            }
            conn.disconnect();
            return new HttpResponse(status, body, responseHeaders);
        }
        throw new IOException("too many redirects");
    }

    private static byte[] readLimited(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buffer)) >= 0) {
            total += n;
            if (total > maxBytes) throw new IOException("response exceeds limit");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}

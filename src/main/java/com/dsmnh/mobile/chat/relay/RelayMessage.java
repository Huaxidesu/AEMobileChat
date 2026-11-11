package com.dsmnh.mobile.chat.relay;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 节点平面 chat.relay 载荷（契约 1.6.0 §8.3、登记表 §4.5）。
 * 仅承载公屏四字段；文本按后端 BAD_TEXT 边界裁剪，避免投递被拒。
 */
public final class RelayMessage {

    public static final String CHANNEL_PUBLIC = "public";
    /** 后端 text() 的 UTF-16 长度上限，超过即 BAD_TEXT */
    private static final int MAX_TEXT = 500;

    private final String channel;
    private final String from;
    private final String text;
    private final String srv;

    private RelayMessage(String channel, String from, String text, String srv) {
        this.channel = channel;
        this.from = from == null ? "" : from;
        this.text = text == null ? "" : sanitize(text);
        this.srv = srv == null ? "" : srv;
    }

    /** 构造公屏载荷；from 为玩家 UUID 字符串，srv 为子服显示名。 */
    public static RelayMessage publicMessage(String from, String text, String srv) {
        return new RelayMessage(CHANNEL_PUBLIC, from, text, srv);
    }

    /** 节点平面 REQ 的参数表，键顺序与登记表 §4.5 一致。 */
    public Map<String, String> params() {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("channel", channel);
        p.put("from", from);
        p.put("text", text);
        p.put("srv", srv);
        return p;
    }

    public String channel() {
        return channel;
    }

    public String from() {
        return from;
    }

    public String text() {
        return text;
    }

    public String srv() {
        return srv;
    }

    /** JSON 形式，仅用于日志与联调核对；转义按 JSON 字符串规则。 */
    public String toJson() {
        StringBuilder sb = new StringBuilder(96);
        sb.append('{');
        appendField(sb, "channel", channel, true);
        appendField(sb, "from", from, true);
        appendField(sb, "text", text, true);
        appendField(sb, "srv", srv, false);
        sb.append('}');
        return sb.toString();
    }

    private static void appendField(StringBuilder sb, String key, String value, boolean comma) {
        sb.append('"').append(key).append("\":");
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append("\\u");
                        String hex = Integer.toHexString(c);
                        for (int k = hex.length(); k < 4; k++) sb.append('0');
                        sb.append(hex);
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        if (comma) sb.append(',');
    }

    /** 后端拒绝 § 与控制字符且限长；按整码点追加，避免产生孤立代理对。 */
    private static String sanitize(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        int units = 0;
        for (int i = 0; i < raw.length(); ) {
            int cp = raw.codePointAt(i);
            int width = Character.charCount(cp);
            if (units + width > MAX_TEXT) break;
            if (cp != 0xA7 && cp >= 0x20 && cp != 0x7f) {
                sb.appendCodePoint(cp);
            }
            units += width;
            i += width;
        }
        return sb.toString();
    }
}

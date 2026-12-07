package com.dsmnh.mobile.chat.relay;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 节点平面 chat.relay 载荷（契约 1.6.0 §8.3、登记表 §4.5；1.6.5 追加 {@code teamSource}，
 * 1.6.7 再追加 {@code world} / {@code dim} / {@code voltage}）。
 * 仅承载公屏四字段，文本按后端 BAD_TEXT 边界裁剪，避免投递被拒。
 */
public final class RelayMessage {

    public static final String CHANNEL_PUBLIC = "public";
    /** 后端 text() 的 UTF-16 长度上限，超过即 BAD_TEXT */
    private static final int MAX_TEXT = 500;

    /** 队伍颜色缺省码：取不到队伍时也给出一个可用值 */
    private static final String DEFAULT_TEAM_COLOR = "b";
    /** 队伍名上限，避免载荷被无关长串撑大 */
    private static final int MAX_TEAM = 32;
    /** 队伍来源：官方队伍（GTNHLib） */
    public static final String TEAM_OFFICIAL = "official";
    /** 队伍来源：ServerUtilities */
    public static final String TEAM_SU = "su";
    /** 世界显示名上限，与后端清洗规则一致（登记表 §4.5） */
    private static final int MAX_WORLD = 32;
    /** 维度标识上限，与后端清洗规则一致 */
    private static final int MAX_DIM = 16;
    /** 电压档位上限，与后端清洗规则一致 */
    private static final int MAX_VOLTAGE = 16;

    private final String channel;
    private final String from;
    private final String text;
    private final String srv;
    private final String team;
    private final String teamColor;
    private final String teamSource;
    private final String world;
    private final String dim;
    private final String voltage;

    private RelayMessage(String channel, String from, String text, String srv,
                         String team, String teamColor, String teamSource,
                         String world, String dim, String voltage) {
        this.channel = channel;
        this.from = from == null ? "" : from;
        this.text = text == null ? "" : sanitize(text);
        this.srv = srv == null ? "" : srv;
        this.team = sanitizeTeam(team);
        this.teamColor = sanitizeColor(teamColor);
        this.teamSource = sanitizeSource(teamSource);
        this.world = truncate(sanitize(world), MAX_WORLD);
        this.dim = sanitizeDim(dim);
        // 电压档位形如 §eHV。后端的清洗会去掉 §，接收端的 {voltage} 占位符又把 & 还原成 §，
        // 因此这里统一写成 &eHV：既不被后端抹掉颜色位，也不把 § 带进 JSON 载荷。
        this.voltage = truncate(sanitize(voltage == null ? "" : voltage.replace('\u00a7', '&')), MAX_VOLTAGE);
    }

    /** 构造公屏载荷；from 为玩家 UUID 字符串，srv 为子服显示名。 */
    public static RelayMessage publicMessage(String from, String text, String srv) {
        return new RelayMessage(CHANNEL_PUBLIC, from, text, srv, "", "", "", "", "", "");
    }

    /**
     * 构造带队伍标签的公屏载荷（1.6.4 尾部追加）。
     * team 为空时载荷仍只含四字段，旧后端不受影响。
     */
    public static RelayMessage publicMessage(String from, String text, String srv,
                                             String team, String teamColor) {
        return new RelayMessage(CHANNEL_PUBLIC, from, text, srv, team, teamColor, "", "", "", "");
    }

    /**
     * 构造带队伍来源的公屏载荷（1.6.5 尾部追加 {@code teamSource}）。
     * 来源只接受 {@code official} / {@code su}，其他值视为不携带。
     */
    public static RelayMessage publicMessage(String from, String text, String srv,
                                             String team, String teamColor, String teamSource) {
        return new RelayMessage(CHANNEL_PUBLIC, from, text, srv, team, teamColor, teamSource, "", "", "");
    }

    /**
     * 构造带跨服渲染信息的公屏载荷（1.6.7 尾部追加 {@code world} / {@code dim} / {@code voltage}）。
     * 三者任一项为空时载荷里不出现该键，旧接收端读到 1.6.6 的形态，不受影响。
     *
     * @param world   世界显示名（纯文本）
     * @param dim     维度标识（整数或 {@code DIM-1} 之类的字符串）
     * @param voltage 电压档位文本；{@code §} 会写成 {@code &}，见构造器注释
     */
    public static RelayMessage publicMessage(String from, String text, String srv,
                                             String team, String teamColor, String teamSource,
                                             String world, String dim, String voltage) {
        return new RelayMessage(CHANNEL_PUBLIC, from, text, srv, team, teamColor, teamSource,
            world, dim, voltage);
    }

    /** 节点平面 REQ 的参数表，键顺序与登记表 §4.5 一致。 */
    public Map<String, String> params() {
        Map<String, String> p = new LinkedHashMap<String, String>();
        p.put("channel", channel);
        p.put("from", from);
        p.put("text", text);
        p.put("srv", srv);
        // 1.6.4：队伍标签只在有队伍时追加，缺省保持四字段
        if (!team.isEmpty()) {
            p.put("team", team);
            p.put("teamColor", teamColor);
            // 1.6.5：来源同样只在有队伍时追加，旧后端忽略未知键
            if (!teamSource.isEmpty()) p.put("teamSource", teamSource);
        }
        // 1.6.7：跨服渲染信息与队伍无关，各自按「非空才写」追加在尾部，
        // 键序固定为 world、dim、voltage，与后端记录的事件键序一致
        if (!world.isEmpty()) p.put("world", world);
        if (!dim.isEmpty()) p.put("dim", dim);
        if (!voltage.isEmpty()) p.put("voltage", voltage);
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

    /** 队伍名，无队伍时为空串 */
    public String team() {
        return team;
    }

    /** 队伍颜色码字符（{@code 9} / {@code b} …），无队伍时为缺省码 */
    public String teamColor() {
        return teamColor;
    }

    /** 队伍来源（{@code official} / {@code su}），无队伍或旧调用方为空串 */
    public String teamSource() {
        return teamSource;
    }

    /** 世界显示名，取不到时为空串 */
    public String world() {
        return world;
    }

    /** 维度标识，取不到时为空串 */
    public String dim() {
        return dim;
    }

    /** 电压档位文本（{@code &eHV} 形式），取不到时为空串 */
    public String voltage() {
        return voltage;
    }

    /** JSON 形式，仅用于日志与联调核对；转义按 JSON 字符串规则。 */
    public String toJson() {
        StringBuilder sb = new StringBuilder(96);
        sb.append('{');
        appendField(sb, "channel", channel, true);
        appendField(sb, "from", from, true);
        appendField(sb, "text", text, true);
        boolean tail = !team.isEmpty() || !world.isEmpty() || !dim.isEmpty() || !voltage.isEmpty();
        appendField(sb, "srv", srv, tail);
        if (!team.isEmpty()) {
            appendField(sb, "team", team, true);
            appendField(sb, "teamColor", teamColor, !teamSource.isEmpty());
            if (!teamSource.isEmpty()) {
                appendField(sb, "teamSource", teamSource, !world.isEmpty() || !dim.isEmpty() || !voltage.isEmpty());
            }
        }
        if (!world.isEmpty()) appendField(sb, "world", world, !dim.isEmpty() || !voltage.isEmpty());
        if (!dim.isEmpty()) appendField(sb, "dim", dim, !voltage.isEmpty());
        if (!voltage.isEmpty()) appendField(sb, "voltage", voltage, false);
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

    /** 队伍名按文本规则清洗并限长 32；空串表示无队伍。 */
    private static String sanitizeTeam(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String clean = sanitize(raw);
        return clean.length() > MAX_TEAM ? clean.substring(0, MAX_TEAM) : clean;
    }

    /** 来源只接受 official / su；其他值视为不携带，避免自由文本进入载荷。 */
    private static String sanitizeSource(String raw) {
        if (TEAM_OFFICIAL.equals(raw)) return TEAM_OFFICIAL;
        if (TEAM_SU.equals(raw)) return TEAM_SU;
        return "";
    }

    /**
     * 维度标识只接受 {@code [A-Za-z0-9_-]}，且不超过 {@link #MAX_DIM} 字符。
     * 含冒号等非法字符时整值丢弃（返回空串），与后端「不合法整值丢弃」的裁定一致。
     */
    private static String sanitizeDim(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > MAX_DIM) return "";
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || c == '_' || c == '-';
            if (!ok) return "";
        }
        return raw;
    }

    /** 按码点截断到上限，避免切断代理对。 */
    private static String truncate(String raw, int max) {
        if (raw == null || raw.isEmpty()) return "";
        if (raw.length() <= max) return raw;
        int units = 0;
        int end = 0;
        while (end < raw.length()) {
            int cp = raw.codePointAt(end);
            int width = Character.charCount(cp);
            if (units + width > max) break;
            units += width;
            end += width;
        }
        return raw.substring(0, end);
    }

    /** 队伍颜色只接受单个 Minecraft 颜色码字符，非法值回落缺省码。 */
    private static String sanitizeColor(String raw) {
        if (raw == null || raw.length() != 1) return DEFAULT_TEAM_COLOR;
        char c = Character.toLowerCase(raw.charAt(0));
        boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                || c == 'k' || c == 'l' || c == 'm' || c == 'n' || c == 'o' || c == 'r';
        return ok ? String.valueOf(c) : DEFAULT_TEAM_COLOR;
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

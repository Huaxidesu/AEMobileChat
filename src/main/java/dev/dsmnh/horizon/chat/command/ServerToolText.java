package dev.dsmnh.horizon.chat.command;

import java.util.Map;

/**
 * 服务端管理指令的纯文本处理。
 *
 * <p>模板中的 {@code &}/{@code §} 格式码会被规范化；占位符替换进去的值只作为普通文字，
 * 先移除控制字符并把 {@code §} 换成普通 {@code &}，再按单次替换写入，避免理由或公告
 * 注入颜色、换行或其它占位符。最终文本只供原版聊天/断开画面渲染。
 */
public final class ServerToolText {

    /** 理由与代理维护提示共用，默认代理模板加前缀后仍不超过 256 个 UTF-16 单元。 */
    public static final int MAX_REASON = 160;
    public static final int MAX_BROADCAST = 512;

    private ServerToolText() {}

    public static boolean isCode(char c) {
        char low = Character.toLowerCase(c);
        return low >= '0' && low <= '9' || low >= 'a' && low <= 'f'
            || low == 'k' || low == 'l' || low == 'm' || low == 'n' || low == 'o' || low == 'r';
    }

    /** 解析管理指令里的自由文本；保留中间空格，去掉首尾空白。 */
    static String joinArgs(String[] args, int from) {
        if (args == null || from >= args.length) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            if (i > from) sb.append(' ');
            if (args[i] != null) sb.append(args[i]);
        }
        return sb.toString();
    }

    /** 不拆开代理对的安全截断。 */
    public static String truncateSafely(String text, int max) {
        if (text == null) return "";
        if (max <= 0) return "";
        if (text.length() <= max) return text;
        int end = max;
        if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return end <= 0 ? "" : text.substring(0, end);
    }

    /** 纯文字值：移除控制字符，把节号换成普通 &，超长安全截断。 */
    public static String plainValue(Object value, int max) {
        if (value == null) return "";
        String raw = String.valueOf(value);
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isISOControl(c)) continue;
            sb.append(c == '\u00a7' ? '&' : c);
        }
        return truncateSafely(sb.toString(), max);
    }

    /** 生效理由：显式非空参数优先，否则使用配置默认理由；两者都按纯文字处理。 */
    public static String chooseReason(String[] args, int from, String defaultReason) {
        String given = joinArgs(args, from).trim();
        String value = given.isEmpty() ? (defaultReason == null ? "" : defaultReason.trim()) : given;
        value = plainValue(value, MAX_REASON).trim();
        if (value.isEmpty()) value = plainValue("服务器正在停服维护，请稍后重新连接。", MAX_REASON);
        return value;
    }

    /**
     * 单次扫描模板：只解析模板自身的格式码和已知占位符，替换值不再参与扫描。
     * 未知占位符原样保留。
     */
    public static String render(String template, Map<String, String> values) {
        if (template == null) return "";
        StringBuilder out = new StringBuilder(template.length() + 32);
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (c == '{') {
                int end = template.indexOf('}', i + 1);
                if (end > i + 1) {
                    String key = template.substring(i + 1, end);
                    if (values != null && values.containsKey(key)) {
                        out.append(plainValue(values.get(key), 4096));
                        i = end + 1;
                        continue;
                    }
                }
            }
            if ((c == '&' || c == '\u00a7') && i + 1 < template.length() && isCode(template.charAt(i + 1))) {
                out.append('\u00a7').append(Character.toLowerCase(template.charAt(i + 1)));
                i += 2;
                continue;
            }
            if (!Character.isISOControl(c)) out.append(c);
            i++;
        }
        return out.toString();
    }

    /** 日志/控制台回显用的单行纯文字。 */
    public static String oneLine(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00a7' && i + 1 < text.length() && isCode(text.charAt(i + 1))) {
                i++;
                continue;
            }
            if (c == '\r' || c == '\n' || c == '\t') { sb.append(' '); continue; }
            if (!Character.isISOControl(c)) sb.append(c);
        }
        return sb.toString();
    }
}

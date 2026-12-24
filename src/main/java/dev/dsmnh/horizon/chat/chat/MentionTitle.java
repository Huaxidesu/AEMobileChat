package dev.dsmnh.horizon.chat.chat;

/**
 * {@code @} 提醒标题的模板替换。
 *
 * <p>模板来自服主配置，允许 {@code &} 颜色与格式码；占位符的值全部转为纯文本，
 * 防止玩家通过改名或在消息里写颜色码改变标题样式。
 */
public final class MentionTitle {

    private static final String[] KEYS = { "player", "target", "world", "server", "message" };

    private MentionTitle() {}

    /**
     * @param template 配置中的主标题或副标题模板
     * @param sender 发消息的人
     * @param target 被提及的人（收到标题的玩家）
     * @param world 发消息的人所在世界显示名
     * @param server 发消息的人所在服务器显示名
     * @param message 原始聊天内容
     * @return 替换占位符后的文本；未知占位符保持原样
     */
    public static String apply(String template, String sender, String target, String world, String server,
        String message) {
        if (template == null || template.isEmpty()) return "";
        String[] values = { plain(sender), plain(target), plain(world), plain(server), plain(message) };
        StringBuilder out = new StringBuilder(template.length() + 32);
        int i = 0;
        while (i < template.length()) {
            int open = template.indexOf('{', i);
            if (open < 0) {
                out.append(template, i, template.length());
                break;
            }
            int close = template.indexOf('}', open);
            if (close < 0) {
                out.append(template, i, template.length());
                break;
            }
            out.append(template, i, open);
            String key = template.substring(open + 1, close);
            String value = null;
            for (int k = 0; k < KEYS.length; k++) {
                if (KEYS[k].equals(key)) {
                    value = values[k];
                    break;
                }
            }
            if (value == null) out.append(template, open, close + 1);
            else out.append(value);
            i = close + 1;
        }
        return out.toString();
    }

    /** 占位符只接收纯文本：去掉颜色码与控制字符，避免玩家名或聊天正文影响标题样式。 */
    private static String plain(String value) {
        if (value == null || value.isEmpty()) return "";
        String plain = McText.plain(value).replace("\u00a7", "");
        StringBuilder sb = new StringBuilder(plain.length());
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t') sb.append(' ');
            else if (c >= 0x20 && c != 0x7f) sb.append(c);
        }
        return sb.toString();
    }
}

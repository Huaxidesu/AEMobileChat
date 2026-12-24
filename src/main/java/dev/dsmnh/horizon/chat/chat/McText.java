package dev.dsmnh.horizon.chat.chat;

import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;

/**
 * 把带 {@code &} / {@code §} 颜色码的字符串转成聊天组件。
 *
 * <p>不解析 {@code jsonToComponent}，也不接受任何 JSON 输入：颜色码是唯一被识别的控制语法，
 * 其余字符（包括引号、反斜杠、花括号）一律当普通文本，天然不会被拼成额外的组件结构。
 *
 * <p>只有颜色码时，颜色码直接留在文本里。原版 1.7.10 客户端会把它们当作普通格式码渲染；
 * 这样每个颜色段不再需要单独的 {@code ChatStyle}，广播 JSON 省去了大量的布尔字段。
 * 含加粗、斜体等格式码的文本仍按旧方式分成带样式的子组件：其它读取组件树的模组
 * （例如 AEMobile 的 ChatRich）按 {@code ChatStyle} 追踪格式状态，不能只看内联色码。
 */
public final class McText {

    private static final char[] CODES = "0123456789abcdefklmnor".toCharArray();
    private static final EnumChatFormatting[] FORMATS = new EnumChatFormatting[CODES.length];

    static {
        for (EnumChatFormatting f : EnumChatFormatting.values()) {
            String s = f.toString();
            if (s.length() != 2) continue;
            char c = Character.toLowerCase(s.charAt(1));
            for (int i = 0; i < CODES.length; i++) {
                if (CODES[i] == c) {
                    FORMATS[i] = f;
                    break;
                }
            }
        }
    }

    private McText() {}

    /** 追加到父组件。只有颜色码时留在文本内；含其它格式码时退回样式子组件。 */
    public static void append(IChatComponent parent, String text) {
        if (text == null || text.isEmpty()) return;
        if (hasNonColorFormat(text)) {
            appendStyled(parent, text);
            return;
        }
        String legacy = legacy(text);
        if (legacy.isEmpty()) return;
        parent.appendSibling(new ChatComponentText(legacy));
    }

    /** 包一层容器，方便给整段设置悬停或点击。 */
    public static IChatComponent of(String text) {
        ChatComponentText root = new ChatComponentText("");
        append(root, text);
        return root;
    }

    /** 这个字符是不是颜色码字符（不含前导的 {@code &} / {@code §}）。 */
    public static boolean isCode(char c) {
        return lookup(c) != null;
    }

    /** 去掉颜色码，用于日志和长度判断。 */
    public static String plain(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c == '&' || c == '\u00a7') && i + 1 < text.length() && lookup(text.charAt(i + 1)) != null) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /**
     * 把文本里的颜色码替换成指定颜色；{@code &r} 保留重置效果并在后面补一次指定颜色。
     *
     * <p>灰化跨服消息时使用。只改颜色码，不动加粗、斜体等格式码与普通文本；
     * 悬停子树不会被传入，调用方只对正文链调用。
     */
    public static String recolor(String text, EnumChatFormatting color) {
        if (text == null || text.isEmpty()) return text == null ? "" : text;
        String code = color == null ? EnumChatFormatting.GRAY.toString() : color.toString();
        char target = code.length() > 1 ? Character.toLowerCase(code.charAt(1)) : '7';
        StringBuilder sb = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c == '&' || c == '\u00a7') && i + 1 < text.length() && lookup(text.charAt(i + 1)) != null) {
                char fmt = Character.toLowerCase(text.charAt(i + 1));
                if (fmt == 'r') {
                    sb.append('\u00a7').append('r').append('\u00a7').append(target);
                } else if (fmt >= '0' && fmt <= '9' || fmt >= 'a' && fmt <= 'f') {
                    sb.append('\u00a7').append(target);
                } else {
                    sb.append('\u00a7').append(fmt);
                }
                i++;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static EnumChatFormatting lookup(char c) {
        char lower = Character.toLowerCase(c);
        for (int i = 0; i < CODES.length; i++) {
            if (CODES[i] == lower) return FORMATS[i];
        }
        return null;
    }

    /** 是否存在加粗、斜体、删除线、下划线、随机字符这类需要延续到后续文本的状态。 */
    private static boolean hasNonColorFormat(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c == '&' || c == '\u00a7') && i + 1 < text.length()) {
                char fmt = Character.toLowerCase(text.charAt(i + 1));
                if (lookup(fmt) != null) {
                    if (fmt != 'r' && (fmt < '0' || fmt > '9') && (fmt < 'a' || fmt > 'f')) return true;
                    i++;
                }
            }
        }
        return false;
    }

    /** 旧的分段实现：格式状态必须放在每个子组件的 ChatStyle 中。 */
    private static void appendStyled(IChatComponent parent, String text) {
        ChatStyle current = new ChatStyle();
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c == '&' || c == '\u00a7') && i + 1 < text.length()) {
                EnumChatFormatting fmt = lookup(text.charAt(i + 1));
                if (fmt != null) {
                    flush(parent, buf, current);
                    current = apply(current, fmt, text.charAt(i + 1));
                    i++;
                    continue;
                }
            }
            buf.append(c);
        }
        flush(parent, buf, current);
    }

    private static void flush(IChatComponent parent, StringBuilder buf, ChatStyle style) {
        if (buf.length() == 0) return;
        ChatComponentText part = new ChatComponentText(buf.toString());
        part.setChatStyle(copyStyle(style));
        parent.appendSibling(part);
        buf.setLength(0);
    }

    private static ChatStyle apply(ChatStyle base, EnumChatFormatting fmt, char code) {
        ChatStyle style = copyStyle(base);
        char c = Character.toLowerCase(code);
        if (c == 'r') return new ChatStyle();
        if (c >= '0' && c <= '9' || c >= 'a' && c <= 'f') {
            // 颜色码会清掉之前设置的加粗、斜体等格式，与原版行为一致。
            style = new ChatStyle();
            style.setColor(fmt);
            return style;
        }
        switch (c) {
            case 'k': style.setObfuscated(Boolean.TRUE); break;
            case 'l': style.setBold(Boolean.TRUE); break;
            case 'm': style.setStrikethrough(Boolean.TRUE); break;
            case 'n': style.setUnderlined(Boolean.TRUE); break;
            case 'o': style.setItalic(Boolean.TRUE); break;
            default: break;
        }
        return style;
    }

    private static ChatStyle copyStyle(ChatStyle s) {
        ChatStyle c = new ChatStyle();
        c.setColor(s.getColor());
        c.setBold(s.getBold());
        c.setItalic(s.getItalic());
        c.setUnderlined(s.getUnderlined());
        c.setStrikethrough(s.getStrikethrough());
        c.setObfuscated(s.getObfuscated());
        return c;
    }

    /** 把两种前缀统一成 {@code §} 并转小写；末尾只有格式码、没有可见文字时去掉它们。 */
    private static String legacy(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c == '&' || c == '\u00a7') && i + 1 < text.length() && lookup(text.charAt(i + 1)) != null) {
                sb.append('\u00a7').append(Character.toLowerCase(text.charAt(i + 1)));
                i++;
            } else {
                sb.append(c);
            }
        }
        int end = sb.length();
        while (end >= 2 && sb.charAt(end - 2) == '\u00a7' && lookup(sb.charAt(end - 1)) != null) end -= 2;
        return sb.substring(0, end);
    }
}

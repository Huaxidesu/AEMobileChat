package dev.dsmnh.horizon.chat.chat;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 从聊天正文中找出被 {@code @} 的在线玩家。
 *
 * <p>只按当前在线名单匹配，不把任意 {@code @xxx} 当作玩家：玩家名大小写不敏感，
 * 同时在线的名字有前缀关系时取较长的一个。{@code @} 前不能紧跟 ASCII 字母、数字或下划线，
 * 名字后也不能紧跟这些字符，避免把邮箱或 {@code @Steve_} 误认成 {@code @Steve}。
 */
public final class MentionMatcher {

    private MentionMatcher() {}

    /** 返回被提及玩家的原始显示名，按首次出现顺序去重；不会返回发消息的人自己。 */
    public static List<String> findTargets(String message, Collection<String> onlineNames, String senderName) {
        if (message == null || message.isEmpty() || onlineNames == null || onlineNames.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> candidates = new ArrayList<String>();
        for (String name : onlineNames) {
            if (name == null || name.isEmpty() || name.equalsIgnoreCase(senderName)) continue;
            if (!containsIgnoreCase(candidates, name)) candidates.add(name);
        }
        if (candidates.isEmpty()) return Collections.emptyList();
        // 名字有前缀关系时先匹配较长者，例如同时在线 Steve 与 Steve2。
        Collections.sort(candidates, new Comparator<String>() {

            @Override
            public int compare(String a, String b) {
                return b.length() - a.length();
            }
        });
        List<String> targets = new ArrayList<String>();
        for (int i = 0; i < message.length(); i++) {
            if (message.charAt(i) != '@') continue;
            if (i > 0 && isAsciiWord(message.charAt(i - 1)) && !isColorCodeAt(message, i - 1)) continue;
            for (String name : candidates) {
                int start = i + 1;
                int end = start + name.length();
                if (end > message.length()) continue;
                if (!message.regionMatches(true, start, name, 0, name.length())) continue;
                if (end < message.length() && isAsciiWord(message.charAt(end))) continue;
                if (!containsIgnoreCase(targets, name)) targets.add(name);
                break;
            }
        }
        return targets;
    }

    private static boolean isAsciiWord(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_';
    }

    /** 位于 {@code &}/{@code §} 后面的两位格式码不是提及前的普通单词字符。 */
    private static boolean isColorCodeAt(String message, int index) {
        return index > 0 && (message.charAt(index - 1) == '&' || message.charAt(index - 1) == '\u00a7')
            && McText.isCode(message.charAt(index));
    }

    private static boolean containsIgnoreCase(List<String> values, String wanted) {
        for (String value : values) {
            if (value.equalsIgnoreCase(wanted)) return true;
        }
        return false;
    }
}

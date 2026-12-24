package dev.dsmnh.horizon.chat.chat;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 服务端聊天 Tab 补全：光标前最后一个词以 {@code @} 开头时，返回带 {@code @} 的在线玩家名。
 *
 * <p>1.7.10 Forge 客户端会把输入框内容发给服务端请求补全，原版只按用户名匹配最后一个词；
 * 这里为 {@code @} 前缀补上候选。单候选带尾随空格方便继续输入，多候选只返回到名字本身。
 */
public final class MentionCompleter {

    private MentionCompleter() {}

    public static List<String> complete(String text, Collection<String> onlineNames, String selfName) {
        if (text == null || text.isEmpty() || onlineNames == null || onlineNames.isEmpty()
            || text.startsWith("/")) {
            return Collections.emptyList();
        }
        int start = 0;
        for (int i = text.length() - 1; i >= 0; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                start = i + 1;
                break;
            }
        }
        if (start >= text.length() || text.charAt(start) != '@') return Collections.emptyList();
        String query = text.substring(start + 1);
        List<String> matches = new ArrayList<String>();
        for (String name : onlineNames) {
            if (name == null || name.isEmpty() || name.equalsIgnoreCase(selfName)) continue;
            if (!name.regionMatches(true, 0, query, 0, Math.min(name.length(), query.length()))) continue;
            if (name.length() >= query.length()) matches.add(name);
        }
        if (matches.isEmpty()) return Collections.emptyList();
        Collections.sort(matches, new Comparator<String>() {

            @Override
            public int compare(String a, String b) {
                int c = a.compareToIgnoreCase(b);
                return c != 0 ? c : a.compareTo(b);
            }
        });
        List<String> out = new ArrayList<String>(matches.size());
        boolean single = matches.size() == 1;
        for (String name : matches) {
            out.add("@" + name + (single ? " " : ""));
        }
        return out;
    }
}

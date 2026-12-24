package dev.dsmnh.horizon.chat.chat;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MentionTitleTest {

    @Test
    public void fillsDefaultSubtitleWithMentionSender() {
        assertEquals("&b@Steve", MentionTitle.apply("&b@{player}", "Steve", "Alex", "主世界", "主服", "你好"));
    }

    @Test
    public void fillsTargetWorldServerAndMessage() {
        String template = "&e{player} &7在 &f{world}&7（{server}）@了 {target}：{message}";
        assertEquals("&eSteve &7在 &f主世界&7（主服）@了 Alex：hello world",
            MentionTitle.apply(template, "Steve", "Alex", "主世界", "主服", "hello &cworld"));
    }

    @Test
    public void stripsFormattingFromDynamicValuesButKeepsTemplateStyle() {
        assertEquals("&c&lHi Steve",
            MentionTitle.apply("&c&lHi {player}", "&eSteve", "Alex", "主世界", "主服", "你好"));
        assertEquals("&7主世界", MentionTitle.apply("&7{world}", "Steve", "Alex", "&c主世界", "主服", "你好"));
    }

    @Test
    public void leavesUnknownPlaceholdersLiteral() {
        assertEquals("&6有人@你 {unknown}", MentionTitle.apply("&6有人@你 {unknown}", "Steve", "Alex", "", "", ""));
    }
}

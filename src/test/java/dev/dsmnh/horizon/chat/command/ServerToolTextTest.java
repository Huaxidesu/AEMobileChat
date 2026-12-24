package dev.dsmnh.horizon.chat.command;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

public class ServerToolTextTest {

    private static Map<String, String> vars(String... kv) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    @Test public void templateColorsWorkButReasonCannotInjectCodesOrNewlines() {
        String out = ServerToolText.render("&c{server} 维护：&f{reason}", vars("server", "测试服", "reason", "&c红色\n§k伪造{server}"));
        assertTrue(out.startsWith("\u00a7c测试服 维护：\u00a7f"));
        assertTrue(out.contains("&c红色"));
        assertTrue(out.contains("&k伪造{server}"));
        assertFalse("理由中不得出现可执行格式码", out.substring("\u00a7c测试服 维护：\u00a7f".length()).contains("\u00a7"));
        assertFalse(out.substring("\u00a7c测试服 维护：\u00a7f".length()).contains("\n"));
        assertFalse("理由里的占位符不二次展开", out.contains("测试服伪造"));
    }

    @Test public void explicitReasonWithSpacesDefaultsOnlyWhenBlankAndTruncatesSafely() {
        assertEquals("kicl ban", ServerToolText.chooseReason(new String[]{"kicl", "ban"}, 0, "默认"));
        assertEquals("默认", ServerToolText.chooseReason(new String[]{" ", ""}, 0, "默认"));
        assertEquals("服务器正在停服维护，请稍后重新连接。", ServerToolText.chooseReason(new String[0], 1, ""));
        String emoji = "a\uD83D\uDE00b";
        assertEquals("a", ServerToolText.truncateSafely(emoji, 2));
        assertEquals(ServerToolText.MAX_REASON, ServerToolText.plainValue(repeat("字", 500), ServerToolText.MAX_REASON).length());
    }

    @Test public void kickAndBroadcastPlaceholdersAreSinglePass() {
        Map<String, String> v = vars("operator", "Admin", "player", "Target", "reason", "挂机", "server", "测试服");
        assertEquals("\u00a7e[管理] \u00a7fAdmin 将 Target 踢出：挂机", ServerToolText.render("&e[管理] &f{operator} 将 {player} 踢出：{reason}", v));
        assertEquals("\u00a76[全服公告] \u00a7f更新 &c完成 {player}", ServerToolText.render("&6[全服公告] &f{message}", vars("message", "更新 &c完成 {player}")));
    }

    @Test public void unknownPlaceholderStaysLiteralAndControlCharactersDropped() {
        assertEquals("\u00a7a{unknown}\u00a7rok", ServerToolText.render("&a{unknown}&rok\u0000", null));
        assertEquals("ok", ServerToolText.oneLine("\u00a7aok"));
    }

    @Test public void featureRequiresBothConfiguredAndNoEssentials() {
        assertTrue(ServerTools.featureActive(true, false));
        assertFalse(ServerTools.featureActive(false, false));
        assertFalse("Essentials 已启用时即使配置开启也禁用", ServerTools.featureActive(true, true));
        assertTrue(java.util.Arrays.asList("essentials:kickall", "essentials:ekickall", "essentials:kickall").contains("essentials:kickall"));
    }

    private static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(s);
        return b.toString();
    }
}

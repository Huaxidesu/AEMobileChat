package com.huaxidesu.gtnchat.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PlayerClickMigrationTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static final String OLD_STYLE = "player:\n  text: '{player}'\n  click:\n    action: suggest\n    value: '/msg {player} '\n"
        + "playerop:\n  text: '{player}'\n  click:\n    action: run\n    value: '/msg {player}'\n"
        + "other:\n  text: '{player}'\n  click:\n    action: suggest\n    value: '/msg {player} '\n"
        + "msg2:\n  text: '{player}'\n  click:\n    action: suggest\n    value: '/msg2 {player}'\n";

    @Test
    public void newDefaultsClickInsertsMentionAndHoverShowsTell() throws Exception {
        Config.init(temp.getRoot());
        assertNull(Config.lastError);
        assertEquals("@{player} ", Config.styles.get("player").clickValue);
        assertEquals("@{player} ", Config.styles.get("playerop").clickValue);
        for (String styleName : new String[] { "player", "playerop" }) {
            assertTrue(Config.styles.get(styleName).hover.contains("&6私聊: &f/tell {player}"));
            assertFalse(Config.styles.get(styleName).hover.contains("&c点击与我聊天"));
        }
    }

    @Test
    public void existingPlayerStylesMigrateMsgToMentionOnly() throws Exception {
        File dir = temp.getRoot();
        Files.write(new File(dir, "style.yml").toPath(), OLD_STYLE.getBytes(StandardCharsets.UTF_8));
        Config.init(dir);
        assertNull(Config.lastError);
        assertEquals("@{player} ", Config.styles.get("player").clickValue);
        assertEquals("@{player}", Config.styles.get("playerop").clickValue);
        assertEquals("/msg {player} ", Config.styles.get("other").clickValue);
        assertEquals("/msg2 {player}", Config.styles.get("msg2").clickValue);
    }

    @Test
    public void legacyTellClickAlsoBecomesMention() throws Exception {
        String yaml = "player:\n  text: '{player}'\n  click:\n    action: suggest\n    value: '/tell {player} '\n"
            + "playerop:\n  text: '{player}'\n  click:\n    action: suggest\n    value: '/tell {player}'\n";
        File dir = temp.getRoot();
        Files.write(new File(dir, "style.yml").toPath(), yaml.getBytes(StandardCharsets.UTF_8));
        Config.init(dir);
        assertNull(Config.lastError);
        assertEquals("@{player} ", Config.styles.get("player").clickValue);
        assertEquals("@{player}", Config.styles.get("playerop").clickValue);
    }
}

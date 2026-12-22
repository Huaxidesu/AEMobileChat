package com.huaxidesu.gtnchat.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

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
    public void newDefaultsClickWithVanillaTell() throws Exception {
        Config.init(temp.getRoot());
        assertNull(Config.lastError);
        assertEquals("/tell {player} ", Config.styles.get("player").clickValue);
        assertEquals("/tell {player} ", Config.styles.get("playerop").clickValue);
    }

    @Test
    public void existingPlayerStylesMigrateOnlyTheMsgCommand() throws Exception {
        File dir = temp.getRoot();
        Files.write(new File(dir, "style.yml").toPath(), OLD_STYLE.getBytes(StandardCharsets.UTF_8));
        Config.init(dir);
        assertNull(Config.lastError);
        assertEquals("/tell {player} ", Config.styles.get("player").clickValue);
        assertEquals("/tell {player}", Config.styles.get("playerop").clickValue);
        assertEquals("/msg {player} ", Config.styles.get("other").clickValue);
        assertEquals("/msg2 {player}", Config.styles.get("msg2").clickValue);
    }
}

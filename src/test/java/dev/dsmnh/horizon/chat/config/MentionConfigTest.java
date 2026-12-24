package dev.dsmnh.horizon.chat.config;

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

public class MentionConfigTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private void writeConfig(String yaml) throws Exception {
        Config.init(temp.getRoot());
        Files.write(new File(temp.getRoot(), "config.yml").toPath(), yaml.getBytes(StandardCharsets.UTF_8));
        Config.reload();
        assertNull(Config.lastError);
    }

    @Test
    public void missingKeysUseFactoryDefaults() throws Exception {
        writeConfig("mention:\n");
        assertTrue(Config.mentionEnabled);
        assertEquals("&6&l有人@你", Config.mentionTitle);
        assertEquals("&b@{player}", Config.mentionSubtitle);
        assertEquals(10, Config.mentionFadeIn);
        assertEquals(50, Config.mentionStay);
        assertEquals(20, Config.mentionFadeOut);
    }

    @Test
    public void customStyleAndTimesLoad() throws Exception {
        writeConfig("mention:\n  enabled: false\n  title: '&c快看'\n  subtitle: '&e{player} @了你'\n"
            + "  fade-in: 5\n  stay: 80\n  fade-out: 15\n");
        assertFalse(Config.mentionEnabled);
        assertEquals("&c快看", Config.mentionTitle);
        assertEquals("&e{player} @了你", Config.mentionSubtitle);
        assertEquals(5, Config.mentionFadeIn);
        assertEquals(80, Config.mentionStay);
        assertEquals(15, Config.mentionFadeOut);
    }

    @Test
    public void invalidTimesFallBackOrClamp() throws Exception {
        writeConfig("mention:\n  fade-in: -1\n  stay: 9999\n  fade-out: 9999\n");
        assertEquals(10, Config.mentionFadeIn);
        assertEquals(600, Config.mentionStay);
        assertEquals(200, Config.mentionFadeOut);
    }
}

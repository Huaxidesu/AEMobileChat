package dev.dsmnh.horizon.chat.skin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import dev.dsmnh.horizon.chat.skin.internal.SkinCacheConfig;

public class SkinCacheConfigTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void createsOwnConfigAndDefaultQueryPlan() throws Exception {
        SkinCacheConfig config = SkinCacheConfig.load(temp.getRoot());
        assertTrue(config.enabled);
        assertTrue(config.chatAvatars.enabled);
        assertTrue(config.chatAvatars.overrideNecroTempus);
        assertEquals(3, config.queryPlan.size());
        assertEquals("mojang", config.queryPlan.get(0).provider);
        assertEquals("uuid", config.queryPlan.get(0).lookup);
        assertEquals("mojang", config.queryPlan.get(1).provider);
        assertEquals("name", config.queryPlan.get(1).lookup);
        assertEquals("littleskin", config.queryPlan.get(2).provider);
        assertEquals("name", config.queryPlan.get(2).lookup);
        File file = new File(temp.getRoot(), "config.json");
        assertTrue(file.isFile());
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertTrue(text.contains("queryPlan"));
        assertFalse(text.toLowerCase().contains("loadlist"));
    }

    @Test
    public void readsOwnFormatAndClampsInvalidValues() throws Exception {
        String json = "{\"schema\":1,\"enabled\":false,\"chatAvatars\":{\"enabled\":false},"
            + "\"network\":{\"maxConcurrentRequests\":99},\"cache\":{\"mojangProfileSeconds\":-5},"
            + "\"providers\":{\"mojang\":{\"profileEndpoint\":\"https://example.invalid/p/\"}},"
            + "\"queryPlan\":[{\"provider\":\"mojang\",\"lookup\":\"UUID\",\"enabled\":false}]}";
        Files.write(new File(temp.getRoot(), "config.json").toPath(), json.getBytes(StandardCharsets.UTF_8));
        SkinCacheConfig config = SkinCacheConfig.load(temp.getRoot());
        assertFalse(config.enabled);
        assertFalse(config.chatAvatars.enabled);
        assertEquals(4, config.network.maxConcurrentRequests);
        assertEquals(86400L, config.cache.mojangProfileSeconds);
        assertEquals(1, config.queryPlan.size());
        assertEquals("uuid", config.queryPlan.get(0).lookup);
        assertNotNull(config.providers.get("mojang"));
        assertNotNull(config.providers.get("littleskin"));
    }
}

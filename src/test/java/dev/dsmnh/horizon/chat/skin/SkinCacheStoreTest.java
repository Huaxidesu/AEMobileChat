package dev.dsmnh.horizon.chat.skin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import dev.dsmnh.horizon.chat.skin.internal.SkinCacheStore;

public class SkinCacheStoreTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    static byte[] png() throws Exception {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) image.setRGB(x, y, 0xff336699);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test
    public void roundTripsRecordAndContentAddressedBlob() throws Exception {
        SkinCacheStore store = new SkinCacheStore(temp.getRoot());
        SkinCacheStore.CacheRecord record = new SkinCacheStore.CacheRecord();
        record.identity.name = "Steve";
        SkinCacheStore.Active active = new SkinCacheStore.Active();
        active.sourceId = "littleskin";
        active.skin = new SkinCacheStore.CachedTexture();
        active.skin.url = "https://littleskin.cn/textures/abc";
        byte[] png = png();
        String hash = SkinCacheStore.sha256(png);
        active.skin.blob = hash;
        active.skin.model = "default";
        active.expiresAt = 123456L;
        record.active = active;
        SkinCacheStore.Attempt attempt = new SkinCacheStore.Attempt();
        attempt.state = "FOUND";
        attempt.validUntil = 123456L;
        record.attempts.put("littleskin/name", attempt);
        store.writeRecord("name:steve", record);
        store.writeBlob(hash, png);

        SkinCacheStore reopened = new SkinCacheStore(temp.getRoot());
        SkinCacheStore.CacheRecord loaded = reopened.readRecord("name:steve");
        assertNotNull(loaded);
        assertEquals("Steve", loaded.identity.name);
        assertEquals("littleskin", loaded.active.sourceId);
        assertEquals(hash, loaded.active.skin.blob);
        assertEquals(123456L, loaded.active.expiresAt);
        assertTrue(loaded.attempts.containsKey("littleskin/name"));
        byte[] blob = reopened.readBlob(hash);
        assertNotNull(blob);
        assertEquals(hash, SkinCacheStore.sha256(blob));
    }

    @Test
    public void rejectsCorruptBlobAndInvalidPng() throws Exception {
        SkinCacheStore store = new SkinCacheStore(temp.getRoot());
        byte[] png = png();
        String hash = SkinCacheStore.sha256(png);
        assertTrue(SkinCacheStore.validPng(png));
        assertFalse(SkinCacheStore.validPng(new byte[] { 1, 2, 3 }));
        // LittleSkin 支持高清上传：2 的幂或整数倍缩放的 64×64 / 64×32 布局都应进入本地缓存。
        BufferedImage hdModern = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        BufferedImage hdLegacy = new BufferedImage(128, 64, BufferedImage.TYPE_INT_ARGB);
        BufferedImage littleSkinHd = new BufferedImage(1024, 512, BufferedImage.TYPE_INT_ARGB);
        for (BufferedImage candidate : new BufferedImage[] { hdModern, hdLegacy, littleSkinHd }) {
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            ImageIO.write(candidate, "png", encoded);
            assertTrue(SkinCacheStore.validPng(encoded.toByteArray()));
        }
        BufferedImage malformed = new BufferedImage(96, 48, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        ImageIO.write(malformed, "png", encoded);
        assertFalse(SkinCacheStore.validPng(encoded.toByteArray()));
        store.writeBlob(hash, new byte[] { 1, 2, 3 });
        assertNull(store.readBlob(hash));
        assertNull(store.readBlob("../bad"));
    }
}

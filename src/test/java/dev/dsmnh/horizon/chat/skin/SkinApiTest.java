package dev.dsmnh.horizon.chat.skin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

import org.junit.Test;

import dev.dsmnh.horizon.chat.skin.api.SkinApi;
import dev.dsmnh.horizon.chat.skin.api.SkinIdentity;
import dev.dsmnh.horizon.chat.skin.api.SkinProvider;
import dev.dsmnh.horizon.chat.skin.api.SkinSnapshot;

public class SkinApiTest {

    @Test
    public void installsAndRemovesExternalProviderWithFallback() {
        SkinProvider dummy = new SkinProvider() {
            @Override public String id() { return "test-provider"; }
            @Override public SkinSnapshot peek(SkinIdentity identity) { return null; }
            @Override public CompletableFuture<SkinSnapshot> resolve(SkinIdentity identity) {
                return CompletableFuture.completedFuture(SkinSnapshot.unavailable(1L));
            }
            @Override public void invalidate(SkinIdentity identity) {}
            @Override public byte[] readTexture(String contentHash) throws IOException { throw new IOException(); }
            @Override public void close() {}
        };
        try {
            SkinApi.installProvider("test-provider", 100, dummy);
            assertEquals("test-provider", SkinApi.provider().id());
        } finally {
            assertTrue(SkinApi.removeProvider("test-provider"));
        }
        assertEquals("disabled", SkinApi.provider().id());
        assertNull(SkinApi.provider().peek(SkinIdentity.of(null, "Steve")));
        assertEquals(1, SkinApi.apiVersion());
    }
}

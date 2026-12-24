package dev.dsmnh.horizon.chat.skin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.google.gson.Gson;
import dev.dsmnh.horizon.chat.skin.api.SkinIdentity;
import dev.dsmnh.horizon.chat.skin.api.SkinResultState;
import dev.dsmnh.horizon.chat.skin.api.SkinSnapshot;
import dev.dsmnh.horizon.chat.skin.internal.BuiltinSkinProvider;
import dev.dsmnh.horizon.chat.skin.internal.HttpResponse;
import dev.dsmnh.horizon.chat.skin.internal.HttpTransport;
import dev.dsmnh.horizon.chat.skin.internal.SkinCacheConfig;
import dev.dsmnh.horizon.chat.skin.internal.SkinCacheStore;

public class BuiltinSkinProviderTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static final String UUID = "069a79f444e94726a5befca90e38aaf5";
    private static final java.util.UUID UUID_OBJ = java.util.UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    private static final class FakeHttp implements HttpTransport {
        final List<String> urls = Collections.synchronizedList(new ArrayList<String>());
        final Map<String, HttpResponse> answers = new HashMap<String, HttpResponse>();
        final byte[] png;

        FakeHttp(byte[] png) {
            this.png = png;
        }

        void put(String suffix, int status, String json) {
            answers.put(suffix, new HttpResponse(status, json == null ? new byte[0]
                : json.getBytes(StandardCharsets.UTF_8), Collections.<String, String>emptyMap()));
        }

        @Override
        public HttpResponse get(String url, Map<String, String> headers, int maxBytes) {
            urls.add(url);
            if (url.contains("textures.minecraft.net/") || url.contains("littleskin.cn/textures/")) {
                return new HttpResponse(200, png, Collections.<String, String>emptyMap());
            }
            for (Map.Entry<String, HttpResponse> e : answers.entrySet()) {
                if (url.endsWith(e.getKey())) return e.getValue();
            }
            return new HttpResponse(404, new byte[0], Collections.<String, String>emptyMap());
        }
    }

    private static String textureProperty(String skinUrl) {
        Map<String, Object> textures = new HashMap<String, Object>();
        Map<String, Object> skin = new HashMap<String, Object>();
        skin.put("url", skinUrl);
        textures.put("SKIN", skin);
        Map<String, Object> payload = new HashMap<String, Object>();
        payload.put("textures", textures);
        String encoded = Base64.getEncoder().encodeToString(new Gson().toJson(payload).getBytes(StandardCharsets.UTF_8));
        return "{\"id\":\"" + UUID + "\",\"properties\":[{\"name\":\"textures\",\"value\":\"" + encoded + "\"}]}";
    }

    private BuiltinSkinProvider provider(FakeHttp http, SkinCacheConfig config) {
        SkinCacheStore store = new SkinCacheStore(new File(temp.getRoot(), "SkinCache"));
        return new BuiltinSkinProvider(config, store, http);
    }

    @Test
    public void uuidHitUsesOneProfileRequestAndNoLittleSkin() throws Exception {
        FakeHttp http = new FakeHttp(SkinCacheStoreTest.png());
        http.put("/profile/" + UUID, 200, textureProperty("https://textures.minecraft.net/texture/abc"));
        SkinCacheConfig config = new SkinCacheConfig().validated();
        BuiltinSkinProvider provider = provider(http, config);
        try {
            SkinSnapshot snapshot = provider.resolve(SkinIdentity.of(UUID_OBJ, "Steve")).get();
            assertEquals(SkinResultState.FOUND, snapshot.state);
            assertEquals("mojang", snapshot.sourceId);
            assertNotNull(provider.readTexture(snapshot.skin.skin.contentHash));
            assertEquals(2, http.urls.size());
            assertTrue(http.urls.get(0).endsWith("/profile/" + UUID));
            assertTrue(http.urls.get(1).contains("textures.minecraft.net"));
            assertFalse(http.urls.toString().contains("littleskin"));
        } finally {
            provider.close();
        }
    }

    @Test
    public void fallsBackToMojangNameThenLittleSkinByNameOnly() throws Exception {
        FakeHttp http = new FakeHttp(SkinCacheStoreTest.png());
        http.put("/profile/" + UUID, 204, null);
        http.put("/minecraft/Steve", 200, "{\"id\":\"" + UUID + "\",\"name\":\"Steve\"}");
        http.put("/profile/" + UUID + "?unused", 404, null);
        // 名字接口得到的档案明确无结果，随后回退到 LittleSkin。
        http.put("/csl/Steve.json", 200, "{\"skins\":{\"default\":\"abc\"}}");
        SkinCacheConfig config = new SkinCacheConfig().validated();
        // 默认 UUID 步骤和名字步骤共用同一个档案地址，这里让该地址始终 204，覆盖不到名字接口后的档案成功分支。
        // 仅验证查询顺序：UUID 档案 -> 名字换 UUID -> 名字档案 -> LittleSkin。
        BuiltinSkinProvider provider = provider(http, config);
        try {
            SkinSnapshot snapshot = provider.resolve(SkinIdentity.of(UUID_OBJ, "Steve")).get();
            assertEquals(SkinResultState.FOUND, snapshot.state);
            assertEquals("littleskin", snapshot.sourceId);
            int littleIndex = -1;
            for (int i = 0; i < http.urls.size(); i++) {
                if (http.urls.get(i).contains("littleskin.cn/csl/")) littleIndex = i;
            }
            assertTrue(littleIndex > 0);
            for (String url : http.urls) {
                if (url.contains("littleskin.cn/csl/")) {
                    assertTrue(url.endsWith("/csl/Steve.json"));
                    assertFalse(url.contains(UUID));
                }
            }
            assertTrue(http.urls.toString().contains("/users/profiles/minecraft/Steve"));
        } finally {
            provider.close();
        }
    }

    @Test
    public void secondResolveUsesDiskCacheAfterRestart() throws Exception {
        FakeHttp http = new FakeHttp(SkinCacheStoreTest.png());
        http.put("/profile/" + UUID, 200, textureProperty("https://textures.minecraft.net/texture/abc"));
        SkinCacheConfig config = new SkinCacheConfig().validated();
        BuiltinSkinProvider first = provider(http, config);
        SkinIdentity identity = SkinIdentity.of(UUID_OBJ, "Steve");
        try {
            assertEquals(SkinResultState.FOUND, first.resolve(identity).get().state);
        } finally {
            first.close();
        }
        int requests = http.urls.size();
        BuiltinSkinProvider second = provider(http, config);
        try {
            SkinSnapshot snapshot = second.resolve(identity).get();
            assertEquals(SkinResultState.FOUND, snapshot.state);
            assertTrue(snapshot.fromCache);
            assertEquals(requests, http.urls.size());
            assertNotNull(second.readTexture(snapshot.skin.skin.contentHash));
        } finally {
            second.close();
        }
    }

    @Test
    public void nameOnlyResolvesUuidThenProfileAndCachesMapping() throws Exception {
        FakeHttp http = new FakeHttp(SkinCacheStoreTest.png());
        http.put("/minecraft/Steve", 200, "{\"id\":\"" + UUID + "\",\"name\":\"Steve\"}");
        http.put("/profile/" + UUID, 200, textureProperty("https://textures.minecraft.net/texture/abc"));
        SkinCacheConfig config = new SkinCacheConfig().validated();
        BuiltinSkinProvider provider = provider(http, config);
        SkinIdentity identity = SkinIdentity.of(null, "Steve");
        try {
            SkinSnapshot snapshot = provider.resolve(identity).get();
            assertEquals(SkinResultState.FOUND, snapshot.state);
            assertEquals("mojang", snapshot.sourceId);
            assertEquals(3, http.urls.size());
            assertTrue(http.urls.get(0).endsWith("/users/profiles/minecraft/Steve"));
            assertTrue(http.urls.get(1).endsWith("/profile/" + UUID));
            assertFalse(http.urls.toString().contains("littleskin"));
        } finally {
            provider.close();
        }
        int requests = http.urls.size();
        BuiltinSkinProvider restarted = provider(http, config);
        try {
            SkinSnapshot snapshot = restarted.resolve(identity).get();
            assertEquals(SkinResultState.FOUND, snapshot.state);
            assertTrue(snapshot.fromCache);
            assertEquals(requests, http.urls.size());
        } finally {
            restarted.close();
        }
    }

    @Test
    public void definitiveMissesAreCachedAcrossCalls() throws Exception {
        FakeHttp http = new FakeHttp(SkinCacheStoreTest.png());
        SkinCacheConfig config = new SkinCacheConfig().validated();
        BuiltinSkinProvider provider = provider(http, config);
        SkinIdentity identity = SkinIdentity.of(UUID_OBJ, "Nobody");
        try {
            SkinSnapshot first = provider.resolve(identity).get();
            assertEquals(SkinResultState.MISSING, first.state);
            int requests = http.urls.size();
            assertTrue(requests >= 2);
            SkinSnapshot second = provider.resolve(identity).get();
            assertEquals(SkinResultState.MISSING, second.state);
            assertEquals(requests, http.urls.size());
        } finally {
            provider.close();
        }
    }
}

package dev.dsmnh.horizon.chat.skin.source;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.dsmnh.horizon.chat.skin.api.LookupMode;
import dev.dsmnh.horizon.chat.skin.api.SkinDescriptor;
import dev.dsmnh.horizon.chat.skin.api.SkinModel;
import dev.dsmnh.horizon.chat.skin.api.SkinSource;
import dev.dsmnh.horizon.chat.skin.api.SourceAnswer;
import dev.dsmnh.horizon.chat.skin.api.SourceRequest;
import dev.dsmnh.horizon.chat.skin.internal.HttpResponse;
import dev.dsmnh.horizon.chat.skin.internal.HttpTransport;

/** LittleSkin 公开角色接口：只按玩家名查询，不使用 UUID。 */
public final class LittleSkinSource implements SkinSource {

    private static final Set<LookupMode> MODES = Collections.unmodifiableSet(EnumSet.of(LookupMode.NAME));
    private final String profileBase;
    private final String textureBase;
    private final HttpTransport http;
    private final int maxJsonBytes;

    public LittleSkinSource(String profileBase, String textureBase, HttpTransport http, int maxJsonBytes) {
        this.profileBase = ensureSlash(profileBase);
        this.textureBase = ensureSlash(textureBase);
        this.http = http;
        this.maxJsonBytes = maxJsonBytes;
    }

    @Override
    public String id() {
        return "littleskin";
    }

    @Override
    public Set<LookupMode> modes() {
        return MODES;
    }

    @Override
    public CompletableFuture<SourceAnswer> query(final SourceRequest request) {
        return CompletableFuture.completedFuture(querySync(request));
    }

    private SourceAnswer querySync(SourceRequest request) {
        if (request.mode != LookupMode.NAME) return SourceAnswer.unsupported();
        String name = request.identity.name;
        if (name == null || name.isEmpty()) return SourceAnswer.notFound();
        try {
            HttpResponse response = http.get(profileBase + encode(name) + ".json",
                Collections.<String, String>emptyMap(), maxJsonBytes);
            if (response.status == 204 || response.status == 404) return SourceAnswer.notFound();
            if (response.status != 200) return SourceAnswer.transientError(retryAfterMillis(response));
            JsonObject json;
            try {
                JsonElement element = new JsonParser().parse(new String(response.body, StandardCharsets.UTF_8));
                json = element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
            } catch (RuntimeException e) {
                return SourceAnswer.transientError(0L);
            }
            if (json == null) return SourceAnswer.transientError(0L);
            String hash = null;
            SkinModel model = SkinModel.DEFAULT;
            JsonObject skins = object(json, "skins");
            if (skins != null) {
                String slim = string(skins, "slim");
                String def = string(skins, "default");
                if (slim != null && !slim.isEmpty()) {
                    hash = slim;
                    model = SkinModel.SLIM;
                } else if (def != null && !def.isEmpty()) {
                    hash = def;
                }
            }
            if (hash == null) {
                JsonObject textures = object(json, "textures");
                if (textures != null) {
                    String slim = string(textures, "slim");
                    String def = string(textures, "default");
                    if (slim != null && !slim.isEmpty()) {
                        hash = slim;
                        model = SkinModel.SLIM;
                    } else if (def != null && !def.isEmpty()) {
                        hash = def;
                    }
                }
            }
            if (hash == null) {
                String single = string(json, "skin");
                if (single != null && !single.isEmpty()) hash = single;
            }
            if (hash == null) return SourceAnswer.notFound();
            String cape = string(json, "cape");
            String capeUrl = cape == null || cape.isEmpty() ? null : textureBase + cape;
            return SourceAnswer.found(new SkinDescriptor(textureBase + hash, capeUrl, null, model), null);
        } catch (IOException e) {
            return SourceAnswer.transientError(0L);
        } catch (RuntimeException e) {
            return SourceAnswer.transientError(0L);
        }
    }

    static long retryAfterMillis(HttpResponse response) {
        String value = response.header("Retry-After");
        if (value == null) return 0L;
        try {
            return Math.max(0L, Long.parseLong(value.trim()) * 1000L);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static JsonObject object(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String string(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return value;
        }
    }

    private static String ensureSlash(String value) {
        if (value == null || value.isEmpty()) return value;
        return value.endsWith("/") ? value : value + "/";
    }
}

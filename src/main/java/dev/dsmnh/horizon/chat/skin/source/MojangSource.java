package dev.dsmnh.horizon.chat.skin.source;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import com.google.gson.JsonArray;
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

/** Mojang 官方档案来源：支持 UUID 档案与玩家名换 UUID 后查询档案。 */
public final class MojangSource implements SkinSource {

    private static final Set<LookupMode> MODES = Collections.unmodifiableSet(
        EnumSet.of(LookupMode.UUID, LookupMode.NAME));
    private final String profileEndpoint;
    private final String nameEndpoint;
    private final HttpTransport http;
    private final int maxJsonBytes;

    public MojangSource(String profileEndpoint, String nameEndpoint, HttpTransport http, int maxJsonBytes) {
        this.profileEndpoint = ensureSlash(profileEndpoint);
        this.nameEndpoint = ensureSlash(nameEndpoint);
        this.http = http;
        this.maxJsonBytes = maxJsonBytes;
    }

    @Override
    public String id() {
        return "mojang";
    }

    @Override
    public Set<LookupMode> modes() {
        return MODES;
    }

    @Override
    public CompletableFuture<SourceAnswer> query(final SourceRequest request) {
        // 内置提供者在自己的工作线程中调用本方法；同步完成可避免线程池互相等待。
        return CompletableFuture.completedFuture(querySync(request));
    }

    private SourceAnswer querySync(SourceRequest request) {
        try {
            if (request.mode == LookupMode.UUID) {
                String uuid = request.identity.normalizedUuid();
                if (uuid == null) return SourceAnswer.notFound();
                return fetchProfile(uuid, null);
            }
            String name = request.identity.name;
            if (name == null || name.isEmpty()) return SourceAnswer.notFound();
            HttpResponse nameResponse = http.get(nameEndpoint + encode(name), Collections.<String, String>emptyMap(),
                maxJsonBytes);
            if (isMissing(nameResponse.status)) return SourceAnswer.notFound();
            if (nameResponse.status != 200) return transientAnswer(nameResponse);
            JsonObject nameJson = parseObject(nameResponse.body);
            if (nameJson == null) return SourceAnswer.transientError(0L);
            String id = string(nameJson, "id");
            if (id == null || id.isEmpty()) return SourceAnswer.notFound();
            return fetchProfile(id, id);
        } catch (IOException e) {
            return SourceAnswer.transientError(0L);
        } catch (RuntimeException e) {
            return SourceAnswer.transientError(0L);
        }
    }

    private SourceAnswer fetchProfile(String uuid, String discoveredUuid) throws IOException {
        HttpResponse response = http.get(profileEndpoint + uuid.replace("-", "").toLowerCase(java.util.Locale.ROOT),
            Collections.<String, String>emptyMap(), maxJsonBytes);
        if (isMissing(response.status)) return SourceAnswer.notFound();
        if (response.status != 200) return transientAnswer(response);
        JsonObject profile = parseObject(response.body);
        if (profile == null) return SourceAnswer.transientError(0L);
        String id = string(profile, "id");
        String profileUuid = id != null && !id.isEmpty() ? id : discoveredUuid != null ? discoveredUuid : uuid;
        JsonArray properties = array(profile, "properties");
        if (properties == null) return SourceAnswer.notFound();
        for (JsonElement element : properties) {
            if (!element.isJsonObject()) continue;
            JsonObject property = element.getAsJsonObject();
            if (!"textures".equals(string(property, "name"))) continue;
            String value = string(property, "value");
            if (value == null || value.isEmpty()) continue;
            String decoded;
            try {
                decoded = new String(java.util.Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                return SourceAnswer.transientError(0L);
            }
            JsonObject textures = parseObject(decoded.getBytes(StandardCharsets.UTF_8));
            if (textures == null) return SourceAnswer.transientError(0L);
            JsonObject textureMap = object(textures, "textures");
            if (textureMap == null) return SourceAnswer.notFound();
            JsonObject skin = object(textureMap, "SKIN");
            if (skin == null) return SourceAnswer.notFound();
            String skinUrl = string(skin, "url");
            if (skinUrl == null || skinUrl.isEmpty()) return SourceAnswer.notFound();
            String capeUrl = null;
            JsonObject cape = object(textureMap, "CAPE");
            if (cape != null) capeUrl = string(cape, "url");
            SkinModel model = SkinModel.DEFAULT;
            JsonObject metadata = object(skin, "metadata");
            if (metadata != null && "slim".equalsIgnoreCase(string(metadata, "model"))) model = SkinModel.SLIM;
            return SourceAnswer.found(new SkinDescriptor(skinUrl, capeUrl, null, model), profileUuid);
        }
        return SourceAnswer.notFound();
    }

    private static boolean isMissing(int status) {
        return status == 204 || status == 404;
    }

    private static SourceAnswer transientAnswer(HttpResponse response) {
        return SourceAnswer.transientError(retryAfterMillis(response));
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

    private static JsonObject parseObject(byte[] bytes) {
        try {
            JsonElement element = new JsonParser().parse(new String(bytes, StandardCharsets.UTF_8));
            return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static JsonObject object(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static JsonArray array(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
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

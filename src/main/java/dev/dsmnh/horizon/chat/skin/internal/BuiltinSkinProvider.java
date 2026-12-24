package dev.dsmnh.horizon.chat.skin.internal;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import dev.dsmnh.horizon.chat.skin.api.LookupMode;
import dev.dsmnh.horizon.chat.skin.api.ResolvedSkin;
import dev.dsmnh.horizon.chat.skin.api.SkinApi;
import dev.dsmnh.horizon.chat.skin.api.SkinIdentity;
import dev.dsmnh.horizon.chat.skin.api.SkinModel;
import dev.dsmnh.horizon.chat.skin.api.SkinProvider;
import dev.dsmnh.horizon.chat.skin.api.SkinResultState;
import dev.dsmnh.horizon.chat.skin.api.SkinSnapshot;
import dev.dsmnh.horizon.chat.skin.api.SkinSource;
import dev.dsmnh.horizon.chat.skin.api.SkinTexture;
import dev.dsmnh.horizon.chat.skin.api.SourceAnswer;
import dev.dsmnh.horizon.chat.skin.api.SourceRequest;
import dev.dsmnh.horizon.chat.skin.api.SourceState;
import dev.dsmnh.horizon.chat.skin.source.LittleSkinSource;
import dev.dsmnh.horizon.chat.skin.source.MojangSource;

/**
 * 内置皮肤提供者：按 SkinCache 的 queryPlan 顺序解析、单飞合并、旧图先用并持久化缓存。
 * 仅由客户端运行时创建，服务端不会实例化本类。
 */
public final class BuiltinSkinProvider implements SkinProvider {

    private static final Logger LOG = LogManager.getLogger("HorizonChat");
    private static final int TEXTURE_MEMORY_LIMIT = 256;
    private static final long REQUEST_TIMEOUT_SECONDS = 20L;

    private final SkinCacheConfig config;
    private final SkinCacheStore store;
    private final HttpTransport http;
    private final ExecutorService executor;
    private final Map<String, SkinSource> sources = new LinkedHashMap<String, SkinSource>();
    private final ConcurrentHashMap<String, SkinSnapshot> memory = new ConcurrentHashMap<String, SkinSnapshot>();
    private final ConcurrentHashMap<String, CompletableFuture<SkinSnapshot>> inFlight =
        new ConcurrentHashMap<String, CompletableFuture<SkinSnapshot>>();
    private final ConcurrentHashMap<String, byte[]> textureMemory = new ConcurrentHashMap<String, byte[]>();
    private final Random random = new Random();
    private volatile boolean closed;

    public BuiltinSkinProvider(SkinCacheConfig config, SkinCacheStore store, HttpTransport http) {
        this.config = config;
        this.store = store;
        this.http = http;
        this.executor = Executors.newFixedThreadPool(config.network.maxConcurrentRequests, new ThreadFactory() {
            private final AtomicInteger next = new AtomicInteger(1);

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "SkinCache-Worker-" + next.getAndIncrement());
                thread.setDaemon(true);
                return thread;
            }
        });
        for (Map.Entry<String, SkinCacheConfig.Provider> entry : config.providers.entrySet()) {
            String id = entry.getKey();
            SkinCacheConfig.Provider provider = entry.getValue();
            if (provider == null) continue;
            if ("mojang".equalsIgnoreCase(id)) {
                sources.put(id, new MojangSource(provider.profileEndpoint, provider.nameEndpoint, http,
                    config.network.maxJsonBytes));
            } else if ("littleskin".equalsIgnoreCase(id)) {
                sources.put(id, new LittleSkinSource(provider.profileBase, provider.textureBase, http,
                    config.network.maxJsonBytes));
            }
        }
    }

    @Override
    public String id() {
        return "builtin";
    }

    @Override
    public SkinSnapshot peek(SkinIdentity identity) {
        if (identity == null) return null;
        return memory.get(identity.cacheKey());
    }

    @Override
    public CompletableFuture<SkinSnapshot> resolve(final SkinIdentity identity) {
        if (identity == null) throw new IllegalArgumentException("identity required");
        if (!config.enabled || closed) {
            return CompletableFuture.completedFuture(SkinSnapshot.unavailable(System.currentTimeMillis()));
        }
        final String key = identity.cacheKey();
        SkinSnapshot cached = memory.get(key);
        long now = System.currentTimeMillis();
        if (cached != null && cached.state == SkinResultState.FOUND && !cached.stale
            && cached.expiresAtMillis > now) {
            return CompletableFuture.completedFuture(cached);
        }
        CompletableFuture<SkinSnapshot> created = new CompletableFuture<SkinSnapshot>();
        CompletableFuture<SkinSnapshot> existing = inFlight.putIfAbsent(key, created);
        if (existing != null) return existing;
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    SkinSnapshot result;
                    try {
                        result = refresh(identity, key);
                    } catch (Throwable t) {
                        LOG.warn("[SkinCache] 解析头像失败: " + identity, t);
                        result = SkinSnapshot.unavailable(System.currentTimeMillis());
                    }
                    created.complete(result);
                    inFlight.remove(key, created);
                }
            });
        } catch (Throwable t) {
            inFlight.remove(key, created);
            created.complete(SkinSnapshot.unavailable(System.currentTimeMillis()));
        }
        return created;
    }

    private SkinSnapshot refresh(SkinIdentity requested, String key) {
        long now = System.currentTimeMillis();
        SkinCacheStore.CacheRecord record = store.readRecord(key);
        if (record == null) {
            record = new SkinCacheStore.CacheRecord();
            record.identity = new SkinCacheStore.Identity();
        }
        if (record.attempts == null) record.attempts = new LinkedHashMap<String, SkinCacheStore.Attempt>();
        if (record.validators == null) record.validators = new LinkedHashMap<String, SkinCacheStore.Validator>();
        SkinIdentity effective = requested;
        if (effective.uuid == null && record.identity != null && record.identity.uuid != null
            && record.nameToUuidValidUntil > now) {
            try {
                effective = effective.withUuid(UUID.fromString(record.identity.uuid));
            } catch (IllegalArgumentException ignored) {}
        }
        SkinSnapshot previous = memory.get(key);
        if (previous == null && record.active != null) {
            previous = snapshotFromActive(record, true);
        }
        if (record.active != null && record.active.expiresAt > now) {
            byte[] blob = store.readBlob(record.active.skin == null ? null : record.active.skin.blob);
            if (blob != null) {
                SkinSnapshot fresh = snapshotFromActive(record, false);
                if (fresh != null) {
                    memory.put(key, fresh);
                    return fresh;
                }
            }
        }
        boolean transientSeen = false;
        for (ResolvedStep step : collectSteps()) {
            LookupMode mode = step.mode;
            SkinSource source = step.source;
            String providerId = step.providerId;
            if (mode == LookupMode.UUID && effective.uuid == null) continue;
            if (mode == LookupMode.NAME && (effective.name == null || effective.name.isEmpty())) continue;
            String attemptKey = providerId + "/" + mode.name().toLowerCase(Locale.ROOT);
            SkinCacheStore.Attempt attempt = record.attempts.get(attemptKey);
            if (attempt != null) {
                if ("NOT_FOUND".equals(attempt.state) && attempt.validUntil > now) continue;
                if ("TRANSIENT".equals(attempt.state) && attempt.nextRetryAt > now) {
                    transientSeen = true;
                    continue;
                }
            }
            SourceAnswer answer;
            try {
                answer = source.query(new SourceRequest(effective, mode)).get(REQUEST_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS);
            } catch (Throwable t) {
                answer = SourceAnswer.transientError(0L);
            }
            if (answer == null) answer = SourceAnswer.transientError(0L);
            if (answer.state == SourceState.FOUND && answer.skin != null && answer.skin.skinUrl != null
                && !answer.skin.skinUrl.trim().isEmpty()) {
                String uuidText = answer.discoveredUuid;
                if (uuidText != null && !uuidText.isEmpty()) {
                    try {
                        UUID foundUuid = parseUuid(uuidText);
                        if (foundUuid != null) {
                            effective = effective.withUuid(foundUuid);
                            record.identity.uuid = foundUuid.toString();
                            if (mode == LookupMode.NAME) {
                                record.nameToUuidValidUntil = now + config.cache.mojangNameToUuidSeconds * 1000L;
                            }
                        }
                    } catch (RuntimeException ignored) {}
                }
                String url = answer.skin.skinUrl.trim();
                try {
                    SkinCacheStore.CachedTexture texture = cacheTexture(record, url, answer.skin.model);
                    SkinCacheStore.Active active = new SkinCacheStore.Active();
                    active.sourceId = providerId;
                    active.skin = texture;
                    long ttl = "littleskin".equalsIgnoreCase(providerId)
                        ? config.cache.littleSkinProfileSeconds : config.cache.mojangProfileSeconds;
                    active.expiresAt = now + ttl * 1000L;
                    record.active = active;
                    if (record.identity.name == null) record.identity.name = requested.name;
                    record.identity.uuid = effective.normalizedUuid();
                    SkinCacheStore.Attempt success = new SkinCacheStore.Attempt();
                    success.state = "FOUND";
                    success.checkedAt = now;
                    success.validUntil = active.expiresAt;
                    success.nextRetryAt = 0L;
                    success.failures = 0;
                    record.attempts.put(attemptKey, success);
                    record.updatedAt = now;
                    store.writeRecord(key, record);
                    ResolvedSkin resolved = new ResolvedSkin(
                        new SkinTexture(texture.url, texture.blob, parseModel(texture.model)), null, null);
                    SkinSnapshot snapshot = SkinSnapshot.found(resolved, providerId, false, false, now,
                        active.expiresAt);
                    memory.put(key, snapshot);
                    return snapshot;
                } catch (Throwable t) {
                    transientSeen = true;
                    record.attempts.put(attemptKey, transientAttempt(attempt, now, 0L));
                    continue;
                }
            }
            if (answer.state == SourceState.NOT_FOUND) {
                SkinCacheStore.Attempt negative = new SkinCacheStore.Attempt();
                negative.state = "NOT_FOUND";
                negative.checkedAt = now;
                long ttl = "littleskin".equalsIgnoreCase(providerId)
                    ? config.cache.littleSkinNegativeSeconds : config.cache.mojangNegativeSeconds;
                negative.validUntil = now + ttl * 1000L;
                negative.nextRetryAt = 0L;
                negative.failures = 0;
                record.attempts.put(attemptKey, negative);
                continue;
            }
            if (answer.state == SourceState.TRANSIENT) {
                transientSeen = true;
                record.attempts.put(attemptKey, transientAttempt(attempt, now, answer.retryAfterMillis));
            }
        }
        record.updatedAt = now;
        if (transientSeen) {
            if (previous != null && previous.state == SkinResultState.FOUND && previous.skin != null) {
                SkinSnapshot stale = SkinSnapshot.found(previous.skin, previous.sourceId, true,
                    previous.fromCache, previous.fetchedAtMillis, previous.expiresAtMillis);
                memory.put(key, stale);
                store.writeRecord(key, record);
                return stale;
            }
            store.writeRecord(key, record);
            return SkinSnapshot.unavailable(now);
        }
        record.active = null;
        store.writeRecord(key, record);
        memory.remove(key);
        return SkinSnapshot.missing(null, false, now, now + Math.max(1L, config.cache.littleSkinNegativeSeconds) * 1000L);
    }

    private SkinCacheStore.CachedTexture cacheTexture(SkinCacheStore.CacheRecord record, String url, SkinModel model)
        throws IOException {
        validateTextureUrl(url);
        SkinCacheStore.CachedTexture existing = record.active == null ? null : record.active.skin;
        if (existing != null && url.equals(existing.url) && existing.blob != null) {
            if (store.readBlob(existing.blob) != null) return existing;
        }
        HttpResponse response = http.get(url, Collections.<String, String>emptyMap(), config.network.maxImageBytes);
        if (response.status != 200) throw new IOException("texture status " + response.status);
        if (!SkinCacheStore.validPng(response.body)) throw new IOException("invalid skin png");
        String hash = SkinCacheStore.sha256(response.body);
        store.writeBlob(hash, response.body);
        SkinCacheStore.CachedTexture texture = new SkinCacheStore.CachedTexture();
        texture.url = url;
        texture.blob = hash;
        texture.model = model == SkinModel.SLIM ? "slim" : "default";
        return texture;
    }

    private List<ResolvedStep> collectSteps() {
        List<ResolvedStep> steps = new ArrayList<ResolvedStep>();
        java.util.Set<String> configured = new java.util.HashSet<String>();
        for (SkinCacheConfig.QueryStep step : config.queryPlan) {
            if (step == null || !step.enabled || step.provider == null || step.lookup == null) continue;
            LookupMode mode;
            if ("uuid".equalsIgnoreCase(step.lookup)) mode = LookupMode.UUID;
            else if ("name".equalsIgnoreCase(step.lookup)) mode = LookupMode.NAME;
            else continue;
            configured.add(step.provider);
            SkinSource source = sources.get(step.provider);
            if (source == null) {
                for (SkinSource external : SkinApi.registeredSources()) {
                    if (step.provider.equals(external.id())) {
                        source = external;
                        break;
                    }
                }
            }
            if (source == null || source.modes() == null || !source.modes().contains(mode)) continue;
            steps.add(new ResolvedStep(step.provider, mode, source));
        }
        // 外部来源默认追加在配置查询计划之后；配置中已明确列出的来源不重复追加。
        for (SkinSource external : SkinApi.registeredSources()) {
            if (external == null || external.modes() == null || configured.contains(external.id())) continue;
            for (LookupMode mode : new LookupMode[] { LookupMode.UUID, LookupMode.NAME }) {
                if (external.modes().contains(mode)) steps.add(new ResolvedStep(external.id(), mode, external));
            }
        }
        return steps;
    }

    private static void validateTextureUrl(String url) throws IOException {
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
                throw new IOException("unsupported texture url scheme");
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty() || uri.getUserInfo() != null) throw new IOException("invalid texture host");
            String lower = host.toLowerCase(Locale.ROOT);
            if (lower.equals("localhost") || lower.equals("::1") || lower.endsWith(".local")
                || lower.startsWith("127.") || lower.startsWith("10.") || lower.startsWith("192.168.")
                || lower.startsWith("169.254.") || isPrivate172(lower)) {
                throw new IOException("texture host is not public");
            }
        } catch (java.net.URISyntaxException e) {
            throw new IOException("invalid texture url", e);
        }
    }

    private static boolean isPrivate172(String host) {
        if (!host.startsWith("172.")) return false;
        String[] parts = host.split("\\.");
        if (parts.length < 2) return false;
        try {
            int second = Integer.parseInt(parts[1]);
            return second >= 16 && second <= 31;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static final class ResolvedStep {
        final String providerId;
        final LookupMode mode;
        final SkinSource source;

        ResolvedStep(String providerId, LookupMode mode, SkinSource source) {
            this.providerId = providerId;
            this.mode = mode;
            this.source = source;
        }
    }

    private SkinCacheStore.Attempt transientAttempt(SkinCacheStore.Attempt old, long now, long retryAfterMillis) {
        int failures = old == null ? 1 : old.failures + 1;
        long min = config.cache.transientMinBackoffSeconds * 1000L;
        long max = config.cache.transientMaxBackoffSeconds * 1000L;
        long backoff = min;
        for (int i = 1; i < failures && backoff < max; i++) backoff *= 2L;
        backoff = Math.min(max, Math.max(backoff, retryAfterMillis));
        long jitter = (long) (backoff * 0.1D * (random.nextDouble() * 2D - 1D));
        backoff = Math.max(min, backoff + jitter);
        SkinCacheStore.Attempt attempt = new SkinCacheStore.Attempt();
        attempt.state = "TRANSIENT";
        attempt.checkedAt = now;
        attempt.nextRetryAt = now + backoff;
        attempt.validUntil = 0L;
        attempt.failures = failures;
        return attempt;
    }

    private SkinSnapshot snapshotFromActive(SkinCacheStore.CacheRecord record, boolean stale) {
        if (record.active == null || record.active.skin == null || record.active.skin.blob == null) return null;
        SkinCacheStore.CachedTexture texture = record.active.skin;
        SkinTexture skinTexture = new SkinTexture(texture.url, texture.blob, parseModel(texture.model));
        return SkinSnapshot.found(new ResolvedSkin(skinTexture, null, null), record.active.sourceId, stale, true,
            record.updatedAt, record.active.expiresAt);
    }

    private static SkinModel parseModel(String value) {
        return "slim".equalsIgnoreCase(value) ? SkinModel.SLIM : SkinModel.DEFAULT;
    }

    private static UUID parseUuid(String text) {
        String normalized = text.trim().replace("-", "");
        if (normalized.length() != 32) return null;
        try {
            return UUID.fromString(normalized.substring(0, 8) + "-" + normalized.substring(8, 12) + "-"
                + normalized.substring(12, 16) + "-" + normalized.substring(16, 20) + "-"
                + normalized.substring(20));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public void invalidate(SkinIdentity identity) {
        if (identity == null) return;
        String key = identity.cacheKey();
        memory.remove(key);
        store.deleteRecord(key);
    }

    @Override
    public byte[] readTexture(String contentHash) throws IOException {
        if (!SkinCacheStore.isSha256(contentHash)) throw new IOException("invalid texture hash");
        byte[] cached = textureMemory.get(contentHash);
        if (cached != null) return cached;
        byte[] bytes = store.readBlob(contentHash);
        if (bytes == null) throw new IOException("texture not cached: " + contentHash);
        if (textureMemory.size() >= TEXTURE_MEMORY_LIMIT) textureMemory.clear();
        textureMemory.put(contentHash, bytes);
        return bytes;
    }

    @Override
    public void close() {
        closed = true;
        executor.shutdownNow();
        for (CompletableFuture<SkinSnapshot> future : new ArrayList<CompletableFuture<SkinSnapshot>>(inFlight.values())) {
            future.complete(SkinSnapshot.unavailable(System.currentTimeMillis()));
        }
        inFlight.clear();
        memory.clear();
        textureMemory.clear();
    }
}

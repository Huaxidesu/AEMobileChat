package com.huaxidesu.gtnchat.skin.api;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 客户端皮肤服务入口。
 *
 * <p>公共接口不依赖 Minecraft 类。专用服务端不会安装提供者，所有调用均返回无副作用的不可用结果。
 */
public final class SkinApi {

    public static final int API_VERSION = 1;
    private static final Logger LOG = LogManager.getLogger("AEMobileChat");

    private static final Object LOCK = new Object();
    private static final Map<String, ProviderEntry> PROVIDERS = new LinkedHashMap<String, ProviderEntry>();
    private static final Map<String, SourceEntry> SOURCES = new LinkedHashMap<String, SourceEntry>();
    private static volatile SkinProvider active = Disabled.INSTANCE;
    private static long sequence;

    private SkinApi() {}

    public static int apiVersion() {
        return API_VERSION;
    }

    public static SkinProvider provider() {
        return active;
    }

    public static void installProvider(String id, int priority, SkinProvider provider) {
        if (id == null || id.isEmpty() || provider == null) throw new IllegalArgumentException("id and provider required");
        synchronized (LOCK) {
            long order = sequence++;
            PROVIDERS.put(id, new ProviderEntry(id, priority, order, provider));
            recompute();
        }
    }

    public static boolean removeProvider(String id) {
        if (id == null) return false;
        synchronized (LOCK) {
            ProviderEntry removed = PROVIDERS.remove(id);
            recompute();
            if (removed != null) {
                try {
                    removed.provider.close();
                } catch (Throwable ignored) {}
                return true;
            }
            return false;
        }
    }

    private static void recompute() {
        ProviderEntry best = null;
        for (ProviderEntry entry : PROVIDERS.values()) {
            if (best == null || entry.priority > best.priority
                || entry.priority == best.priority && entry.order > best.order) {
                best = entry;
            }
        }
        active = best == null ? Disabled.INSTANCE : new SafeProvider(best.provider);
    }

    /** 向内置提供者追加外部来源；内置提供者会在配置的查询计划之后按优先级执行。 */
    public static void registerSource(String id, int priority, SkinSource source) {
        if (id == null || id.isEmpty() || source == null) throw new IllegalArgumentException("id and source required");
        synchronized (LOCK) {
            SOURCES.put(id, new SourceEntry(id, priority, sequence++, source));
        }
    }

    /** 供内置提供者读取的外部来源列表，按优先级升序。 */
    public static List<SkinSource> registeredSources() {
        List<SourceEntry> entries;
        synchronized (LOCK) {
            entries = new ArrayList<SourceEntry>(SOURCES.values());
        }
        Collections.sort(entries, new Comparator<SourceEntry>() {
            @Override
            public int compare(SourceEntry a, SourceEntry b) {
                if (a.priority != b.priority) return a.priority < b.priority ? -1 : 1;
                return a.order < b.order ? -1 : a.order == b.order ? 0 : 1;
            }
        });
        List<SkinSource> out = new ArrayList<SkinSource>(entries.size());
        for (SourceEntry entry : entries) out.add(entry.source);
        return Collections.unmodifiableList(out);
    }

    private static final class ProviderEntry {
        final String id;
        final int priority;
        final long order;
        final SkinProvider provider;

        ProviderEntry(String id, int priority, long order, SkinProvider provider) {
            this.id = id;
            this.priority = priority;
            this.order = order;
            this.provider = provider;
        }
    }

    /** 外部提供者的异常不得穿透到聊天渲染线程；告警按分钟限频。 */
    private static final class SafeProvider implements SkinProvider {
        private final SkinProvider delegate;
        private volatile long lastWarning;

        SafeProvider(SkinProvider delegate) {
            this.delegate = delegate;
        }

        private void warn(String operation, Throwable error) {
            long now = System.currentTimeMillis();
            if (now - lastWarning < 60000L) return;
            lastWarning = now;
            LOG.warn("[SkinCache] 皮肤提供者 " + delegate.id() + " 在 " + operation + " 时抛出异常，已降级处理",
                error);
        }

        @Override
        public String id() {
            try {
                return delegate.id();
            } catch (Throwable t) {
                return "unknown";
            }
        }

        @Override
        public SkinSnapshot peek(SkinIdentity identity) {
            try {
                return delegate.peek(identity);
            } catch (Throwable t) {
                warn("peek", t);
                return null;
            }
        }

        @Override
        public CompletableFuture<SkinSnapshot> resolve(SkinIdentity identity) {
            try {
                CompletableFuture<SkinSnapshot> future = delegate.resolve(identity);
                return future == null ? CompletableFuture.completedFuture(SkinSnapshot.unavailable(System.currentTimeMillis())) : future;
            } catch (Throwable t) {
                warn("resolve", t);
                return CompletableFuture.completedFuture(SkinSnapshot.unavailable(System.currentTimeMillis()));
            }
        }

        @Override
        public void invalidate(SkinIdentity identity) {
            try {
                delegate.invalidate(identity);
            } catch (Throwable t) {
                warn("invalidate", t);
            }
        }

        @Override
        public byte[] readTexture(String contentHash) throws IOException {
            try {
                return delegate.readTexture(contentHash);
            } catch (IOException e) {
                throw e;
            } catch (Throwable t) {
                warn("readTexture", t);
                throw new IOException("skin texture unavailable", t);
            }
        }

        @Override
        public void close() {
            try {
                delegate.close();
            } catch (Throwable t) {
                warn("close", t);
            }
        }
    }

    private static final class SourceEntry {
        final String id;
        final int priority;
        final long order;
        final SkinSource source;

        SourceEntry(String id, int priority, long order, SkinSource source) {
            this.id = id;
            this.priority = priority;
            this.order = order;
            this.source = source;
        }
    }

    /** 服务端与未初始化客户端的空实现，不创建目录、不启动线程、不访问网络。 */
    private static final class Disabled implements SkinProvider {

        static final Disabled INSTANCE = new Disabled();

        @Override
        public String id() {
            return "disabled";
        }

        @Override
        public SkinSnapshot peek(SkinIdentity identity) {
            return null;
        }

        @Override
        public CompletableFuture<SkinSnapshot> resolve(SkinIdentity identity) {
            return CompletableFuture.completedFuture(SkinSnapshot.unavailable(System.currentTimeMillis()));
        }

        @Override
        public void invalidate(SkinIdentity identity) {}

        @Override
        public byte[] readTexture(String contentHash) throws IOException {
            throw new IOException("skin service unavailable");
        }

        @Override
        public void close() {}
    }
}

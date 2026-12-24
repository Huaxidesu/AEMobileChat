package dev.dsmnh.horizon.chat.skin.internal;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/** SkinCache 独立配置。仅在客户端由皮肤运行时读取，服务端不加载。 */
public final class SkinCacheConfig {

    private static final Logger LOG = LogManager.getLogger("HorizonChat");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final String FILE_NAME = "config.json";
    public static final int SCHEMA = 1;

    public int schema = SCHEMA;
    public boolean enabled = true;
    public ChatAvatars chatAvatars = new ChatAvatars();
    public Network network = new Network();
    public Cache cache = new Cache();
    public Map<String, Provider> providers = defaultProviders();
    public List<QueryStep> queryPlan = defaultQueryPlan();

    public static final class ChatAvatars {
        public boolean enabled = true;
        public boolean overrideNecroTempus = true;
    }

    public static final class Network {
        public int maxConcurrentRequests = 2;
        public int connectTimeoutMillis = 2500;
        public int readTimeoutMillis = 5000;
        public int maxJsonBytes = 262144;
        public int maxImageBytes = 2097152;
    }

    public static final class Cache {
        public long mojangNameToUuidSeconds = 604800L;
        public long mojangProfileSeconds = 86400L;
        public long littleSkinProfileSeconds = 604800L;
        public long textureSeconds = 2592000L;
        public long mojangNegativeSeconds = 86400L;
        public long littleSkinNegativeSeconds = 1800L;
        public long transientMinBackoffSeconds = 60L;
        public long transientMaxBackoffSeconds = 1800L;
        public long maxBytes = 67108864L;
        public boolean autoClean = false;
    }

    public static final class Provider {
        public String profileEndpoint;
        public String nameEndpoint;
        public String profileBase;
        public String textureBase;
    }

    public static final class QueryStep {
        public String provider;
        public String lookup;
        public boolean enabled = true;
    }

    private static Map<String, Provider> defaultProviders() {
        Map<String, Provider> map = new LinkedHashMap<String, Provider>();
        Provider mojang = new Provider();
        mojang.profileEndpoint = "https://sessionserver.mojang.com/session/minecraft/profile/";
        mojang.nameEndpoint = "https://api.mojang.com/users/profiles/minecraft/";
        map.put("mojang", mojang);
        Provider littleskin = new Provider();
        littleskin.profileBase = "https://littleskin.cn/csl/";
        littleskin.textureBase = "https://littleskin.cn/textures/";
        map.put("littleskin", littleskin);
        return map;
    }

    private static List<QueryStep> defaultQueryPlan() {
        List<QueryStep> list = new ArrayList<QueryStep>();
        list.add(step("mojang", "uuid"));
        list.add(step("mojang", "name"));
        list.add(step("littleskin", "name"));
        return list;
    }

    private static QueryStep step(String provider, String lookup) {
        QueryStep step = new QueryStep();
        step.provider = provider;
        step.lookup = lookup;
        return step;
    }

    /** 读取或生成 <gameDir>/SkinCache/config.json；解析失败保留原文件并使用默认值。 */
    public static SkinCacheConfig load(File skinDir) {
        SkinCacheConfig config = new SkinCacheConfig();
        File file = new File(skinDir, FILE_NAME);
        if (file.isFile()) {
            Reader reader = null;
            try {
                reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8);
                SkinCacheConfig parsed = GSON.fromJson(reader, SkinCacheConfig.class);
                if (parsed != null) config = parsed;
            } catch (Throwable t) {
                LOG.warn("[SkinCache] 配置文件解析失败，使用内存默认值且不覆盖原文件: " + file, t);
                return new SkinCacheConfig().validated();
            } finally {
                if (reader != null) {
                    try {
                        reader.close();
                    } catch (IOException ignored) {}
                }
            }
        } else {
            try {
                if (!skinDir.isDirectory() && !skinDir.mkdirs()) {
                    LOG.warn("[SkinCache] 无法创建目录: " + skinDir);
                }
                config.write(file);
            } catch (Throwable t) {
                LOG.warn("[SkinCache] 无法生成默认配置: " + file, t);
            }
        }
        return config.validated();
    }

    public void write(File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        Writer writer = null;
        try {
            writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8);
            GSON.toJson(this, writer);
        } finally {
            if (writer != null) writer.close();
        }
    }

    public SkinCacheConfig validated() {
        if (chatAvatars == null) chatAvatars = new ChatAvatars();
        if (network == null) network = new Network();
        if (cache == null) cache = new Cache();
        if (providers == null) providers = defaultProviders();
        if (queryPlan == null) queryPlan = defaultQueryPlan();
        if (providers.isEmpty()) providers = defaultProviders();
        Map<String, Provider> builtins = defaultProviders();
        for (Map.Entry<String, Provider> e : builtins.entrySet()) {
            if (!providers.containsKey(e.getKey())) providers.put(e.getKey(), e.getValue());
        }
        network.maxConcurrentRequests = clamp(network.maxConcurrentRequests, 1, 4);
        network.connectTimeoutMillis = clamp(network.connectTimeoutMillis, 200, 30000);
        network.readTimeoutMillis = clamp(network.readTimeoutMillis, 200, 60000);
        network.maxJsonBytes = clamp(network.maxJsonBytes, 1024, 4 * 1024 * 1024);
        network.maxImageBytes = clamp(network.maxImageBytes, 1024, 8 * 1024 * 1024);
        cache.mojangNameToUuidSeconds = nonNegative(cache.mojangNameToUuidSeconds, 604800L);
        cache.mojangProfileSeconds = nonNegative(cache.mojangProfileSeconds, 86400L);
        cache.littleSkinProfileSeconds = nonNegative(cache.littleSkinProfileSeconds, 604800L);
        cache.textureSeconds = nonNegative(cache.textureSeconds, 2592000L);
        cache.mojangNegativeSeconds = nonNegative(cache.mojangNegativeSeconds, 86400L);
        cache.littleSkinNegativeSeconds = nonNegative(cache.littleSkinNegativeSeconds, 1800L);
        cache.transientMinBackoffSeconds = positive(cache.transientMinBackoffSeconds, 60L);
        cache.transientMaxBackoffSeconds = Math.max(cache.transientMinBackoffSeconds,
            positive(cache.transientMaxBackoffSeconds, 1800L));
        cache.maxBytes = Math.max(0L, cache.maxBytes);
        for (QueryStep step : queryPlan) {
            if (step == null) continue;
            if (step.lookup != null) step.lookup = step.lookup.trim().toLowerCase(java.util.Locale.ROOT);
            if (step.provider != null) step.provider = step.provider.trim();
        }
        return this;
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }

    private static long positive(long value, long def) {
        return value > 0 ? value : def;
    }

    private static long nonNegative(long value, long def) {
        return value >= 0 ? value : def;
    }
}

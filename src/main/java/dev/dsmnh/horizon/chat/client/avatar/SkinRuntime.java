package dev.dsmnh.horizon.chat.client.avatar;

import java.io.File;

import dev.dsmnh.horizon.chat.skin.api.SkinApi;
import dev.dsmnh.horizon.chat.skin.internal.BuiltinSkinProvider;
import dev.dsmnh.horizon.chat.skin.internal.SkinCacheConfig;
import dev.dsmnh.horizon.chat.skin.internal.SkinCacheStore;
import dev.dsmnh.horizon.chat.skin.internal.UrlConnectionTransport;

/** 客户端皮肤运行时：只由 ClientSetup 初始化，专用服务端不加载此类。 */
public final class SkinRuntime {

    private static volatile SkinCacheConfig config;
    private static volatile BuiltinSkinProvider provider;
    private static volatile boolean initialized;

    private SkinRuntime() {}

    public static synchronized void init(File skinDir) {
        if (initialized) return;
        initialized = true;
        config = SkinCacheConfig.load(skinDir);
        if (config.enabled) {
            SkinCacheStore store = new SkinCacheStore(skinDir);
            provider = new BuiltinSkinProvider(config, store,
                new UrlConnectionTransport(config.network.connectTimeoutMillis, config.network.readTimeoutMillis));
            SkinApi.installProvider("builtin", 0, provider);
        }
        NecroTempusCompat.init();
    }

    public static boolean isEnabled() {
        SkinCacheConfig c = config;
        return c != null && c.enabled;
    }

    public static boolean chatAvatarsEnabled() {
        SkinCacheConfig c = config;
        return c != null && c.enabled && c.chatAvatars != null && c.chatAvatars.enabled;
    }

    public static boolean overrideNecroTempus() {
        SkinCacheConfig c = config;
        return c != null && c.chatAvatars != null && c.chatAvatars.overrideNecroTempus;
    }

    /** 当前是否由本模组绘制聊天头像；关闭、让出给 NecroTempus 或不可用时返回 false。 */
    public static boolean chatAvatarsActive() {
        return chatAvatarsEnabled() && NecroTempusCompat.oursShouldDraw();
    }

    /** 当前是否由本模组接管 Tab 玩家列表头像（NecroTempus 的布局与其他界面保留）。 */
    public static boolean tabAvatarsActive() {
        return chatAvatarsEnabled() && NecroTempusCompat.tabOursShouldDraw();
    }

    public static SkinCacheConfig config() {
        return config;
    }

    public static void tick() {
        NecroTempusCompat.tick();
    }
}

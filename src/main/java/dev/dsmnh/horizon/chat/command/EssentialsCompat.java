package dev.dsmnh.horizon.chat.command;

import java.lang.reflect.Method;

/** 检测 Bukkit 侧的 Essentials / EssentialsX 是否已加载并启用。纯 Forge 服务端不存在时视为未安装。 */
public final class EssentialsCompat {

    private static final String[] PLUGIN_NAMES = { "Essentials", "EssentialsX" };
    private static final Class<?>[] NO_ARGS = new Class<?>[0];

    private EssentialsCompat() {}

    public static boolean isEnabled() {
        try {
            Class<?> bukkit = Class.forName("org.bukkit.Bukkit");
            Method getServer = bukkit.getMethod("getServer");
            Object server = getServer.invoke(null);
            if (server == null) return false;

            Class<?> pluginManagerType = Class.forName("org.bukkit.plugin.PluginManager");
            Object pluginManager = server.getClass().getMethod("getPluginManager").invoke(server);
            Method getPlugin = pluginManagerType.getMethod("getPlugin", String.class);
            Class<?> pluginType = Class.forName("org.bukkit.plugin.Plugin");
            Method isEnabled = pluginType.getMethod("isEnabled");

            for (String name : PLUGIN_NAMES) {
                Object plugin = getPlugin.invoke(pluginManager, name);
                if (plugin != null && Boolean.TRUE.equals(isEnabled.invoke(plugin))) return true;
            }
            return false;
        } catch (Throwable unavailable) {
            // 纯 Forge/Crucible 没有 Bukkit 插件管理器，或服务端尚未初始化插件层：按未安装处理。
            return false;
        }
    }

}

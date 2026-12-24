package dev.dsmnh.horizon.chat.bridge;

import java.lang.reflect.Method;

import dev.dsmnh.horizon.chat.HorizonChat;

/**
 * 供 Bukkit 插件调用的播报入口。
 *
 * <p><b>为什么需要这个类</b>：Crucible 是混合端，插件与模组跑在同一个 JVM，但
 * 插件有自己的 {@code PluginClassLoader}，模组的类在它父加载器里可见性取决于启动顺序。
 * 插件直接 {@code Class.forName("dev.dsmnh.horizon.chat.bridge.BroadcastBridge")}
 * 可能失败，也可能拿到另一份类。因此插件侧统一用反射调用本类的静态方法，
 * 失败时只记一次日志、不影响插件自身的播报。
 *
 * <p>本类的方法都要求在主线程调用（内部会走 {@code MainThread} 队列与玩家连接发帧）。
 * 插件的事件处理器通常在主线程，符合要求。
 */
public final class BroadcastBridge {

    /** 反射调用的方法名，插件侧按这个名字查找。 */
    public static final String METHOD = "publish";

    private BroadcastBridge() {}

    /**
     * 发布一条要同步到其它子服的系统播报。
     *
     * <p>本服由调用方自己显示，这里只负责转发；接收端会渲染成灰色并加来源服前缀。
     *
     * @param text 纯文本，可含 {@code &} 颜色码（接收端统一去掉）
     */
    public static void publish(String text) {
        try {
            ChatRelayFacade.forward(text);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("播报转发失败: " + t);
        }
    }

    /**
     * 单独一层间接调用，避免 {@link #publish} 直接引用 {@code ChatRelay} 时
     * 在类初始化阶段触发网络与配置加载 —— 插件可能在模组 preInit 之前就调到本类。
     */
    private static final class ChatRelayFacade {

        private static Method cached;

        static void forward(String text) throws Exception {
            Method m = cached;
            if (m == null) {
                m = dev.dsmnh.horizon.chat.relay.ChatRelay.class.getMethod("forwardBroadcast", String.class);
                cached = m;
            }
            m.invoke(null, text);
        }
    }
}

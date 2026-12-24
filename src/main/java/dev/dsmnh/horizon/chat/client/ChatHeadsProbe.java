package dev.dsmnh.horizon.chat.client;

import dev.dsmnh.horizon.chat.client.avatar.SkinRuntime;
import dev.dsmnh.horizon.chat.net.Caps;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * 探测本客户端是否需要服务端为聊天头像预留位置。
 *
 * <p>服务端无法知道对端安装了什么客户端模组，只能由这里读了配置再在回执里上报。
 * 用反射：本模组不依赖 NecroTempus，没装时整个探测返回 false。
 *
 * <p>本模组接管聊天头像时由客户端自行预留位置，不上报；关闭或让出时读取
 * NecroTempus 的 {@code ChatHeadsEnabled}，保持原有留边行为。
 */
@SideOnly(Side.CLIENT)
public final class ChatHeadsProbe {

    private ChatHeadsProbe() {}

    /** 回执里属于本模块的能力位 */
    public static int caps() {
        return heads() ? Caps.C_CHAT_HEADS : 0;
    }

    public static boolean heads() {
        // 本模组自行在客户端预留头像位置，不需要服务端额外留边；关闭或让出时保持原探测。
        if (SkinRuntime.chatAvatarsActive()) return false;
        return probe();
    }

    private static boolean probe() {
        try {
            Class<?> config = Class.forName("io.github.cruciblemc.necrotempus.NecroTempusConfig");
            return config.getField("ChatHeadsEnabled").getBoolean(null);
        } catch (Throwable ignored) {
            // 没装 NecroTempus（大多数客户端），或者它的字段改了名
            return false;
        }
    }
}

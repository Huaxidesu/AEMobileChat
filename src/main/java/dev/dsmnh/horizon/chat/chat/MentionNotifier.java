package dev.dsmnh.horizon.chat.chat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.IChatComponent;

import dev.dsmnh.horizon.chat.HorizonChat;
import dev.dsmnh.horizon.chat.config.Config;

/**
 * 玩家聊天中出现 {@code @在线玩家名} 时，在服务器主线程向被提及者显示屏幕标题。
 *
 * <p>标题通过 GTNHLib 的公共接口发送；未安装 GTNHLib 或版本不提供该方法时只跳过标题，
 * 聊天广播本身不受影响。
 */
public final class MentionNotifier {

    private static boolean warnedMissing;

    private MentionNotifier() {}

    /** 在服务器主线程调用：通知本服在线且被本条消息提及的玩家。适用于本服与跨服聊天。 */
    public static void onChat(String senderName, String message, String world, String server) {
        if (!Config.mentionEnabled || senderName == null || senderName.isEmpty() || message == null
            || message.indexOf('@') < 0) {
            return;
        }
        try {
            MinecraftServer mc = MinecraftServer.getServer();
            if (mc == null || mc.getConfigurationManager() == null) return;
            List<?> online = mc.getConfigurationManager().playerEntityList;
            List<String> names = new ArrayList<String>();
            for (Object entry : online) {
                if (entry instanceof EntityPlayerMP) names.add(((EntityPlayerMP) entry).getCommandSenderName());
            }
            List<String> targets = MentionMatcher.findTargets(message, names, senderName);
            if (targets.isEmpty()) return;
            if (!TitleDelivery.available()) {
                if (!warnedMissing) {
                    warnedMissing = true;
                    HorizonChat.LOG.warn("[gtnchat] 未找到 GTNHLib 的标题接口，@ 提醒只显示聊天，不显示屏幕标题");
                }
                return;
            }
            for (Object entry : online) {
                if (!(entry instanceof EntityPlayerMP)) continue;
                EntityPlayerMP player = (EntityPlayerMP) entry;
                String targetName = player.getCommandSenderName();
                if (!containsIgnoreCase(targets, targetName)) continue;
                try {
                    String titleText = MentionTitle.apply(Config.mentionTitle, senderName, targetName, world, server,
                        message);
                    String subtitleText = MentionTitle.apply(Config.mentionSubtitle, senderName, targetName, world,
                        server, message);
                    if (McText.plain(titleText).isEmpty() && McText.plain(subtitleText).isEmpty()) continue;
                    IChatComponent title = ChatFormat.renderPlain(titleText);
                    IChatComponent subtitle = ChatFormat.renderPlain(subtitleText);
                    TitleDelivery.show(player, title, subtitle, Config.mentionFadeIn, Config.mentionStay,
                        Config.mentionFadeOut);
                } catch (Throwable t) {
                    HorizonChat.LOG.warn("[gtnchat] 发送 @ 标题提醒失败: " + targetName, t);
                }
            }
        } catch (Throwable t) {
            HorizonChat.LOG.warn("[gtnchat] 处理 @ 标题提醒失败", t);
        }
    }

    private static boolean containsIgnoreCase(List<String> values, String wanted) {
        for (String value : values) {
            if (value.equalsIgnoreCase(wanted)) return true;
        }
        return false;
    }

    /** 延迟加载 GTNHLib，未安装时不影响本模组启动与聊天。 */
    private static final class TitleDelivery {

        private static final Method SEND_TIMES;
        private static final Method SEND_TITLE;
        private static final Method SEND_SUBTITLE;

        static {
            Method times = null, title = null, subtitle = null;
            try {
                Class<?> handler = Class.forName("com.gtnewhorizon.gtnhlib.network.TitlePacketHandler", false,
                    MentionNotifier.class.getClassLoader());
                times = handler.getMethod("sendTimes", EntityPlayerMP.class, int.class, int.class, int.class);
                title = handler.getMethod("sendTitle", EntityPlayerMP.class, IChatComponent.class);
                subtitle = handler.getMethod("sendSubtitle", EntityPlayerMP.class, IChatComponent.class);
            } catch (Throwable ignored) {
                // 缺少 GTNHLib 或旧版本不提供标题接口：保持方法为空，由调用方跳过。
            }
            SEND_TIMES = times;
            SEND_TITLE = title;
            SEND_SUBTITLE = subtitle;
        }

        private TitleDelivery() {}

        static boolean available() {
            return SEND_TIMES != null && SEND_TITLE != null && SEND_SUBTITLE != null;
        }

        static void show(EntityPlayerMP player, IChatComponent title, IChatComponent subtitle, int fadeIn, int stay,
            int fadeOut) throws Exception {
            // 先设置时长，再由主标题激活计时并挂上副标题。
            SEND_TIMES.invoke(null, player, Integer.valueOf(fadeIn), Integer.valueOf(stay), Integer.valueOf(fadeOut));
            SEND_TITLE.invoke(null, player, title);
            SEND_SUBTITLE.invoke(null, player, subtitle);
        }
    }
}

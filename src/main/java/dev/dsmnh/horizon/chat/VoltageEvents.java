package dev.dsmnh.horizon.chat;

import java.util.Set;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;

import dev.dsmnh.horizon.chat.chat.VoltageInfo;

import betterquesting.api.events.QuestEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;

/**
 * BetterQuesting 的里程碑任务完成/重置事件。
 *
 * <p>BetterQuesting 在每个玩家的更新事件里发 QuestEvent；绝大多数事件的任务列表为空，
 * 这里先做集合过滤，只有包含电压里程碑时才查任务库。团队共用进度时一个 questing UUID
 * 会对应多个在线玩家，全部都要刷新。类本身只在检测到 QuestEvent 存在时才加载，
 * 没装 BetterQuesting 的服务器不会因缺类而启动失败。
 *
 * <p>必须声明为 {@code public}：Forge 生成的事件代理位于
 * {@code cpw.mods.fml.common.eventhandler} 包，跨包直接调用本类，包级私有会让 JVM
 * 在事件分发时抛 {@link IllegalAccessError}。
 */
public final class VoltageEvents {

    @SubscribeEvent
    public void onQuest(QuestEvent event) {
        if (event == null) return;
        QuestEvent.Type type = event.getType();
        if (type != QuestEvent.Type.COMPLETED && type != QuestEvent.Type.RESET) return;
        Set<UUID> questIds = event.getQuestIDs();
        if (!VoltageInfo.hasMilestone(questIds)) return;
        java.util.List<EntityPlayerMP> players = VoltageInfo.playersByQuestingId(event.getPlayerID());
        for (EntityPlayerMP player : players) {
            if (type == QuestEvent.Type.RESET) {
                // 重置可能降档：全量重算并重建升档基线，不播报
                VoltageInfo.prime(player);
            } else {
                int upgraded = VoltageInfo.refreshChanged(player);
                if (upgraded != VoltageInfo.UNKNOWN) HorizonChat.VoltageTicker.announce(player, upgraded);
            }
        }
    }
}

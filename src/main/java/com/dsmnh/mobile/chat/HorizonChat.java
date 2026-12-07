package com.dsmnh.mobile.chat;

import java.io.File;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.IChatComponent;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.dsmnh.mobile.chat.bridge.MobileBridge;
import com.dsmnh.mobile.chat.chat.ChatFormat;
import com.dsmnh.mobile.chat.chat.ChatHeads;
import com.dsmnh.mobile.chat.chat.TeamInfo;
import com.dsmnh.mobile.chat.chat.VoltageInfo;
import com.dsmnh.mobile.chat.chat.WorldNames;
import com.dsmnh.mobile.chat.client.ClientSetup;
import com.dsmnh.mobile.chat.command.CommandGTNH;
import com.dsmnh.mobile.chat.config.Config;
import com.dsmnh.mobile.chat.config.Rule;
import com.dsmnh.mobile.chat.nei.NeiLink;
import com.dsmnh.mobile.chat.net.ChatNet;
import com.dsmnh.mobile.chat.relay.ChatRelay;
import com.dsmnh.mobile.chat.util.MainThread;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppingEvent;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.ServerChatEvent;

/**
 * 聊天格式化与跨服转发的入口。
 *
 * <p>服务端负责渲染与转发；客户端只做一件服务端无法完成的事 —— 检测成就解锁并上报。
 * 客户端不装本模组也能正常进服，只是不会有成就公告。
 */
@Mod(
    modid = Tags.MODID,
    name = Tags.MODNAME,
    version = Tags.VERSION,
    acceptableRemoteVersions = "*",
    acceptableSaveVersions = "*")
public class HorizonChat {

    public static final Logger LOG = LogManager.getLogger(Tags.MODNAME);

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        Config.init(new File(event.getModConfigurationDirectory(), "dsmnhchat"));
        ChatNet.register();
        NeiLink.available();

        MinecraftForge.EVENT_BUS.register(new ForgeHandlers());
        FMLCommonHandler.instance().bus().register(new FmlHandlers());

        if (FMLCommonHandler.instance().getSide().isClient()) {
            ClientSetup.init();
        }
        LOG.info("已加载，服务器标识: " + Config.serverId + "，跨服转发: " + (Config.relayEnabled ? "开" : "关"));
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        // 服务端启动事件本身在主线程上执行，这里留一份线程引用供 MainThread.isMain() 判断
        MainThread.bindServerThread();
        event.registerServerCommand(new CommandGTNH());
        // 世界名文件放在主世界文件夹里（随存档走），启动时定位一次
        try {
            WorldNames.init(worldDirectory(event.getServer()));
        } catch (Throwable t) {
            WorldNames.init(null);
        }
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        MainThread.clear();
    }

    /**
     * 主世界文件夹：{@code server.properties} 的 {@code level-name} 目录。
     *
     * <p>{@code getFile(level-name)} 返回的路径带 {@code ./}，命令回显与日志里会多出一层，
     * 因此再规范化一次；取不到时退回主世界存档目录。
     */
    private static File worldDirectory(MinecraftServer server) {
        if (server == null) return null;
        try {
            String name = server.getFolderName();
            if (name != null && !name.isEmpty()) {
                File dir = server.getFile(name);
                if (dir != null) return dir.getCanonicalFile();
            }
        } catch (Throwable ignored) {}
        try {
            if (server.worldServers != null && server.worldServers.length > 0 && server.worldServers[0] != null) {
                return server.worldServers[0].getSaveHandler().getWorldDirectory();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    // ------------------------------------------------------------ 事件

    /** Forge 总线：玩家聊天、NEI 的客户端上报包。 */
    public static final class ForgeHandlers {

        @SubscribeEvent
        public void onChat(ServerChatEvent event) {
            if (event.player == null || event.message == null) return;
            final EntityPlayerMP player = event.player;
            try {
                // 这里跑在网络线程：渲染在此完成，广播回主线程
                if (Config.debug) LOG.info("收到聊天，当前线程: " + Thread.currentThread().getName());
                final String message = ChatFormat.sanitize(event.message);
                final Rule rule = ChatFormat.pick(player);

                ChatFormat.Ctx ctx = new ChatFormat.Ctx();
                ctx.player = player.getCommandSenderName();
                ctx.world = ChatFormat.worldName(player);
                // 悬停里显示原始标识，玩家报「我在哪个世界」时能对上文件夹名
                ctx.worldId = WorldNames.ofId(player);
                ctx.worldDim = String.valueOf(player.worldObj.provider.dimensionId);
                ctx.server = Config.serverDisplay;
                ctx.message = message;
                ctx.keepClick = true;

                // 队伍名放在人名前面，悬停里带简介和职位（见 style.yml 的 team 片段）
                TeamInfo.Info team = TeamInfo.of(player);
                if (team != null) {
                    ctx.team = team.name;
                    ctx.teamDesc = team.desc;
                    ctx.teamRank = team.rank;
                    // 队伍名和玩家名都用 ServerUtilities 里配的队伍颜色
                    ctx.teamColor = team.color;
                }
                // 电压：本服聊天与跨服消息都要能显示，取缓存不查任务库
                ctx.voltage = VoltageInfo.label(player.getUniqueID());
                if (Config.debug) {
                    LOG.info("悬停电压: " + player.getCommandSenderName() + " -> [" + ctx.voltage + "]");
                }

                final IChatComponent line = ChatFormat.render(ctx, rule);
                final String ruleName = rule.name;
                final String world = ctx.world;
                final String who = ctx.player;

                // 取消原版广播，改由本模组统一发一条格式化后的消息。
                event.setCanceled(true);
                MainThread.submit(new Runnable() {

                    @Override
                    public void run() {
                        // 手机端要在广播前拿到元数据，否则只能把整行当成服务器消息
                        MobileBridge.push(line, who, world, message, Config.serverDisplay, false,
                            MobileBridge.KIND_GAME, team == null ? "" : team.name,
                            team == null ? "" : team.color);
                        MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
                        ChatRelay.forwardChat(player, message, ruleName);
                    }
                });
            } catch (Throwable t) {
                LOG.warn("处理玩家聊天失败", t);
            }
        }
    }

    /** FML 总线：tick、玩家进服。 */
    public static final class FmlHandlers {

        @SubscribeEvent
        public void onServerTick(TickEvent.ServerTickEvent event) {
            if (event.phase == TickEvent.Phase.END) MainThread.drain();
            // 只 stat 一次 mtime，文件没变就什么都不做
            if (event.phase == TickEvent.Phase.END) WorldNames.reloadIfChanged();
            if (event.phase == TickEvent.Phase.END) VoltageTicker.tick();
        }

        @SubscribeEvent
        public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
            if (!(event.player instanceof EntityPlayerMP)) return;
            ChatRelay.sendHello((EntityPlayerMP) event.player);
            // 进服先算一次电压但不播报，作为「升级检测」的基线
            VoltageInfo.prime(event.player);
        }

        @SubscribeEvent
        public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
            if (event.player == null) return;
            // 同名重进（离线模式换人）不应沿用上一个玩家的「客户端装了本模组」状态
            ChatRelay.clearClientMod(event.player.getCommandSenderName());
            // 客户端能力同理：玩家退出后，头像留边的判定要随之更新
            ChatHeads.clear(event.player.getCommandSenderName());
            VoltageInfo.clear(event.player.getUniqueID());
        }
    }

    /**
     * 电压档位的定时复核。
     *
     * <p>BetterQuesting 的任务数据库读操作无锁，只能在主线程查；而玩家上千、每 tick 全扫
     * 会拖慢服务端。因此按轮转方式分散：每 {@link #INTERVAL_TICKS} tick 检查一个玩家，
     * 玩家越多整体刷新周期越长，但单 tick 开销恒定。
     *
     * <p><b>没有「任务完成即播」这条路径</b>：本模组不订阅 BetterQuesting 的事件，
     * 升档检测<b>只有</b>这里的轮转一处。因此从玩家做完里程碑任务到播报之间，
     * 存在一个轮转延迟：<b>约「在线人数 × 1 秒」</b>（10 人约 10 秒，40 人约 40 秒）。
     *
     * <p>这段注释上一版写的是「正常升档会先由任务完成事件触发即时刷新（见
     * {@code VoltageEvents}）」，但 {@code VoltageEvents} 这个类<b>从未存在</b>
     * —— 那句注释描述的是没写的东西，会让人以为延迟不存在。
     */
    static final class VoltageTicker {

        /** 每个玩家之间的间隔：20 tick = 1 秒查一个，10 人在线约 10 秒轮完一遍 */
        private static final int INTERVAL_TICKS = 20;

        private static int counter;
        private static int cursor;

        private VoltageTicker() {}

        static void tick() {
            if (!Config.voltageAnnounce && !VoltageInfo.available()) return;
            if (++counter < INTERVAL_TICKS) return;
            counter = 0;

            MinecraftServer server = MinecraftServer.getServer();
            if (server == null) return;
            java.util.List<?> players = server.getConfigurationManager().playerEntityList;
            if (players.isEmpty()) return;
            if (cursor >= players.size()) cursor = 0;

            Object o = players.get(cursor++);
            if (!(o instanceof EntityPlayerMP)) return;
            EntityPlayerMP player = (EntityPlayerMP) o;

            int upgraded = VoltageInfo.refreshAndDetectUpgrade(player);
            if (upgraded == -2) return;
            if (upgraded >= 0 || upgraded == -1) announce(player, upgraded);
        }

        /** 升档播报：本服显示原样，同时跨服同步（接收端灰化）。 */
        private static void announce(EntityPlayerMP player, int index) {
            if (!Config.voltageAnnounce) return;
            String label = VoltageInfo.labelOfIndex(index);
            if (label.isEmpty()) return;
            String text = Config.voltageLayout.replace("{player}", player.getCommandSenderName())
                .replace("{voltage}", label);
            final IChatComponent line = ChatFormat.renderPlain(text);
            MainThread.submit(new Runnable() {

                @Override
                public void run() {
                    MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
                    ChatRelay.forwardBroadcast(text);
                }
            });
        }
    }
}

package dev.dsmnh.horizon.chat;

import java.io.File;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.IChatComponent;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import dev.dsmnh.horizon.chat.bridge.MobileBridge;
import dev.dsmnh.horizon.chat.chat.ChatFormat;
import dev.dsmnh.horizon.chat.chat.ChatHeads;
import dev.dsmnh.horizon.chat.chat.MentionNotifier;
import dev.dsmnh.horizon.chat.chat.TeamInfo;
import dev.dsmnh.horizon.chat.chat.VoltageInfo;
import dev.dsmnh.horizon.chat.chat.WorldNames;
import dev.dsmnh.horizon.chat.client.ClientSetup;
import dev.dsmnh.horizon.chat.command.CommandHorizonChat;
import dev.dsmnh.horizon.chat.command.ServerTools;
import dev.dsmnh.horizon.chat.config.Config;
import dev.dsmnh.horizon.chat.config.Rule;
import dev.dsmnh.horizon.chat.nei.NeiLink;
import dev.dsmnh.horizon.chat.net.ChatNet;
import dev.dsmnh.horizon.chat.relay.ChatRelay;
import dev.dsmnh.horizon.chat.util.MainThread;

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
        Config.init(new File(event.getModConfigurationDirectory(), "gtnchat"));
        ChatNet.register();
        NeiLink.available();

        MinecraftForge.EVENT_BUS.register(new ForgeHandlers());
        FMLCommonHandler.instance().bus().register(new FmlHandlers());
        try {
            // 不能在这里调 VoltageInfo.available()：那会提前触发 QuestingAPI.getAPI，
            // 此时 BetterQuesting 的 preInit 可能还没设置好数据库。只检测类是否存在。
            Class.forName("betterquesting.api.events.QuestEvent", false, HorizonChat.class.getClassLoader());
            MinecraftForge.EVENT_BUS.register(new VoltageEvents());
        } catch (ClassNotFoundException ignored) {
            // 没装 BetterQuesting：电压显示关闭，不需要注册事件监听
        } catch (Throwable t) {
            LOG.warn("BetterQuesting 任务事件监听未注册，电压仍按轮转周期刷新", t);
        }

        if (FMLCommonHandler.instance().getSide().isClient()) {
            ClientSetup.init();
        }
        LOG.info("已加载，服务器标识: " + Config.serverId + "，跨服转发: " + (Config.relayEnabled ? "开" : "关"));
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        // 服务端启动事件本身在主线程上执行，这里留一份线程引用供 MainThread.isMain() 判断
        MainThread.bindServerThread();
        event.registerServerCommand(new CommandHorizonChat("horizonchat"));
        // 旧玩家习惯保留：/gtchat 永久兼容，与新主名共用同一处理器。
        event.registerServerCommand(new CommandHorizonChat("gtchat"));
        ServerTools.register(event);
        // 世界名文件放在主世界文件夹里（随存档走），启动时定位一次
        try {
            WorldNames.init(worldDirectory(event.getServer()));
        } catch (Throwable t) {
            WorldNames.init(null);
        }
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        VoltageTicker.clear();
        VoltageInfo.clearAll();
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
                        MentionNotifier.onChat(who, message, world, Config.serverDisplay);
                        ChatRelay.forwardChat(player, message, ruleName, ctx);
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
            // 文件检查周期由 WorldNames 维护。
            if (event.phase == TickEvent.Phase.END) WorldNames.reloadIfChanged();
            if (event.phase == TickEvent.Phase.END) VoltageTicker.tick();
        }

        @SubscribeEvent
        public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
            if (!(event.player instanceof EntityPlayerMP)) return;
            ChatRelay.sendHello((EntityPlayerMP) event.player);
            // 进服先算一次电压但不播报，作为「升级检测」的基线。
            // 大部队同时登录时在 tick 里每帧最多消化一个，避免同一 tick 突发 70×13 次查询。
            VoltageTicker.queuePrime((EntityPlayerMP) event.player);
        }

        @SubscribeEvent
        public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
            if (event.player == null) return;
            // 同名重进（离线模式换人）不应沿用上一个玩家的「客户端装了本模组」状态
            ChatRelay.clearClientMod(event.player.getCommandSenderName());
            // 规则/队伍缓存以 UUID 为键；退出时顺手清掉，避免同名重进或列表长期增长
            ChatFormat.clearRuleCache(event.player.getUniqueID());
            TeamInfo.clearPlayer(event.player.getUniqueID());
            // 客户端能力同理：玩家退出后，头像留边的判定要随之更新
            ChatHeads.clear(event.player.getCommandSenderName());
            VoltageTicker.removePrime(event.player);
            VoltageInfo.clear(event.player.getUniqueID());
        }
    }

    /** 主线程分片查询 BetterQuesting。关闭播报时仍更新 TAB、悬停标签和升档基线。 */
    static final class VoltageTicker {

        /** 每 60 秒全量兜底一遍：事件路径仍负责正常的即时升档。 */
        private static final VoltageRotation ROTATION = new VoltageRotation(20 * 60);
        // 登录/退出事件在 Netty 线程触发，tick 在主线程消费：必须用并发队列。
        private static final java.util.concurrent.ConcurrentLinkedQueue<EntityPlayerMP> PRIME_QUEUE =
            new java.util.concurrent.ConcurrentLinkedQueue<EntityPlayerMP>();

        private VoltageTicker() {}

        static void tick() {
            MinecraftServer server = MinecraftServer.getServer();
            if (server == null || server.getConfigurationManager() == null) return;
            java.util.List<?> players = server.getConfigurationManager().playerEntityList;
            int size = players.size();
            if (!VoltageInfo.available()) {
                PRIME_QUEUE.clear();
                return;
            }
            // 登录基线优先且限速：每 tick 最多一个；其余等下一 tick。
            primeNext();
            int count = ROTATION.budget(size);
            if (count == 0) return;
            for (int i = 0; i < count; i++) {
                Object entry = players.get(ROTATION.next(size));
                if (!(entry instanceof EntityPlayerMP)) continue;
                EntityPlayerMP player = (EntityPlayerMP) entry;
                int upgraded = VoltageInfo.refreshAndDetectUpgrade(player);
                if (upgraded != VoltageInfo.UNKNOWN) announce(player, upgraded);
            }
        }

        static void queuePrime(EntityPlayerMP player) {
            if (player != null && !PRIME_QUEUE.contains(player)) PRIME_QUEUE.offer(player);
        }

        static void removePrime(Object player) {
            PRIME_QUEUE.remove(player);
        }

        static void clear() {
            PRIME_QUEUE.clear();
            ROTATION.reset();
        }

        private static void primeNext() {
            while (!PRIME_QUEUE.isEmpty()) {
                EntityPlayerMP player = PRIME_QUEUE.poll();
                if (player == null) return;
                // 排队期间退出过：出队后不查询
                if (player.playerNetServerHandler == null) continue;
                VoltageInfo.prime(player);
                return;
            }
        }

        /** 升档播报：本服显示原样，同时跨服同步（接收端灰化）。 */
        static void announce(EntityPlayerMP player, int index) {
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

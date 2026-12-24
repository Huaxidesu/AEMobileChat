package dev.dsmnh.horizon.chat.chat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntPredicate;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;

import dev.dsmnh.horizon.chat.HorizonChat;
import dev.dsmnh.horizon.chat.config.Config;

/**
 * 玩家当前的电压档位，按 BetterQuesting 的主线里程碑任务判定。
 *
 * <p><b>为什么用里程碑任务而不是「任务线完成度」</b>：GTNH 每条 Tier 任务线里都有一个
 * 名为 {@code Tier N (XXX)} 的主线任务（LV 线里是 {@code Welcome to Tier 1, LV}），
 * 它就是该档位的入门节点。只要它完成，就说明玩家已经进入该档。这比「线内任意任务完成」
 * 准确 —— 后者会因为跨档的前置任务而误判，也比「整线完成」符合直觉：玩家做出第一台
 * LV 机器时就该显示 LV，而不是等整条线清完。
 *
 * <p><b>为什么不用 {@code IQuest.isComplete} 直接扫全库</b>：那要遍历上千个任务，
 * 且 {@code isComplete} 对 {@code GLOBAL} 任务返回的是「全世界是否有人完成」，
 * 会给所有玩家判成同一档。这里只查 13 个固定 UUID，全是 {@code global=0} 的个人进度。
 *
 * <p><b>线程约束</b>：BetterQuesting 的任务数据库只对写操作加锁，读操作无锁，
 * 在异步线程遍历有并发修改风险。因此本类的方法<b>只能在主线程调用</b>。
 * 需要异步的地方请用 {@link #label(UUID)} 读缓存，不要重复查询。
 *
 * <p>没装 BetterQuesting 或任务库里找不到里程碑时返回空，调用方据此隐藏电压显示。
 */
public final class VoltageInfo {

    /** 电压档位的显示名，索引与 GT 的 {@code VoltageIndex} 对齐。 */
    private static final String[] NAMES = {
        "ULV", "LV", "MV", "HV", "EV", "IV", "LuV", "ZPM", "UV", "UHV", "UEV", "UIV", "UMV", "UXV"
    };

    /**
     * 各档位的里程碑任务 UUID。
     *
     * <p>下标即电压索引（{@code 1} = LV）。数值取自服务器任务库
     * {@code DefaultQuests/Quests} 下各 {@code Tier} 目录的主线任务文件，形如
     * {@code "questIDHigh:4"} 与 {@code "questIDLow:4"}。任务库升级后若某个 UUID 消失，
     * 加载时会被跳过并在日志里提示，不会误判。
     */
    private static final long[][] MILESTONES = {
        null,                          // ULV 没有里程碑，用蒸汽阶段代替
        { 0L, 88L },                   // LV   Welcome to Tier 1, LV
        { 0L, 1148L },                 // MV   Tier 2 (MV)
        { 0L, 160L },                  // HV   Tier 3 (HV)
        { 0L, 176L },                  // EV   Tier 4 (EV)
        { 0L, 213L },                  // IV   Tier 5 (IV)
        { 0L, 1493L },                 // LuV  Tier 6 (LuV)
        { 0L, 2610L },                 // ZPM  Tier 7 (ZPM)
        { 0L, 2613L },                 // UV   Tier 8 (UV)
        { 0L, 2616L },                 // UHV  Tier 9 (UHV)
        { -7794674471479980302L, -5399646287042766590L }, // UEV
        { -4905166588837212996L, -5694412901591210156L }, // UIV
        { -8190376831060786192L, -6087268361248963518L }, // UMV
        null,                          // UXV 没有里程碑任务
    };

    /** 蒸汽阶段：Tier 0.5 的入门任务，不对应 GT 电压档。 */
    private static final long[] STEAM_MILESTONE = { 0L, 44L };

    /** 供 QuestEvent 过滤使用；包含蒸汽阶段，都是不改写动态数组的常量 ID。 */
    private static final Set<UUID> MILESTONE_IDS = milestoneIds();

    private static Set<UUID> milestoneIds() {
        Set<UUID> ids = new HashSet<UUID>();
        ids.add(new UUID(STEAM_MILESTONE[0], STEAM_MILESTONE[1]));
        for (int i = 1; i < MILESTONES.length; i++) {
            long[] id = MILESTONES[i];
            if (id != null) ids.add(new UUID(id[0], id[1]));
        }
        return Collections.unmodifiableSet(ids);
    }

    private static final VoltageState STATE = new VoltageState();
    private static final int STEAM = -1;
    public static final int UNKNOWN = VoltageState.UNKNOWN;

    /** 本模组负责定时刷新。TAB 通过该接口探测能力并按展示变更上报，无需另查任务库。 */
    public static long displayRevision() {
        return STATE.revision();
    }

    private static boolean checked;
    private static boolean available;

    /** {@code QuestingAPI.getAPI(ApiReference.QUEST_DB)} 拿到的任务库 */
    private static Object questDb;
    private static Method mGetQuest;
    private static Method mIsComplete;
    private static Method mGetQuestingUUID;

    /** {@code GTValues.VN} 与 {@code GTValues.TIER_COLORS}，缺 GT 时为 null */
    private static String[] gtNames;
    private static String[] gtColors;

    private VoltageInfo() {}

    /** BetterQuesting 是否可用（首次调用时探测一次）。 */
    public static boolean available() {
        check();
        return available;
    }

    /** 这些任务 ID 里是否有电压里程碑；每一条 QuestEvent 都要先过这层过滤。 */
    public static boolean hasMilestone(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) return false;
        for (UUID id : ids) {
            if (id != null && MILESTONE_IDS.contains(id)) return true;
        }
        return false;
    }

    private static synchronized void check() {
        if (checked) return;
        checked = true;
        try {
            Class<?> api = Class.forName("betterquesting.api.api.QuestingAPI");
            Class<?> apiRef = Class.forName("betterquesting.api.api.ApiReference");
            Field questDbKey = apiRef.getField("QUEST_DB");
            mGetQuestingUUID = api.getMethod("getQuestingUUID", EntityPlayer.class);
            Method getApi = api.getMethod("getAPI", Class.forName("betterquesting.api.api.ApiKey"));
            questDb = getApi.invoke(null, questDbKey.get(null));

            Class<?> questDbClass = Class.forName("betterquesting.api.questing.IQuestDatabase");
            Class<?> questClass = Class.forName("betterquesting.api.questing.IQuest");
            mGetQuest = questDbClass.getMethod("get", Object.class);
            mIsComplete = questClass.getMethod("isComplete", UUID.class);
            available = questDb != null;
            HorizonChat.LOG.info("已接上 BetterQuesting，TAB 电压按主线里程碑判定（db="
                    + (questDb == null ? "null" : questDb.getClass().getName())
                    + " get=" + (mGetQuest == null ? "null" : "ok")
                    + " isComplete=" + (mIsComplete == null ? "null" : "ok") + "）");
        } catch (Throwable t) {
            available = false;
            HorizonChat.LOG.info("未发现 BetterQuesting，电压显示关闭");
        }
        loadGtTables();
    }

    /** GT 的名字与颜色表：直接用物品提示那一套，玩家看到的就是熟悉的配色。 */
    private static void loadGtTables() {
        try {
            Class<?> gtValues = Class.forName("gregtech.api.enums.GTValues");
            Object names = gtValues.getField("VN").get(null);
            Object colors = gtValues.getField("TIER_COLORS").get(null);
            if (names instanceof String[]) gtNames = (String[]) names;
            if (colors instanceof String[]) gtColors = (String[]) colors;
        } catch (Throwable ignored) {
            // 没装 GT 时退回内置表
        }
    }

    /**
     * 重新计算某个玩家的电压档位。**只能在主线程调用。**
     *
     * @return 电压索引；{@link #STEAM} 表示蒸汽阶段，{@link #UNKNOWN} 表示无法判定
     */
    public static int refresh(EntityPlayer player) {
        if (player == null) return UNKNOWN;
        int result = query(player);
        STATE.display(player.getUniqueID(), result);
        return result;
    }

    private static int query(EntityPlayer player) {
        return query(player, UNKNOWN);
    }

    private static UUID questingUuid(EntityPlayer player) {
        try {
            UUID playerId = (UUID) mGetQuestingUUID.invoke(null, player);
            if (playerId == null && Config.debug) {
                HorizonChat.LOG.warn("[gtnchat] 电压: getQuestingUUID 返回 null（"
                        + player.getCommandSenderName() + "），离线模式下 profile 可能没有 UUID");
            }
            return playerId;
        } catch (Throwable t) {
            if (Config.debug) HorizonChat.LOG.warn("[gtnchat] 电压: getQuestingUUID 失败 " + t);
            return null;
        }
    }

    /**
     * {@code after == UNKNOWN} 做全量扫描（从高到低，并检查蒸汽阶段）。
     *
     * <p>否则只从 {@code after} 的下一档向上查，碰到第一个未完成就停。QuestEvent 恰好在
     * 完成那条任务之后触发，升级通常只跨一档，不需要把 13 个里程碑重查一遍。
     */
    private static int query(EntityPlayer player, int after) {
        check();
        if (!available || player == null) return UNKNOWN;
        UUID playerId = questingUuid(player);
        if (playerId == null) return UNKNOWN;
        final UUID probePlayer = playerId;

        if (after != UNKNOWN) {
            int result = probeFrom(after, new IntPredicate() {
                @Override
                public boolean test(int index) {
                    long[] id = MILESTONES[index];
                    return isComplete(probePlayer, id[0], id[1]);
                }
            });
            if (Config.debug && result != after) {
                HorizonChat.LOG.info("[gtnchat] 电压: " + player.getCommandSenderName() + " -> " + NAMES[result]);
            }
            return result;
        }

        // 从高到低找第一个已完成的里程碑，提前结束。
        // 只查 13 个固定 UUID，全部 global=0（个人进度），不扫全库。
        int result = probeAll(new IntPredicate() {
            @Override
            public boolean test(int index) {
                long[] id = MILESTONES[index];
                return isComplete(probePlayer, id[0], id[1]);
            }
        });
        if (result != UNKNOWN && Config.debug) {
            HorizonChat.LOG.info("[gtnchat] 电压: " + player.getCommandSenderName() + " -> " + NAMES[result]);
        }
        if (result == UNKNOWN && isComplete(playerId, STEAM_MILESTONE[0], STEAM_MILESTONE[1])) {
            result = STEAM;
            if (Config.debug) {
                HorizonChat.LOG.info("[gtnchat] 电压: " + player.getCommandSenderName() + " -> 蒸汽");
            }
        }
        return result;
    }

    /** 从 after 的下一档向上探测，命中就继续，遇到第一处未完成就停；供增量刷新与测试。 */
    static int probeFrom(int after, IntPredicate complete) {
        int result = after;
        for (int i = after + 1; i < MILESTONES.length; i++) {
            if (MILESTONES[i] == null) continue;
            if (complete.test(i)) result = i;
            else break;
        }
        return result;
    }

    /** 从最高档向下找第一个已完成的里程碑；供登录/全量后备与测试。 */
    static int probeAll(IntPredicate complete) {
        for (int i = MILESTONES.length - 1; i >= 1; i--) {
            if (MILESTONES[i] == null) continue;
            if (complete.test(i)) return i;
        }
        return UNKNOWN;
    }

    private static boolean isComplete(UUID playerId, long high, long low) {
        try {
            UUID questId = new UUID(high, low);
            // UuidDatabase.get(Object) 是实际签名（不是 get(UUID)），按 Object 反射才对
            Object quest = mGetQuest.invoke(questDb, questId);
            if (quest == null) {
                if (!probeLogged) {
                    probeLogged = true;
                    HorizonChat.LOG.warn("[gtnchat] 电压: 任务库里找不到里程碑任务 " + questId
                        + "，该档位会被跳过");
                }
                return false;
            }
            Object done = mIsComplete.invoke(quest, playerId);
            return Boolean.TRUE.equals(done);
        } catch (Throwable t) {
            if (!probeLogged) {
                probeLogged = true;
                HorizonChat.LOG.warn("[gtnchat] 电压: 查询里程碑失败 " + t);
            }
            return false;
        }
    }

    /** 里程碑查询只报一次异常，避免每次 tick 刷屏 */
    private static volatile boolean probeLogged;

    /**
     * 取缓存的电压文案，形如 {@code §eHV}。
     *
     * <p>读缓存不碰 BetterQuesting，可以在任意线程调用。
     *
     * @return 带颜色码的短标签；未知或没装 BQ 时返回空串
     */
    public static String label(UUID playerId) {
        int index = STATE.index(playerId);
        if (index == STEAM) return "\u00a77蒸汽";
        if (index < 0 || index >= NAMES.length) return "";
        String color = colorOf(index);
        String name = nameOf(index);
        return color + name;
    }

    /** 取电压的纯文本名（不带颜色），用于悬浮窗。 */
    public static String plainName(UUID playerId) {
        int index = STATE.index(playerId);
        if (index == STEAM) return "蒸汽";
        if (index < 0 || index >= NAMES.length) return "";
        return nameOf(index);
    }

    private static String nameOf(int index) {
        if (gtNames != null && index < gtNames.length && gtNames[index] != null) return gtNames[index];
        return index < NAMES.length ? NAMES[index] : "";
    }

    private static String colorOf(int index) {
        if (gtColors != null && index < gtColors.length && gtColors[index] != null) return gtColors[index];
        return "\u00a77";
    }

    /** 配置重载或玩家退出时清理。 */
    public static void clear(UUID playerId) {
        if (playerId != null) STATE.clear(playerId);
    }

    public static void clearAll() {
        STATE.clearAll();
    }

    /**
     * 重新计算电压，并在档位提升时返回新档位，用于发播报。
     *
     * <p>只在「升高」时返回：玩家重置任务、或首次进服时缓存为空，
     * 都不应该播一条「进入 LV 阶段」—— 那不是新进展，是重新读到了已知状态。
     * 首次进服的基线由 {@link #prime(EntityPlayer)} 建立。
     *
     * @return 新的电压索引；没有提升或无法判定时返回 {@link #UNKNOWN}
     */
    public static int refreshAndDetectUpgrade(EntityPlayer player) {
        if (player == null) return UNKNOWN;
        return STATE.detect(player.getUniqueID(), query(player));
    }

    /**
     * QuestEvent 驱动的刷新：取上次有效档位作为基线，只向上探测；
     * 返回新的档位用于播报。基线未知或查询异常仍走全量查询。
     */
    public static int refreshChanged(EntityPlayer player) {
        if (player == null) return UNKNOWN;
        return STATE.detect(player.getUniqueID(), query(player, STATE.baseline(player.getUniqueID())));
    }

    /**
     * 按任务库 UUID 找出在线的玩家。队伍共享进度时多人共用一个 questing UUID，
     * 所以必须返回全部匹配者，不能只刷新第一个。
     */
    public static List<EntityPlayerMP> playersByQuestingId(UUID questingId) {
        List<EntityPlayerMP> out = new ArrayList<EntityPlayerMP>();
        if (questingId == null) return out;
        check();
        MinecraftServer server = MinecraftServer.getServer();
        if (!available || server == null || server.getConfigurationManager() == null) return out;
        try {
            for (Object o : server.getConfigurationManager().playerEntityList) {
                if (!(o instanceof EntityPlayerMP)) continue;
                EntityPlayerMP player = (EntityPlayerMP) o;
                if (questingId.equals(player.getUniqueID())) {
                    out.add(player);
                    continue;
                }
                try {
                    if (questingId.equals(mGetQuestingUUID.invoke(null, player))) out.add(player);
                } catch (Throwable ignored) {
                    // 某个玩家取不到任务库 UUID 时跳过，不影响其它玩家
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /**
     * 建立基线：进服时先算一次但不播报。
     *
     * <p>没有这一步，玩家每次进服都会被当成「刚升到当前档」播一遍。
     *
     * <p>不用「缓存里有就跳过」判断：玩家从别的子服切过来时，本进程的缓存是空的，
     * 但任务库查询必须在本服做一次 —— 队伍共享进度、任务库版本都可能不同。
     * 每台子服各自持有一份缓存，进服即算是最省事且正确的做法。
     */
    public static void prime(EntityPlayer player) {
        if (player == null) return;
        STATE.prime(player.getUniqueID(), query(player));
    }

    /** 电压索引对应的显示名（带 GT 原生颜色），供播报使用。 */
    public static String labelOfIndex(int index) {
        check();
        if (index == STEAM) return "\u00a77蒸汽";
        if (index < 0 || index >= NAMES.length) return "";
        return colorOf(index) + nameOf(index);
    }

    // ------------------------------------------------------------------ 诊断

    /**
     * 把索引描述成人能读的一句话，用于 {@code /gtchat test voltage}。
     *
     * <p>负数是两种不同的「空」：{@link #STEAM} 是正常的蒸汽阶段，
     * {@link #UNKNOWN} 是查不出来 —— 两者在界面上都表现为「不显示电压」，
     * 但排查方向完全不同，因此必须分开说。
     */
    public static String describeIndex(int index) {
        if (index == STEAM) return "蒸汽阶段（未进入 LV）";
        if (index == UNKNOWN) return "未知（无法判定；见下方里程碑明细）";
        if (index < 0 || index >= NAMES.length) return "越界索引 " + index;
        return nameOf(index) + "（索引 " + index + "）";
    }

    /**
     * 逐个档位列出「任务是否存在」与「该玩家是否完成」，供排查用。
     *
     * <p>返回的是纯文本行，颜色码已去掉 —— 这条回显是给服主看诊断结论的，
     * 不要让它被 GT 的档位配色干扰。
     */
    public static java.util.List<String> describeMilestones(UUID playerId) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        check();
        if (!available) {
            out.add("BetterQuesting 不可用");
            return out;
        }
        UUID questingId;
        try {
            questingId = (UUID) mGetQuestingUUID.invoke(null, findByUuid(playerId));
        } catch (Throwable t) {
            questingId = null;
        }
        // 任务库按 questing UUID 索引：离线/未登录玩家取不到，直接说明比给出错误结论好
        UUID effective = questingId != null ? questingId : playerId;
        if (questingId == null) {
            out.add("（未能取到任务库 UUID，按玩家 UUID 直接查询，结果可能为空）");
        }
        for (int i = MILESTONES.length - 1; i >= 1; i--) {
            long[] id = MILESTONES[i];
            if (id == null) {
                out.add(String.format("%-4s 无里程碑任务（该档位无法判定）", NAMES[i]));
                continue;
            }
            UUID questId = new UUID(id[0], id[1]);
            boolean exists = questExists(questId);
            boolean done = exists && isComplete(effective, id[0], id[1]);
            out.add(String.format("%-4s 任务%s  %s（%s）",
                NAMES[i],
                exists ? "存在" : "缺失",
                done ? "已完成" : "未完成",
                questId));
        }
        return out;
    }

    /** 里程碑任务是否真的在任务库里 —— 与「是否完成」是两回事，必须分开判。 */
    private static boolean questExists(UUID questId) {
        try {
            return mGetQuest.invoke(questDb, questId) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 按玩家 UUID 反查在线玩家对象，只为拿到 questing UUID。只在主线程调用。 */
    private static EntityPlayer findByUuid(UUID playerId) {
        try {
            net.minecraft.server.MinecraftServer server = net.minecraft.server.MinecraftServer.getServer();
            if (server == null) return null;
            for (Object o : server.getConfigurationManager().playerEntityList) {
                if (!(o instanceof EntityPlayer)) continue;
                EntityPlayer p = (EntityPlayer) o;
                if (playerId.equals(p.getUniqueID())) return p;
            }
        } catch (Throwable ignored) {}
        return null;
    }
}

package dev.dsmnh.horizon.chat.chat;

import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;

import dev.dsmnh.horizon.chat.HorizonChat;
import dev.dsmnh.horizon.chat.config.Config;

/**
 * 世界（维度）显示名解析。
 *
 * <p>名字存在主世界文件夹里，随存档走，换服务端目录不用重配：
 * <ul>
 *   <li>{@value #FILE_NAME}：按维度 ID 的通用世界名，用 {@code /gtchat world set} 维护；</li>
 *   <li>{@value #HOME_FILE_NAME}：家园世界名，键是家园编号，用 {@code /gtchat home} 维护。</li>
 * </ul>
 *
 * <p>显示名按下面的顺序取第一个命中的：
 * <ol>
 *   <li>家园世界先查家园名表（{@code PERSONAL_DIM_204} 查 204）；</li>
 *   <li>世界名表里该维度的名字；</li>
 *   <li>内置维度表（按 dimid）；</li>
 *   <li>provider 英文名的中英对照表（外域、末地这类）；</li>
 *   <li>家园世界缺省显示为 {@code 家园 #180}；</li>
 *   <li>再回退到 provider 名，最后是世界文件夹名。</li>
 * </ol>
 *
 * <p>原先这里读 Multiverse 的 {@code plugins/Multiverse-Core/worlds.yml} 取 alias，
 * 那个插件下线后 alias 文件不再存在（Thermos 上本来也会被重写成空），
 * 因此名字改由本模组自己保存。
 *
 * <p>线程：{@link #reloadIfChanged()} 由主线程驱动，每 100 tick 检查一次文件时间戳，
 * {@link #display} 只读内存，网络线程渲染聊天时可以直接用。
 */
public final class WorldNames {

    /** 通用世界名文件：放在主世界文件夹下 */
    public static final String FILE_NAME = "gtnchat-worlds.yml";
    /** 家园世界名文件：放在主世界文件夹下，和通用表分开，避免服主误删 */
    public static final String HOME_FILE_NAME = "gtnchat-homes.yml";

    /** PERSONAL_DIM_<n>：GTNH personalspace 的个人花园世界，后缀就是它的维度 ID */
    private static final String PERSONAL_PREFIX = "PERSONAL_DIM";

    /** 按 dimid 的内置中文名 */
    private static final Map<Integer, String> BY_DIM = new HashMap<Integer, String>();
    /** provider 英文名（小写）→ 中文名，覆盖没进内置表、但名字固定的模组维度 */
    private static final Map<String, String> BY_PROVIDER = new HashMap<String, String>();

    static {
        BY_DIM.put(-1, "下界");
        BY_DIM.put(0, "主世界");
        BY_DIM.put(1, "末地");
        BY_DIM.put(7, "暮色森林");
        BY_DIM.put(-100, "深空");
        BY_DIM.put(-112, "深渊");

        // 神秘时代及其附属
        BY_PROVIDER.put("outer lands", "外域");
        BY_PROVIDER.put("the outer lands", "外域");
        BY_PROVIDER.put("eldritch", "外域");
        // 神秘视界 / 神秘进阶等附属
        BY_PROVIDER.put("mirror", "镜像世界");
        BY_PROVIDER.put("pocket plane", "口袋位面");
        BY_PROVIDER.put("spirit world", "灵魂世界");
        BY_PROVIDER.put("torment", "折磨之地");
        BY_PROVIDER.put("bedrock", "基岩世界");
        BY_PROVIDER.put("underdark", "幽暗地域");
        BY_PROVIDER.put("the last millenium", "终末千年");
        BY_PROVIDER.put("last millenium", "终末千年");
        BY_PROVIDER.put("dimensiondarkworld", "暗黑世界");
        BY_PROVIDER.put("spectreworld", "幽灵世界");
        // 原版英文名
        BY_PROVIDER.put("nether", "下界");
        BY_PROVIDER.put("overworld", "主世界");
        BY_PROVIDER.put("the end", "末地");
        BY_PROVIDER.put("end", "末地");
        BY_PROVIDER.put("twilight forest", "暮色森林");
        BY_PROVIDER.put("the twilight forest", "暮色森林");
    }

    private static final String WORLDS_HEADER =
        "# 世界显示名。本文件随存档保存在主世界文件夹里，换服务端目录时不用重新配。\n"
            + "#\n"
            + "# 键是维度 ID（负数表示下界这类特殊维度），值是聊天里显示的名字。\n"
            + "# 没写在这里的世界按内置维度表显示；家园世界另有 gtnchat-homes.yml。\n"
            + "# 在游戏里用 /gtchat world set 命名；命令会按维度排序重写本文件，\n"
            + "# 手工添加的条目会保留，手工添加的注释不会。\n";

    private static final String HOMES_HEADER =
        "# 家园世界的显示名。键是家园编号（家园 #180 的 180），值是聊天里显示的名字。\n"
            + "#\n"
            + "# 用 /gtchat home <编号> <名字> 维护；没写在这里的家园显示为「家园 #编号」。\n"
            + "# 命令会按编号排序重写本文件，手工添加的条目会保留，手工添加的注释不会。\n";

    private static final NameFile WORLDS = new NameFile(FILE_NAME, WORLDS_HEADER, "worlds");
    private static final NameFile HOMES = new NameFile(HOME_FILE_NAME, HOMES_HEADER, "homes");

    private WorldNames() {}

    /** 服务端启动时定位名字文件；{@code worldDir} 是主世界文件夹。 */
    public static void init(File worldDir) {
        try {
            WORLDS.bind(worldDir);
            HOMES.bind(worldDir);
        } catch (Throwable t) {
            WORLDS.bind(null);
            HOMES.bind(null);
        }
        // 旧配置里的 world-names 只在文件还不存在时搬一次，之后不再读取
        try {
            int moved = WORLDS.importLegacy(Config.worldNames);
            if (moved > 0) {
                HorizonChat.LOG.info("已把 config.yml 的 world-names 迁移到 " + WORLDS.filePath()
                    + "（" + moved + " 条），原配置节可以删除");
            }
        } catch (Throwable t) {
            HorizonChat.LOG.warn("迁移 world-names 失败", t);
        }
        WORLDS.createIfMissing();
        HOMES.createIfMissing();
        reload();
        HorizonChat.LOG.info("世界名: " + WORLDS.count() + " 条，家园名: " + HOMES.count()
            + " 条，文件 " + WORLDS.filePath());
    }

    /** 玩家当前世界的显示名；任何一层命中就返回，不会返回 null */
    public static String of(EntityPlayerMP player) {
        if (player == null) return "";
        try {
            int dim = player.worldObj.provider.dimensionId;
            String folder = player.worldObj.provider.getSaveFolder();
            if (folder == null || folder.isEmpty()) {
                folder = player.worldObj.getWorldInfo().getWorldName();
            }
            String provider = player.worldObj.provider.getDimensionName();
            return display(folder, dim, provider);
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 玩家当前世界的原始标识，给悬停提示用：家园世界返回存档目录名
     * （{@code PERSONAL_DIM_180}），主世界返回 {@code world}，其它维度返回
     * provider 的存档目录名，没有单独目录时是 {@code DIM<维度>}。
     *
     * <p>取不出时返回空串 —— 悬停里少一行比显示一个占位符好。
     */
    public static String ofId(EntityPlayerMP player) {
        if (player == null) return "";
        try {
            String folder = player.worldObj.provider.getSaveFolder();
            if (folder != null && !folder.isEmpty()) return folder;
            return describeWorldId(player.worldObj.provider.dimensionId);
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 维度 ID 对应的原始目录名。
     *
     * <p>沿用 Minecraft 自己的命名：主世界是 {@code world}，其它维度是 {@code DIM<维度>}
     * （provider 有存档目录时用那个目录名，家园世界即 {@code PERSONAL_DIM_<编号>}）。
     */
    public static String describeWorldId(int dim) {
        return dim == 0 ? "world" : "DIM" + dim;
    }

    /** 解析显示名；任何一层命中就返回，不会返回 null */
    public static String display(String worldName, int dim, String provider) {
        String raw = worldName == null ? "" : worldName;

        if (isPersonal(raw)) {
            Integer home = homeNumber(raw, dim);
            if (home != null) {
                String homeName = HOMES.nameOf(home);
                if (homeName != null && !homeName.isEmpty()) return homeName;
            }
        }

        String named = WORLDS.nameOf(dim);
        if (named != null && !named.isEmpty()) return named;

        String byDim = BY_DIM.get(dim);
        if (byDim != null) return byDim;

        String byProvider = provider == null ? null : BY_PROVIDER.get(provider.trim().toLowerCase(Locale.ROOT));
        if (byProvider != null) return byProvider;

        if (isPersonal(raw)) {
            int cut = raw.lastIndexOf('_');
            String num = cut >= 0 && cut + 1 < raw.length() ? raw.substring(cut + 1) : "";
            return num.isEmpty() ? "家园世界" : "家园 #" + num;
        }

        if (provider != null && !provider.isEmpty() && !provider.equals(raw)) return provider;
        return raw.isEmpty() ? ("DIM" + dim) : raw;
    }

    public static boolean isPersonal(String worldName) {
        return worldName != null && worldName.startsWith(PERSONAL_PREFIX);
    }

    /**
     * 家园编号：优先取文件夹名后缀（{@code PERSONAL_DIM_204} → 204），
     * 拿不到时退回维度 ID（personalspace 的存档目录就是按维度 ID 命名的）。
     */
    public static Integer homeNumber(String worldName, int dim) {
        if (worldName != null && worldName.startsWith(PERSONAL_PREFIX)) {
            int cut = worldName.lastIndexOf('_');
            if (cut >= 0 && cut + 1 < worldName.length()) {
                Integer n = NameFile.toInt(worldName.substring(cut + 1));
                if (n != null) return n;
            }
        }
        return Integer.valueOf(dim);
    }

    // ---------------------------------------------------------------- 世界名

    public static String worldsFile() {
        return WORLDS.filePath();
    }

    public static int worldCount() {
        return WORLDS.count();
    }

    public static Map<Integer, String> worlds() {
        return WORLDS.snapshot();
    }

    public static String worldNameOf(int dim) {
        return WORLDS.nameOf(dim);
    }

    public static boolean setWorld(int dim, String name) {
        return WORLDS.setName(dim, name);
    }

    public static boolean removeWorld(int dim) {
        return WORLDS.removeName(dim);
    }

    // ---------------------------------------------------------------- 家园名

    public static String homesFile() {
        return HOMES.filePath();
    }

    public static int homeCount() {
        return HOMES.count();
    }

    public static Map<Integer, String> homes() {
        return HOMES.snapshot();
    }

    public static String homeNameOf(int number) {
        return HOMES.nameOf(number);
    }

    public static boolean setHome(int number, String name) {
        return HOMES.setName(number, name);
    }

    public static boolean removeHome(int number) {
        return HOMES.removeName(number);
    }

    /** 最近一次写入失败的原因，成功时为 null */
    public static String lastError() {
        String e = WORLDS.lastError;
        return e != null ? e : HOMES.lastError;
    }

    private static final int POLL_TICKS = 100;
    private static int ticks;

    /** 管理员明确要求重读时，不依赖文件系统时间戳的精度。 */
    public static void reload() {
        ticks = 0;
        WORLDS.reload();
        HOMES.reload();
    }

    /** 在主线程轮询；未到检查周期时不访问文件系统。 */
    public static void reloadIfChanged() {
        if (++ticks < POLL_TICKS) return;
        ticks = 0;
        WORLDS.reloadIfChanged();
        HOMES.reloadIfChanged();
    }

    /** 把命令参数解析成维度 ID（接受 180、#180、'180'），失败返回 null */
    public static Integer toDim(String text) {
        return NameFile.toInt(text);
    }

    // ------------------------------------------------------ 传送用的反查（只读）

    /**
     * 内置维度名（按 dimid）的只读副本。
     *
     * <p>给传送命令做名字反查用。返回副本而不是原表，避免调用方无意改动内置表 ——
     * 这张表是「没配置世界名时的兜底显示名」，被改了会影响所有聊天行的显示。
     */
    public static Map<Integer, String> builtinByDim() {
        return new HashMap<Integer, String>(BY_DIM);
    }

    /**
     * provider 英文名（小写）→ 中文名的只读副本。
     *
     * <p>只在维度已加载、拿得到 provider 名时才用得上，见 {@code DimResolver}。
     */
    public static Map<String, String> builtinByProvider() {
        return new HashMap<String, String>(BY_PROVIDER);
    }

    /**
     * 已加载世界的 provider 名（小写）→ 维度 ID。
     *
     * <p><b>只遍历已加载的维度，不加载任何世界</b>：解析一个名字不应该把整张世界表
     * 拉进内存。未加载的维度仍可用 ID 或 {@code dimN} 传过去。
     */
    public static Map<String, Integer> loadedProviderIndex() {
        Map<String, Integer> out = new HashMap<String, Integer>();
        try {
            for (net.minecraft.world.WorldServer world : loadedWorlds()) {
                if (world == null || world.provider == null) continue;
                String name = world.provider.getDimensionName();
                if (name == null) continue;
                String key = name.trim().toLowerCase(Locale.ROOT);
                if (key.isEmpty()) continue;
                if (!out.containsKey(key)) out.put(key, Integer.valueOf(world.provider.dimensionId));
            }
        } catch (Throwable ignored) {
            // 拿不到世界列表时退化为「只支持 ID 与内置名」
        }
        return out;
    }

    /** 当前已加载的 WorldServer 列表；取不到时返回空数组。 */
    private static java.util.List<net.minecraft.world.WorldServer> loadedWorlds() {
        java.util.List<net.minecraft.world.WorldServer> out =
            new java.util.ArrayList<net.minecraft.world.WorldServer>();
        try {
            Integer[] ids = net.minecraftforge.common.DimensionManager.getIDs();
            if (ids == null) return out;
            for (Integer id : ids) {
                if (id == null) continue;
                net.minecraft.world.WorldServer world =
                    net.minecraftforge.common.DimensionManager.getWorld(id.intValue());
                if (world != null) out.add(world);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 供调试用：当前世界名的小写化比对 */
    static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}

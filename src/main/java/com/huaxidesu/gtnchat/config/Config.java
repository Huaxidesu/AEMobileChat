package com.huaxidesu.gtnchat.config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.huaxidesu.gtnchat.GTNHChat;

/**
 * 配置加载。两份文件都在 {@code config/gtnchat/} 下，缺文件时写一份带注释的默认值出来。
 *
 * <p>重载整体替换，不做增量更新：规则表和样式表在渲染时被整表读取，
 * 逐条打补丁只会让「文件里写的」和「内存里跑的」不一致。
 */
public final class Config {

    public static File dir;

    public static boolean debug = false;

    public static String serverId = "server1";
    public static String serverDisplay = "服务器";

    public static int maxLength = 256;
    /** 名字留边口径，见 {@link com.huaxidesu.gtnchat.chat.ChatHeads} */
    public static final int CHAT_HEADS_AUTO = 0;
    public static final int CHAT_HEADS_ON = 1;
    public static final int CHAT_HEADS_OFF = 2;
    public static int chatHeads = CHAT_HEADS_AUTO;
    public static final List<Rule> rules = new ArrayList<Rule>();
    public static final Map<String, Style> styles = new LinkedHashMap<String, Style>();
    /** 旧版本的世界名配置；只在首次启动迁移到世界文件夹时读取一次，不参与显示 */
    public static final Map<Integer, String> worldNames = new LinkedHashMap<Integer, String>();

    public static boolean relayEnabled = true;
    public static String relayChannel = "gtnchat";
    /** 本服自己的协议版本，也是「接收端能读到的最高版本」 */
    public static int relayProtocol = 1;
    /**
     * 还能读懂的最低协议版本。接收端接受 {@code [relayMinProtocol, relayProtocol]} 区间，
     * 不再要求严格相等 —— 这样服务端升了版本、客户端没升也照样能通。
     *
     * <p><b>这是对外的承诺</b>：只要写着 1，就等于保证仍能正确解析协议 1 的帧。
     * 动了帧结构（magic / 长度 / type 编码 / 已有字段的含义）就必须同一次把它抬上去，
     * 否则旧帧不是被丢弃，而是被读成乱码 —— 那比丢弃更难查。
     */
    public static int relayMinProtocol = 1;
    public static boolean relayKeepClick = false;
    /**
     * 灰化的出厂默认值。
     *
     * <p>解析时必须用它、不能用字段自己当前的值作缺省：{@code Config.reload()} 整体重载，
     * 若缺省取字段现值，那么「先把 {@code gray-remote} 改成 false、再把这行删掉」
     * 会一直停在 false —— 配置里已经没有这个键，行为却回不到默认，排查时极难发现。
     * 这类「删掉键应当回到出厂值」的默认值都要写成独立常量。
     */
    public static final boolean RELAY_GRAY_REMOTE_DEFAULT = true;

    /**
     * 别的子服转发来的<b>玩家聊天</b>是否整条灰化。
     *
     * <p>只影响接收端：本服自己的聊天、以及本服发出的消息在别服的表现，
     * 各自按那台服的配置走。系统播报不受本开关控制 —— 它一直是灰的
     * （见 {@code ChatRelay.renderBroadcast}），且带来源服前缀。
     */
    public static boolean relayGrayRemote = RELAY_GRAY_REMOTE_DEFAULT;
    /** 跨服消息是否额外写一条带来源的日志（便于在控制台检索日志） */
    public static boolean relayLog = true;

    /** 系统播报跨服同步总开关（BanItem / 管理播报 / 高频红石 / 核爆 / say 等） */
    public static boolean broadcastEnabled = true;
    /** 单条跨服播报的最大字符数，超出截断：播报里可能有坐标与物品名，留足但不放任 */
    public static int broadcastMaxLength = 256;
    /** 玩家升入新电压档时的全服播报 */
    public static boolean voltageAnnounce = true;
    /** 电压播报的文案，{@code {player}} 与 {@code {voltage}} 会被替换 */
    public static String voltageLayout = "&e{player} &7已进入 &f{voltage} &7阶段";

    public static boolean achievementEnabled = true;
    public static String achievementLayout = "&e{player} &7达成了成就 &b{achievement}";

    public static boolean neiEnabled = true;
    public static String neiLayout = "&e{player} &7分享了 {item}";
    /**
     * 单次 NEI 分享允许的最大 NBT 字节数（未压缩），{@code 0} 表示关闭守卫。
     *
     * <p>越界值在 {@link #reload()} 里被钳制到
     * {@code [NeiLink.MIN_SHARE_BYTES, NeiLink.MAX_SHARE_BYTES_LIMIT]}：
     * 太小会误拒正常分享，太大则贴近 1.7.10 单包 {@code writeShort} 的 32767 硬上限。
     */
    public static int neiMaxShareBytes = 8192;

    /** 最近一次加载失败的原因，给 {@code /gtchat reload} 回显用。 */
    public static String lastError = null;

    private Config() {}

    public static void init(File configDir) {
        dir = configDir;
        if (!dir.exists() && !dir.mkdirs()) {
            GTNHChat.LOG.warn("无法创建配置目录: " + dir.getAbsolutePath());
        }
        ensure("config.yml");
        ensure("style.yml");
        reload();
    }

    private static void ensure(String name) {
        File target = new File(dir, name);
        if (target.exists()) return;
        InputStream in = Config.class.getResourceAsStream("/defaults/" + name);
        if (in == null) {
            GTNHChat.LOG.warn("默认配置资源缺失: " + name);
            return;
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            FileOutputStream fos = new FileOutputStream(target);
            try {
                fos.write(out.toByteArray());
            } finally {
                fos.close();
            }
        } catch (Exception e) {
            GTNHChat.LOG.warn("写入默认配置失败: " + name, e);
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {}
        }
    }

    public static synchronized void reload() {
        lastError = null;
        // 布局与规则缓存是从配置派生的，重载后必须作废
        com.huaxidesu.gtnchat.chat.ChatFormat.invalidate();
        try {
            Map<String, Object> root = Yaml.parse(read("config.yml"));
            Map<String, Object> server = map(root.get("server"));
            serverId = str(server.get("id"), serverId);
            serverDisplay = str(server.get("display"), serverDisplay);

            Map<String, Object> chat = map(root.get("chat"));
            maxLength = num(chat.get("max-length"), maxLength);
            chatHeads = headsMode(chat.get("chat-heads"), chatHeads);
            parseRules(map(chat.get("rules")));

            worldNames.clear();
            for (Map.Entry<String, Object> e : map(root.get("world-names")).entrySet()) {
                try {
                    worldNames.put(Integer.valueOf(e.getKey().trim()), str(e.getValue(), e.getKey()));
                } catch (NumberFormatException ignored) {}
            }

            Map<String, Object> relay = map(root.get("relay"));
            relayEnabled = bool(relay.get("enabled"), relayEnabled);
            relayChannel = str(relay.get("channel"), relayChannel);
            relayProtocol = num(relay.get("protocol"), relayProtocol);
            relayMinProtocol = num(relay.get("min-protocol"), relayMinProtocol);
            // 写反了（min > 自己的版本）会导致任何一端都无法接收，按自身的版本号作为缺省值并写入日志
            if (relayMinProtocol < 1 || relayMinProtocol > relayProtocol) {
                GTNHChat.LOG.warn("relay.min-protocol 超出范围（" + relayMinProtocol + "），已按 " + relayProtocol + " 处理");
                relayMinProtocol = relayProtocol;
            }
            relayKeepClick = bool(relay.get("keep-click"), relayKeepClick);
            relayGrayRemote = bool(relay.get("gray-remote"), RELAY_GRAY_REMOTE_DEFAULT);
            relayLog = bool(relay.get("log"), relayLog);

            Map<String, Object> bc = map(root.get("broadcast"));
            broadcastEnabled = bool(bc.get("enabled"), broadcastEnabled);
            broadcastMaxLength = num(bc.get("max-length"), broadcastMaxLength);
            if (broadcastMaxLength < 32) broadcastMaxLength = 32;
            voltageAnnounce = bool(bc.get("voltage-announce"), voltageAnnounce);
            voltageLayout = str(bc.get("voltage-layout"), voltageLayout);

            Map<String, Object> ach = map(root.get("achievements"));
            achievementEnabled = bool(ach.get("enabled"), achievementEnabled);
            achievementLayout = str(ach.get("layout"), achievementLayout);

            Map<String, Object> nei = map(root.get("nei"));
            neiEnabled = bool(nei.get("enabled"), neiEnabled);
            neiLayout = str(nei.get("layout"), neiLayout);
            neiMaxShareBytes = shareBytes(nei.get("max-share-bytes"), neiMaxShareBytes);

            debug = bool(root.get("debug"), debug);

            parseStyles(Yaml.parse(read("style.yml")));

            if (rules.isEmpty()) {
                rules.add(new Rule("default", "&6[&e{server}&6]{world}{player}&r: {message}", null, -1));
            }
        } catch (Exception e) {
            lastError = e.toString();
            GTNHChat.LOG.warn("配置加载失败，沿用上一次的值", e);
        }
    }

    private static void parseRules(Map<String, Object> section) {
        rules.clear();
        for (Map.Entry<String, Object> e : section.entrySet()) {
            Map<String, Object> body = map(e.getValue());
            String layout = str(body.get("layout"), null);
            if (layout == null || layout.isEmpty()) {
                GTNHChat.LOG.warn("规则 " + e.getKey() + " 没有 layout，已跳过");
                continue;
            }
            String permission = str(body.get("permission"), null);
            if (permission != null && permission.isEmpty()) permission = null;
            int op = body.containsKey("op") ? num(body.get("op"), -1) : -1;
            rules.add(new Rule(e.getKey(), layout, permission, op));
        }
    }

    private static void parseStyles(Map<String, Object> root) {
        styles.clear();
        for (Map.Entry<String, Object> e : root.entrySet()) {
            Map<String, Object> body = map(e.getValue());
            String text = str(body.get("text"), "");
            List<String> hover = new ArrayList<String>();
            Object rawHover = body.get("hover");
            if (rawHover instanceof List) {
                for (Object o : (List<?>) rawHover) hover.add(String.valueOf(o));
            } else if (rawHover instanceof String && !((String) rawHover).isEmpty()) {
                hover.add((String) rawHover);
            }
            Map<String, Object> click = map(body.get("click"));
            List<String> finalHover = ensureVoltageHover(e.getKey(), hover);
            styles.put(e.getKey(), new Style(text, finalHover, str(click.get("action"), ""), str(click.get("value"), "")));
        }
    }

    /**
     * 给名字片段的悬停补一行电压。
     *
     * <p>已有服务器的 {@code style.yml} 是旧版本写出的，不会自动补新占位符 ——
     * {@link #ensure} 只在文件不存在时才落默认值。而「升级后悬停里看不到电压」
     * 是必然发生的，因此在这里补。已有 {@code {voltage}} 就不重复加。
     *
     * <p>插入位置按片段区分：玩家的悬停第一行是名字，电压跟在后面；
     * 管理员的悬停里第一行是名字、第二行是「管理员」标记，电压放在标记之后，
     * 这样「管理员」这个身份仍然紧跟名字，不会被电压隔开。
     */
    private static List<String> ensureVoltageHover(String styleName, List<String> hover) {
        if (!"player".equals(styleName) && !"playerop".equals(styleName)) return hover;
        for (String line : hover) {
            if (line != null && line.contains("{voltage}")) return hover;
        }
        int insertAt = "playerop".equals(styleName) ? Math.min(2, hover.size()) : Math.min(1, hover.size());
        List<String> out = new ArrayList<String>(hover.size() + 1);
        out.addAll(hover.subList(0, insertAt));
        // 电压值自带 GT 原生颜色（如 §eHV），因此这里不能再用 &f 覆盖它
        out.add("&6电压: {voltage}");
        out.addAll(hover.subList(insertAt, hover.size()));
        GTNHChat.LOG.info("已为样式片段 " + styleName + " 的悬停补上电压行");
        return out;
    }

    private static String read(String name) throws Exception {
        File f = new File(dir, name);
        if (!f.exists()) return "";
        byte[] data = new byte[(int) f.length()];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n < 0) break;
                off += n;
            }
        } finally {
            in.close();
        }
        return new String(data, "UTF-8");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        if (o instanceof Map) return (Map<String, Object>) o;
        return new LinkedHashMap<String, Object>();
    }

    private static String str(Object o, String def) {
        if (o == null) return def;
        return String.valueOf(o);
    }

    private static int num(Object o, int def) {
        if (o == null) return def;
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static boolean bool(Object o, boolean def) {
        if (o == null) return def;
        String s = String.valueOf(o).trim();
        if ("true".equalsIgnoreCase(s)) return true;
        if ("false".equalsIgnoreCase(s)) return false;
        return def;
    }

    /** {@code chat-heads}：auto / on / off，也接受 true / false */
    private static int headsMode(Object o, int def) {
        if (o == null) return def;
        String s = String.valueOf(o).trim();
        if ("on".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s)) return CHAT_HEADS_ON;
        if ("off".equalsIgnoreCase(s) || "false".equalsIgnoreCase(s)) return CHAT_HEADS_OFF;
        if ("auto".equalsIgnoreCase(s)) return CHAT_HEADS_AUTO;
        return def;
    }

    /**
     * {@code nei.max-share-bytes}：{@code 0} 关闭守卫，其余钳制到
     * {@code [MIN_SHARE_BYTES, MAX_SHARE_BYTES_LIMIT]}。
     */
    private static int shareBytes(Object o, int def) {
        int v = num(o, def);
        if (v == 0) return 0;
        int lo = com.huaxidesu.gtnchat.nei.NeiLink.MIN_SHARE_BYTES;
        int hi = com.huaxidesu.gtnchat.nei.NeiLink.MAX_SHARE_BYTES_LIMIT;
        if (v < lo || v > hi) {
            int clamped = v < lo ? lo : hi;
            GTNHChat.LOG.warn("nei.max-share-bytes 超出范围（" + v + "），已按 " + clamped
                + " 处理：允许 0 或 " + lo + "~" + hi);
            return clamped;
        }
        return v;
    }
}

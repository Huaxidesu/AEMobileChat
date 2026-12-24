package dev.dsmnh.horizon.chat.config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.dsmnh.horizon.chat.HorizonChat;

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
    /** 名字留边口径，见 {@link dev.dsmnh.horizon.chat.chat.ChatHeads} */
    public static final int CHAT_HEADS_AUTO = 0;
    public static final int CHAT_HEADS_ON = 1;
    public static final int CHAT_HEADS_OFF = 2;
    public static int chatHeads = CHAT_HEADS_AUTO;
    /** 同一广播的 S02PacketChat 是否复用已生成的 JSON。缺省值必须独立于字段现值。 */
    public static final boolean CHAT_JSON_CACHE_DEFAULT = true;
    public static boolean chatJsonCache = CHAT_JSON_CACHE_DEFAULT;
    /** {@code @} 提醒标题的出厂样式；字段缺省值必须独立于字段现值，删掉配置项才能回到出厂。 */
    public static final boolean MENTION_ENABLED_DEFAULT = true;
    public static final String MENTION_TITLE_DEFAULT = "&6&l有人@你";
    public static final String MENTION_SUBTITLE_DEFAULT = "&b@{player}";
    public static final int MENTION_FADE_IN_DEFAULT = 10;
    public static final int MENTION_STAY_DEFAULT = 50;
    public static final int MENTION_FADE_OUT_DEFAULT = 20;
    public static boolean mentionEnabled = MENTION_ENABLED_DEFAULT;
    public static String mentionTitle = MENTION_TITLE_DEFAULT;
    public static String mentionSubtitle = MENTION_SUBTITLE_DEFAULT;
    public static int mentionFadeIn = MENTION_FADE_IN_DEFAULT;
    public static int mentionStay = MENTION_STAY_DEFAULT;
    public static int mentionFadeOut = MENTION_FADE_OUT_DEFAULT;
    // 聊天渲染可能发生在网络线程；重载时整份替换、不原地 clear，读侧无需加锁。
    public static volatile List<Rule> rules = Collections.<Rule>emptyList();
    public static volatile Map<String, Style> styles = Collections.<String, Style>emptyMap();
    /** 旧版本的世界名配置；只在首次启动迁移到世界文件夹时读取一次，不参与显示 */
    public static volatile Map<Integer, String> worldNames = Collections.<Integer, String>emptyMap();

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

    /**
     * 「只在本服显示」的出厂前缀表。
     *
     * <p>与 {@code RELAY_GRAY_REMOTE_DEFAULT} 同一个道理：缺省值必须写成独立常量，
     * 不能取字段当前值 —— 否则「先改配置、再删掉配置项」会一直停在改过的值上。
     */
    public static final List<String> BROADCAST_LOCAL_PREFIXES_DEFAULT =
        java.util.Collections.unmodifiableList(java.util.Arrays.asList(
            "【自动保存】", "【自动重启】", "【计划重启】", "【手动关服】", "【手动重启】"));

    /** 系统播报跨服同步总开关（BanItem / 管理播报 / 高频红石 / 核爆 / say 等） */
    public static boolean broadcastEnabled = true;
    /** 单条跨服播报的最大字符数，超出截断：播报里可能有坐标与物品名，留足但不放任 */
    public static int broadcastMaxLength = 256;
    /**
     * 以这些前缀开头的播报只在本服显示，不跨服。
     *
     * <p><b>为什么需要</b>：MCDR 的自动保存与重启是<b>每台子服各自按自己排期执行</b>的，
     * 两台服同时开着就会各播一遍，再互相转发一遍 —— 玩家在两服看到的都是双份，表现为刷屏。
     * 这类事件与「别的服发生了什么」无关，玩家没有跨服知道它的必要。
     *
     * <p>前缀取自 MCDR 插件 {@code AutoSaveRestart} 的默认文案。生产若改过文案，
     * 需要把新前缀加进 {@code broadcast.local-prefixes}。
     */
    public static List<String> broadcastLocalPrefixes = new ArrayList<String>(BROADCAST_LOCAL_PREFIXES_DEFAULT);

    private static final boolean DEFAULT_LOAD_DIMENSION = true;
    private static final int DEFAULT_SPAWN_SEARCH = 16;

    /**
     * 传送时允许加载尚未加载的维度。
     *
     * <p>这是 {@code /gtchat tpx <维度>} 能传到「从没去过的世界」的前提：原版
     * {@code worldServerForDimension} 在目标世界不在内存里时会把它加载进来。
     * 关掉后本模组只允许传送到已加载的维度，未加载的直接拒绝并回显。
     */
    public static boolean teleportLoadDimension = DEFAULT_LOAD_DIMENSION;
    /** 出生点上下各自的最大搜索距离；0 表示不检查方块。 */
    public static int teleportSpawnSearch = DEFAULT_SPAWN_SEARCH;

    /** 玩家升入新电压档时的全服播报 */
    public static boolean voltageAnnounce = true;
    /** 电压播报的文案，{@code {player}} 与 {@code {voltage}} 会被替换 */
    public static String voltageLayout = "&e{player} &7已进入 &f{voltage} &7阶段";

    public static boolean achievementEnabled = true;
    public static String achievementLayout = "&e{player} &7达成了成就 &b{achievement}";

    public static boolean neiEnabled = true;
    public static String neiLayout = "&e{player} &7分享了 {item}";

    // 服务端管理工具：/gtchat:kickall、/gtchat:kick、/gtchat:broadcast 及其 Essentials 兼容入口。
    // 检测到 Essentials 已启用时整套自动禁用；此处只保存管理员配置，不保存运行时检测结果。
    public static final boolean SERVER_TOOLS_KICKALL_ENABLED_DEFAULT = true;
    public static final boolean SERVER_TOOLS_KICK_ENABLED_DEFAULT = true;
    public static final boolean SERVER_TOOLS_BROADCAST_ENABLED_DEFAULT = true;
    public static final String SERVER_TOOLS_KICKALL_FORMAT_DEFAULT = "&c{server} 正在停服维护：&f{reason}";
    public static final String SERVER_TOOLS_KICKALL_REASON_DEFAULT = "服务器正在维护，请稍后重新连接。";
    public static final boolean SERVER_TOOLS_KICKALL_PROXY_DEFAULT = true;
    public static final String SERVER_TOOLS_KICK_FORMAT_DEFAULT = "&c你已被 {server} 踢出：&f{reason}";
    public static final String SERVER_TOOLS_KICK_REASON_DEFAULT = "被管理员移出服务器。";
    public static final boolean SERVER_TOOLS_KICK_NOTIFY_DEFAULT = true;
    public static final String SERVER_TOOLS_BROADCAST_FORMAT_DEFAULT = "&6[全服公告] &f{message}";
    public static boolean serverToolsKickAllEnabled = SERVER_TOOLS_KICKALL_ENABLED_DEFAULT;
    public static String serverToolsKickAllFormat = SERVER_TOOLS_KICKALL_FORMAT_DEFAULT;
    public static String serverToolsKickAllDefaultReason = SERVER_TOOLS_KICKALL_REASON_DEFAULT;
    public static boolean serverToolsKickAllNotifyProxy = SERVER_TOOLS_KICKALL_PROXY_DEFAULT;
    public static boolean serverToolsKickEnabled = SERVER_TOOLS_KICK_ENABLED_DEFAULT;
    public static String serverToolsKickFormat = SERVER_TOOLS_KICK_FORMAT_DEFAULT;
    public static String serverToolsKickDefaultReason = SERVER_TOOLS_KICK_REASON_DEFAULT;
    public static boolean serverToolsKickNotifyOps = SERVER_TOOLS_KICK_NOTIFY_DEFAULT;
    public static boolean serverToolsBroadcastEnabled = SERVER_TOOLS_BROADCAST_ENABLED_DEFAULT;
    public static String serverToolsBroadcastFormat = SERVER_TOOLS_BROADCAST_FORMAT_DEFAULT;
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
            HorizonChat.LOG.warn("无法创建配置目录: " + dir.getAbsolutePath());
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
            HorizonChat.LOG.warn("默认配置资源缺失: " + name);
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
            HorizonChat.LOG.warn("写入默认配置失败: " + name, e);
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {}
        }
    }

    public static synchronized void reload() {
        lastError = null;
        try {
            Map<String, Object> root = Yaml.parse(read("config.yml"));
            Map<String, Object> server = map(root.get("server"));
            serverId = str(server.get("id"), serverId);
            serverDisplay = str(server.get("display"), serverDisplay);

            Map<String, Object> chat = map(root.get("chat"));
            maxLength = num(chat.get("max-length"), maxLength);
            chatHeads = headsMode(chat.get("chat-heads"), chatHeads);
            chatJsonCache = bool(chat.get("json-cache"), CHAT_JSON_CACHE_DEFAULT);
            List<Rule> newRules = parseRules(map(chat.get("rules")));
            if (newRules.isEmpty()) {
                newRules.add(new Rule("default", "&6[&e{server}&6]{world}{player}&r: {message}", null, -1));
            }
            rules = Collections.unmodifiableList(newRules);

            Map<Integer, String> newWorldNames = new LinkedHashMap<Integer, String>();
            for (Map.Entry<String, Object> e : map(root.get("world-names")).entrySet()) {
                try {
                    newWorldNames.put(Integer.valueOf(e.getKey().trim()), str(e.getValue(), e.getKey()));
                } catch (NumberFormatException ignored) {}
            }
            worldNames = Collections.unmodifiableMap(newWorldNames);

            Map<String, Object> relay = map(root.get("relay"));
            relayEnabled = bool(relay.get("enabled"), relayEnabled);
            relayChannel = str(relay.get("channel"), relayChannel);
            relayProtocol = num(relay.get("protocol"), relayProtocol);
            relayMinProtocol = num(relay.get("min-protocol"), relayMinProtocol);
            // 写反了（min > 自己的版本）会导致任何一端都无法接收，按自身的版本号作为缺省值并写入日志
            if (relayMinProtocol < 1 || relayMinProtocol > relayProtocol) {
                HorizonChat.LOG.warn("relay.min-protocol 超出范围（" + relayMinProtocol + "），已按 " + relayProtocol + " 处理");
                relayMinProtocol = relayProtocol;
            }
            relayKeepClick = bool(relay.get("keep-click"), relayKeepClick);
            relayGrayRemote = bool(relay.get("gray-remote"), RELAY_GRAY_REMOTE_DEFAULT);
            relayLog = bool(relay.get("log"), relayLog);

            Map<String, Object> bc = map(root.get("broadcast"));
            broadcastEnabled = bool(bc.get("enabled"), broadcastEnabled);
            broadcastMaxLength = num(bc.get("max-length"), broadcastMaxLength);
            if (broadcastMaxLength < 32) broadcastMaxLength = 32;
            broadcastLocalPrefixes = parsePrefixes(bc.get("local-prefixes"));
            voltageAnnounce = bool(bc.get("voltage-announce"), voltageAnnounce);
            voltageLayout = str(bc.get("voltage-layout"), voltageLayout);

            Map<String, Object> mention = map(root.get("mention"));
            mentionEnabled = bool(mention.get("enabled"), MENTION_ENABLED_DEFAULT);
            mentionTitle = str(mention.get("title"), MENTION_TITLE_DEFAULT);
            mentionSubtitle = str(mention.get("subtitle"), MENTION_SUBTITLE_DEFAULT);
            mentionFadeIn = mentionTicks(mention.get("fade-in"), MENTION_FADE_IN_DEFAULT, 200);
            mentionStay = mentionTicks(mention.get("stay"), MENTION_STAY_DEFAULT, 600);
            mentionFadeOut = mentionTicks(mention.get("fade-out"), MENTION_FADE_OUT_DEFAULT, 200);

            Map<String, Object> tools = map(root.get("server-tools"));
            Map<String, Object> kickAll = map(tools.get("kickall"));
            serverToolsKickAllEnabled = bool(kickAll.get("enabled"), SERVER_TOOLS_KICKALL_ENABLED_DEFAULT);
            serverToolsKickAllFormat = str(kickAll.get("format"), SERVER_TOOLS_KICKALL_FORMAT_DEFAULT);
            serverToolsKickAllDefaultReason = str(kickAll.get("default-reason"), SERVER_TOOLS_KICKALL_REASON_DEFAULT);
            serverToolsKickAllNotifyProxy = bool(kickAll.get("notify-proxy"), SERVER_TOOLS_KICKALL_PROXY_DEFAULT);
            Map<String, Object> kick = map(tools.get("kick"));
            serverToolsKickEnabled = bool(kick.get("enabled"), SERVER_TOOLS_KICK_ENABLED_DEFAULT);
            serverToolsKickFormat = str(kick.get("format"), SERVER_TOOLS_KICK_FORMAT_DEFAULT);
            serverToolsKickDefaultReason = str(kick.get("default-reason"), SERVER_TOOLS_KICK_REASON_DEFAULT);
            serverToolsKickNotifyOps = bool(kick.get("notify-ops"), SERVER_TOOLS_KICK_NOTIFY_DEFAULT);
            Map<String, Object> serverBroadcast = map(tools.get("broadcast"));
            serverToolsBroadcastEnabled = bool(serverBroadcast.get("enabled"), SERVER_TOOLS_BROADCAST_ENABLED_DEFAULT);
            serverToolsBroadcastFormat = str(serverBroadcast.get("format"), SERVER_TOOLS_BROADCAST_FORMAT_DEFAULT);

            Map<String, Object> ach = map(root.get("achievements"));
            achievementEnabled = bool(ach.get("enabled"), achievementEnabled);
            achievementLayout = str(ach.get("layout"), achievementLayout);

            Map<String, Object> nei = map(root.get("nei"));
            neiEnabled = bool(nei.get("enabled"), neiEnabled);
            neiLayout = str(nei.get("layout"), neiLayout);
            neiMaxShareBytes = shareBytes(nei.get("max-share-bytes"), neiMaxShareBytes);

            Map<String, Object> tp = map(root.get("teleport"));
            teleportLoadDimension = bool(tp.get("load-dimension"), DEFAULT_LOAD_DIMENSION);
            teleportSpawnSearch = num(tp.get("spawn-search"), DEFAULT_SPAWN_SEARCH);
            // 仅显式配置 0 时停用检查，负数按默认半径处理。
            if (teleportSpawnSearch < 0) teleportSpawnSearch = DEFAULT_SPAWN_SEARCH;
            if (teleportSpawnSearch > 64) teleportSpawnSearch = 64;

            debug = bool(root.get("debug"), debug);

            styles = Collections.unmodifiableMap(parseStyles(Yaml.parse(read("style.yml"))));
        } catch (Exception e) {
            lastError = e.toString();
            HorizonChat.LOG.warn("配置加载失败，沿用上一次的值", e);
        } finally {
            // 布局与规则缓存是从配置派生的，重载后必须作废。
            dev.dsmnh.horizon.chat.chat.ChatFormat.invalidate();
        }
    }

    /**
     * {@code broadcast.local-prefixes}：把配置里的列表读成前缀表。
     *
     * <p>三种输入的语义必须区分开，否则「关掉过滤」这件事做不到：
     * <ul>
     *   <li><b>没写这个键</b>（{@code null}）→ 用出厂五条；</li>
     *   <li><b>空列表</b> → 一个前缀也没有，等于<b>不过滤</b>，恢复旧的全量跨服；</li>
     *   <li><b>有内容</b> → 按写的一字不差地用。</li>
     * </ul>
     * 列表里空串会被丢掉：`  - ''` 这种写法留下一个空前缀，会让**任何**播报都命中。
     *
     * <p>这里刻意不做大小写或全角半角归一化：前缀是给人对照日志手工抄的，
     * 归一化会让「看着一样但匹配不上」的配置更难排查。
     */
    private static List<String> parsePrefixes(Object raw) {
        if (raw == null) return new ArrayList<String>(BROADCAST_LOCAL_PREFIXES_DEFAULT);
        if (!(raw instanceof List)) {
            HorizonChat.LOG.warn("broadcast.local-prefixes 不是列表，已使用出厂前缀表");
            return new ArrayList<String>(BROADCAST_LOCAL_PREFIXES_DEFAULT);
        }
        List<String> out = new ArrayList<String>();
        for (Object o : (List<?>) raw) {
            if (o == null) continue;
            String s = String.valueOf(o).trim();
            if (s.isEmpty()) continue;
            out.add(s);
        }
        return out;
    }

    private static List<Rule> parseRules(Map<String, Object> section) {
        List<Rule> out = new ArrayList<Rule>();
        for (Map.Entry<String, Object> e : section.entrySet()) {
            Map<String, Object> body = map(e.getValue());
            String layout = str(body.get("layout"), null);
            if (layout == null || layout.isEmpty()) {
                HorizonChat.LOG.warn("规则 " + e.getKey() + " 没有 layout，已跳过");
                continue;
            }
            layout = migrateServerLayout(layout);
            String permission = str(body.get("permission"), null);
            if (permission != null && permission.isEmpty()) permission = null;
            int op = body.containsKey("op") ? num(body.get("op"), -1) : -1;
            out.add(new Rule(e.getKey(), layout, permission, op));
        }
        return out;
    }

    private static Map<String, Style> parseStyles(Map<String, Object> root) {
        Map<String, Style> out = new LinkedHashMap<String, Style>();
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
            finalHover = ensureServerHover(e.getKey(), finalHover);
            finalHover = ensurePrivateMessageHover(e.getKey(), finalHover);
            String action = str(click.get("action"), "");
            String value = str(click.get("value"), "");
            if (isLegacyPlayerClick(e.getKey(), action, value)) {
                action = "run";
                value = "@{player}";
            }
            out.put(e.getKey(), new Style(text, finalHover, action, value));
        }
        return out;
    }

    private static final String OLD_DEFAULT_LAYOUT = "{server}{world}{team}{player}&f: {message}";
    private static final String OLD_ADMIN_LAYOUT = "{server}{world}{team}{playerop}&f: {message}";
    private static final String NEW_DEFAULT_LAYOUT = "{world}{team}{player}&f: {message}";
    private static final String NEW_ADMIN_LAYOUT = "{world}{team}{playerop}&f: {message}";
    private static final String SERVER_HOVER_LINE = "&6服务器: &f{server}";
    private static final String OLD_CHAT_HINT = "&c点击与我聊天";
    private static final String PRIVATE_HOVER_LINE = "&6私聊: &f/tell {player}";

    /**
     * 旧版默认布局把服务器显示在聊天行开头。升级后只迁移两条出厂布局，
     * 管理员自定义的布局保持原样，仍可自行使用 {@code {server}}。
     */
    static String migrateServerLayout(String layout) {
        if (OLD_DEFAULT_LAYOUT.equals(layout)) return NEW_DEFAULT_LAYOUT;
        if (OLD_ADMIN_LAYOUT.equals(layout)) return NEW_ADMIN_LAYOUT;
        return layout;
    }

    /** 旧版悬停没有服务器信息；默认布局不再显示服务器，因此为玩家名和世界标签补上服务器行。 */
    private static List<String> ensureServerHover(String styleName, List<String> hover) {
        if (!"player".equals(styleName) && !"playerop".equals(styleName) && !"world".equals(styleName)) return hover;
        for (String line : hover) {
            if (line != null && line.contains("{server}")) return hover;
        }
        int insertAt = Math.min(1, hover.size());
        List<String> out = new ArrayList<String>(hover.size() + 1);
        out.addAll(hover.subList(0, insertAt));
        out.add(SERVER_HOVER_LINE);
        out.addAll(hover.subList(insertAt, hover.size()));
        HorizonChat.LOG.info("已为样式片段 " + styleName + " 的悬停补上服务器行");
        return out;
    }

    /**
     * 玩家名悬停里的私聊指令。
     *
     * <p>点击玩家名改为向输入框填入「@玩家名」，私聊指令以纯文本形式显示在悬停中；
     * 旧版 {@code &c点击与我聊天} 的提示已不准确，旧默认配置加载时替换为私聊指令。
     * 只处理 {@code player}、{@code playerop} 两个片段。
     */
    private static List<String> ensurePrivateMessageHover(String styleName, List<String> hover) {
        if (!"player".equals(styleName) && !"playerop".equals(styleName)) return hover;
        boolean hasPrivate = false;
        for (String line : hover) {
            if (line != null && line.contains("/tell")) hasPrivate = true;
        }
        boolean changed = false;
        List<String> out = new ArrayList<String>(hover.size() + 1);
        for (String line : hover) {
            if (OLD_CHAT_HINT.equals(line)) {
                changed = true;
                if (!hasPrivate) {
                    out.add(PRIVATE_HOVER_LINE);
                    hasPrivate = true;
                }
                continue;
            }
            out.add(line);
        }
        if (!hasPrivate) {
            int insertAt = out.size();
            if (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) insertAt = out.size() - 1;
            out.add(insertAt, PRIVATE_HOVER_LINE);
            changed = true;
        }
        if (changed) HorizonChat.LOG.info("已为样式片段 " + styleName + " 的悬停更新私聊指令提示");
        return out;
    }

    /**
     * 玩家名点击改为直接发送 {@code @玩家名}，不再填入输入框或打开私聊。
     *
     * <p>已有服务器的 {@code style.yml} 不会因升级自动重写，因此在加载时迁移旧默认点击：
     * 仅处理 {@code player}、{@code playerop} 两个片段；1.9.0 的 {@code @玩家名} 填入、
     * 以及更早默认的 {@code /msg {player}}、{@code /tell {player}} 命令都改为 {@code run}。
     * 其它自定义样式、带额外参数的私聊命令与 {@code /msg2} 这类命令不受影响。
     */
    static boolean isLegacyPlayerClick(String styleName, String action, String value) {
        if (!"player".equals(styleName) && !"playerop".equals(styleName)) return false;
        String act = action == null ? "" : action.trim();
        if (!"suggest".equalsIgnoreCase(act) && !"run".equalsIgnoreCase(act) && !"command".equalsIgnoreCase(act)) {
            return false;
        }
        String v = value == null ? "" : value.trim();
        if ("@{player}".equals(v)) return true;
        return isPlayerOnlyCommand(v, "/msg") || isPlayerOnlyCommand(v, "/tell");
    }

    private static boolean isPlayerOnlyCommand(String value, String command) {
        if (value.length() < command.length()) return false;
        if (!value.regionMatches(true, 0, command, 0, command.length())) return false;
        if (value.length() > command.length() && !Character.isWhitespace(value.charAt(command.length()))) {
            return false;
        }
        return value.substring(command.length()).trim().equals("{player}");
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
        HorizonChat.LOG.info("已为样式片段 " + styleName + " 的悬停补上电压行");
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
        int lo = dev.dsmnh.horizon.chat.nei.NeiLink.MIN_SHARE_BYTES;
        int hi = dev.dsmnh.horizon.chat.nei.NeiLink.MAX_SHARE_BYTES_LIMIT;
        if (v < lo || v > hi) {
            int clamped = v < lo ? lo : hi;
            HorizonChat.LOG.warn("nei.max-share-bytes 超出范围（" + v + "），已按 " + clamped
                + " 处理：允许 0 或 " + lo + "~" + hi);
            return clamped;
        }
        return v;
    }

    /** {@code mention} 的标题时长：负数按出厂值处理，过大值钳到上限，单位 tick。 */
    private static int mentionTicks(Object o, int def, int max) {
        int v = num(o, def);
        if (v < 0) return def;
        return Math.min(v, max);
    }
}

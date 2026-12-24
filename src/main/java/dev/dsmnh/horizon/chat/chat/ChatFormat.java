package dev.dsmnh.horizon.chat.chat;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;

import dev.dsmnh.horizon.chat.config.Config;
import dev.dsmnh.horizon.chat.config.Rule;
import dev.dsmnh.horizon.chat.config.Style;

/**
 * 把一条聊天渲染成聊天组件。
 *
 * <p>渲染全程只做字符串拼接和组件组装，不访问世界、不发包、不碰命令分发器，
 * 因此可以在网络线程里直接调用，回到主线程后只需要一次广播。
 *
 * <p>布局在配置加载后编译成片段数组，规则按玩家缓存几秒：一条聊天的开销主要是字符串拼接，
 * 不随在线人数变化，也不做任何全服遍历。
 */
public final class ChatFormat {

    /** 任务分享标记。带这个标记的消息不截断，截断会让客户端的解析失效。 */
    public static final String QUEST_MARKER = "betterquesting.msg.sharequest:";

    private static final Rule FALLBACK = new Rule("fallback", "&6[&e{server}&6]{world}{player}&r: {message}", null, -1);

    private static final byte T_LITERAL = 0;
    private static final byte T_MESSAGE = 1;
    private static final byte T_ITEM = 2;
    private static final byte T_STYLE = 3;
    private static final byte T_BUILTIN = 4;

    /** 布局编译结果：一条聊天只要按顺序走一遍这个数组。 */
    private static final class Token {

        final byte kind;
        final String text;
        final Style style;

        Token(byte kind, String text, Style style) {
            this.kind = kind;
            this.text = text;
            this.style = style;
        }
    }

    private static final class Layout {

        static final Layout EMPTY = new Layout(new Token[0]);

        final Token[] tokens;

        Layout(Token[] tokens) {
            this.tokens = tokens;
        }
    }

    private static final Map<String, Layout> LAYOUTS = new ConcurrentHashMap<String, Layout>();

    private static final class Cached {

        final Rule rule;
        final long at;

        Cached(Rule rule, long at) {
            this.rule = rule;
            this.at = at;
        }
    }

    /** 规则缓存有效期。权限变更最多晚这么久生效，换来的是每条聊天减少一次权限查询。 */
    private static final long RULE_TTL_MS = 5000L;

    private static final Map<UUID, Cached> RULE_CACHE = new ConcurrentHashMap<UUID, Cached>();

    private ChatFormat() {}

    /** 配置重载后清空派生数据。 */
    public static void invalidate() {
        LAYOUTS.clear();
        RULE_CACHE.clear();
    }

    /** 基准测试用：只清规则缓存，保留已编译的布局。 */
    public static void clearRuleCache() {
        RULE_CACHE.clear();
    }

    /** 玩家退出时清掉他的规则缓存，避免同名换人后短暂沿用旧规则。 */
    public static void clearRuleCache(UUID playerId) {
        if (playerId != null) RULE_CACHE.remove(playerId);
    }

    /** 渲染上下文。跨服消息没有在线玩家对象，只能用名字和世界名。 */
    public static final class Ctx {

        public String player = "";
        public String world = "";
        /**
         * 世界的原始标识，只给悬停提示用：家园世界是存档目录名
         * （{@code PERSONAL_DIM_180}），主世界是 {@code world}，没单独目录的维度是 {@code DIM35}。
         * 跨服消息的发送端只传显示名，这个字段为空。
         */
        public String worldId = "";
        /** 世界对应的数字（家园编号或维度 ID），只给悬停提示用；空串表示未知 */
        public String worldDim = "";
        public String server = "";
        public String message = "";
        /** 玩家所在团队的名字；空串表示没有团队，{team} 会渲染成空 */
        public String team = "";
        /** 团队简介，只给悬停用 */
        public String teamDesc = "";
        /** 职位（队长 / 管理员 / 成员），只给悬停用 */
        public String teamRank = "";
        /** 队伍颜色码字符（{@code 9} / {@code b} …），给样式里的 {@code {teamcolor}} 用 */
        public String teamColor = TeamInfo.DEFAULT_COLOR;
        /**
         * 玩家当前电压，已带 GT 原生颜色码（如 {@code §eHV}）。
         *
         * <p>渲染时统一去掉颜色码再交给样式拼 —— 电压在 TAB 与聊天里应该跟着
         * 名字的颜色走，而不是把 GT 的黄色原样带进聊天行的配色。
         */
        public String voltage = "";
        /** 是否保留点击动作。跨服消息默认不保留。 */
        public boolean keepClick = true;
        /** 只有 {@code {item}} 用得到，NEI 物品链接用组件而不是纯文本。 */
        public IChatComponent item;
    }

    // ------------------------------------------------------------------ 规则

    public static Rule pick(EntityPlayerMP player) {
        // 只有一条无条件的规则时不必查缓存，这是最常见的配置
        List<Rule> rules = Config.rules;
        if (rules.size() == 1) {
            Rule only = rules.get(0);
            if (only.op < 0 && only.permission == null) return only;
        }
        UUID id = player.getUniqueID();
        long now = System.currentTimeMillis();
        Cached cached = RULE_CACHE.get(id);
        if (cached != null && now - cached.at < RULE_TTL_MS) return cached.rule;
        Rule rule = match(player);
        RULE_CACHE.put(id, new Cached(rule, now));
        return rule;
    }

    /**
     * 是否管理员。
     *
     * <p>不能用 {@code player.canCommandSenderUseCommand(1, "gtchat")}：在 Thermos 上
     * 它对非 op 也返回 true（Bukkit 权限层把没注册的节点当默认允许），结果是所有人都
     * 匹配到 admin 规则、名字前多一个 [管理员]。这里直接查 op 列表。
     */
    private static boolean isOp(EntityPlayerMP player) {
        try {
            return MinecraftServer.getServer().getConfigurationManager()
                .func_152596_g(player.getGameProfile());
        } catch (Throwable t) {
            return player.canCommandSenderUseCommand(1, "gtchat");
        }
    }

    /** 不走缓存地匹配一次，基准测试用。 */
    public static Rule match(EntityPlayerMP player) {
        for (Rule rule : Config.rules) {
            if (rule.op >= 0 && !isOp(player)) continue;
            if (rule.permission != null && !hasPermission(player, rule.permission)) continue;
            return rule;
        }
        return FALLBACK;
    }

    // ------------------------------------------------------------------ 渲染

    public static IChatComponent render(Ctx ctx, Rule rule) {
        return render(ctx, rule == null ? FALLBACK.layout : rule.layout);
    }

    public static IChatComponent render(Ctx ctx, String layout) {
        String key = layout == null ? "" : layout;
        Layout compiled = LAYOUTS.get(key);
        if (compiled == null) {
            compiled = compile(key);
            LAYOUTS.put(key, compiled);
        }
        return renderTokens(compiled.tokens, ctx);
    }

    /** 基准测试用：跳过布局缓存，每次都重新编译。 */
    public static IChatComponent renderUncached(Ctx ctx, String layout) {
        return renderTokens(compile(layout == null ? "" : layout).tokens, ctx);
    }

    /**
     * 把一段带 {@code &} 颜色码的纯文本渲染成组件，不套任何规则布局。
     *
     * <p>给系统播报用（电压升档、跨服转发来的提示）：这类消息没有玩家、世界、队伍这些字段，
     * 走 {@link #render(Ctx, String)} 反而要给一堆空值。颜色码解析沿用同一套实现，
     * 保证 {@code &e} 与本服其它消息的表现一致。
     */
    public static IChatComponent renderPlain(String text) {
        ChatComponentText root = new ChatComponentText("");
        McText.append(root, text == null ? "" : text);
        return root;
    }

    /**
     * 把整条消息的颜色压成灰色，保留加粗、斜体等格式位与悬停、点击。
     *
     * <p><b>为什么需要它</b>：跨服消息在接收端用发送端的规则渲染，括号仍是金色、
     * 名字仍是队伍色 —— 只在行首加一个灰色前缀没有用，后面的颜色码会把整行重新上色，
     * 看起来和本服消息没有区别。灰化必须覆盖整棵组件树才成立。
     *
     * <p><b>只改颜色，不动其它样式</b>：{@code &l} 这类格式与「来自哪个服」无关，
     * 抹掉会让消息丢失原有层次。悬停与点击是功能而非配色，一律保留。
     *
     * <p><b>不进入悬停子树</b>：悬停里的电压带 GT 原生颜色（如 {@code §eHV}），
     * 那是物品提示口径的一部分，压成灰就和格雷的档位配色对不上了。
     * 本方法只遍历 {@code getSiblings()} 这条正文链，悬停组件原样保留。
     *
     * <p><b>返回新树，不修改入参</b>：同一个组件对象随后还要交给手机端，
     * 手机端按对象身份认领这次广播，在原地改会让手机端与游戏内的配色不一致。
     */
    public static IChatComponent grayOut(IChatComponent root) {
        return grayOut(root, EnumChatFormatting.GRAY);
    }

    /** 指定灰度的重载，供「来源服深灰、正文浅灰」这类分级使用。 */
    public static IChatComponent grayOut(IChatComponent node, EnumChatFormatting gray) {
        if (node == null) return null;
        return paintCopy(node, gray == null ? EnumChatFormatting.GRAY : gray);
    }

    /**
     * 递归复制正文链并覆盖颜色。颜色码现在写在文本里，因此 {@code ChatComponentText} 要重建；
     * 其它组件保留原类型与数据，只清掉复制出来的旧子树。悬停/点击样式随样式浅拷贝保留，
     * 悬停事件里的组件树不会被遍历。
     */
    private static IChatComponent paintCopy(IChatComponent node, EnumChatFormatting color) {
        ChatStyle style = node.getChatStyle() == null ? new ChatStyle() : node.getChatStyle().createShallowCopy();
        style.setColor(color);
        IChatComponent copy;
        if (node instanceof ChatComponentText) {
            copy = new ChatComponentText(McText.recolor(((ChatComponentText) node).getUnformattedTextForChat(), color));
            copy.setChatStyle(style);
        } else {
            copy = node.createCopy();
            copy.setChatStyle(style);
            copy.getSiblings().clear();
        }
        for (Object child : node.getSiblings()) {
            if (child instanceof IChatComponent) copy.appendSibling(paintCopy((IChatComponent) child, color));
        }
        return copy;
    }

    /**
     * 按编译好的片段拼组件。
     *
     * <p>名字要不要留边（{@link ChatHeads}）在这里决定，而不是在编译期：客户端上下线会改变结论，
     * 布局缓存不能跟着作废。已经输出了可见文字时名字才不会落在行首 —— 落在行首的头像本来就贴边，
     * 不需要再补空格。
     */
    private static IChatComponent renderTokens(Token[] tokens, Ctx ctx) {
        boolean heads = ChatHeads.active();
        boolean anyVisible = false;
        ChatComponentText root = new ChatComponentText("");
        for (Token token : tokens) {
            switch (token.kind) {
                case T_LITERAL:
                    McText.append(root, token.text);
                    if (hasVisible(token.text)) anyVisible = true;
                    break;
                case T_MESSAGE:
                    McText.append(root, ctx.message);
                    if (hasVisible(ctx.message)) anyVisible = true;
                    break;
                case T_ITEM:
                    if (ctx.item != null) {
                        root.appendSibling(ctx.item);
                        anyVisible = true;
                    }
                    break;
                case T_STYLE:
                    if (renderStyle(root, token.style, ctx, heads && anyVisible)) anyVisible = true;
                    break;
                default: {
                    String value = builtin(token.text, ctx);
                    if (value == null) {
                        McText.append(root, "{" + token.text + "}");
                        anyVisible = true;
                        break;
                    }
                    if (heads && anyVisible && "player".equals(token.text)) value = ChatHeads.withMargin(value);
                    McText.append(root, value);
                    if (hasVisible(value)) anyVisible = true;
                }
            }
        }
        return root;
    }

    /** 这段文本里除颜色码外还有没有字符（空格也算：它一样会把后面的内容推离行首）。 */
    private static boolean hasVisible(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c == '&' || c == '\u00a7') && i + 1 < text.length() && McText.isCode(text.charAt(i + 1))) {
                i++;
                continue;
            }
            return true;
        }
        return false;
    }

    /** 把布局切成片段：字面量、占位符、样式引用。只在配置变化后做一次。 */
    private static Layout compile(String layout) {
        if (layout.isEmpty()) return Layout.EMPTY;
        // reload 可能随时整体替换快照；局部变量保证一份布局只认同一版样式表。
        Map<String, Style> styles = Config.styles;
        List<Token> tokens = new ArrayList<Token>();
        StringBuilder literal = new StringBuilder();
        int i = 0;
        while (i < layout.length()) {
            int open = layout.indexOf('{', i);
            int close = open < 0 ? -1 : layout.indexOf('}', open);
            if (open < 0 || close < 0) {
                literal.append(layout, i, layout.length());
                break;
            }
            if (open > i) literal.append(layout, i, open);
            String key = layout.substring(open + 1, close);
            if ("message".equals(key) || "item".equals(key) || styles.containsKey(key) || isBuiltin(key)) {
                flushLiteral(tokens, literal);
                if ("message".equals(key)) {
                    tokens.add(new Token(T_MESSAGE, null, null));
                } else if ("item".equals(key)) {
                    tokens.add(new Token(T_ITEM, null, null));
                } else if (styles.containsKey(key)) {
                    tokens.add(new Token(T_STYLE, null, styles.get(key)));
                } else {
                    tokens.add(new Token(T_BUILTIN, key, null));
                }
            } else {
                literal.append('{').append(key).append('}');
            }
            i = close + 1;
        }
        flushLiteral(tokens, literal);
        return new Layout(tokens.toArray(new Token[tokens.size()]));
    }

    private static void flushLiteral(List<Token> tokens, StringBuilder literal) {
        if (literal.length() == 0) return;
        tokens.add(new Token(T_LITERAL, literal.toString(), null));
        literal.setLength(0);
    }

    /**
     * 渲染一个样式片段。
     *
     * @param padPlayer 片段里的 {@code {player}} 要不要留边（见 {@link ChatHeads}）；
     *                  悬停和点击值永远不留 —— 那里面是命令，空格会把命令打断
     * @return 有没有真的输出内容
     */
    private static boolean renderStyle(IChatComponent parent, Style style, Ctx ctx, boolean padPlayer) {
        // 片段里的占位符全空时（比如没有队伍的 {team}），不要留下一个空括号
        String text = expand(style.text, ctx, padPlayer);
        if (isEffectivelyEmpty(text)) return false;
        ChatComponentText box = new ChatComponentText("");
        ChatStyle cs = new ChatStyle();
        if (!style.hover.isEmpty()) {
            cs.setChatHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, hover(style.hover, ctx)));
        }
        if (!style.clickAction.isEmpty() && ctx.keepClick) {
            ClickEvent.Action action = clickAction(style.clickAction);
            String value = expand(style.clickValue, ctx, false);
            if (action != null && !value.isEmpty()) cs.setChatClickEvent(new ClickEvent(action, value));
        }
        box.setChatStyle(cs);
        McText.append(box, text);
        parent.appendSibling(box);
        return true;
    }

    /** 去掉颜色码和括号后还剩不剩东西 */
    private static boolean isEffectivelyEmpty(String text) {
        if (text == null || text.isEmpty()) return true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§' || c == '&') { i++; continue; }
            if (c == '[' || c == ']' || c == ' ' || c == ':' || c == '<' || c == '>') continue;
            return false;
        }
        return true;
    }

    /**
     * 把悬停配置拼成一个多行组件。
     *
     * <p>整行占位符都解析成空（例如跨服消息没有 {worldid}）时跳过这一行，
     * 否则悬停框里会多出一条空白；配置里手写的空串仍保留，那是用来分隔段落的。
     */
    private static IChatComponent hover(List<String> lines, Ctx ctx) {
        ChatComponentText root = new ChatComponentText("");
        boolean first = true;
        for (String template : lines) {
            String value = expand(template, ctx, false);
            // 手写的空串用来分隔段落，保留
            if (template == null || template.isEmpty()) {
                if (!first) root.appendSibling(new ChatComponentText("\n"));
                first = false;
                continue;
            }
            // 模板里的占位符全解析成空时整行跳过。
            // 不能只看「展开后有没有可见文字」—— "&6电压: {voltage}" 即使 {voltage} 为空，
            // 前面的「电压: 」仍然是可见文字，于是会渲染出一行只有标签没有值的空话。
            if (placeholdersAllEmpty(template, ctx)) continue;
            if (!first) root.appendSibling(new ChatComponentText("\n"));
            first = false;
            McText.append(root, value);
        }
        return root;
    }

    /**
     * 模板里的所有占位符是否都展开成空。
     *
     * <p>用于决定悬停的某一行要不要整行省略。规则：
     * <ul>
     *   <li>模板里没有占位符 → 不算全空（那是管理员手写的固定文案，要显示）</li>
     *   <li>有占位符且至少一个展开出非空内容 → 不算全空</li>
     *   <li>有占位符但全部为空 → 整行跳过，避免留下「电压: 」这类只有标签的空行</li>
     * </ul>
     */
    private static boolean placeholdersAllEmpty(String template, Ctx ctx) {
        boolean sawPlaceholder = false;
        int i = 0;
        while (i < template.length()) {
            int open = template.indexOf('{', i);
            if (open < 0) break;
            int close = template.indexOf('}', open);
            if (close < 0) break;
            String key = template.substring(open + 1, close);
            sawPlaceholder = true;
            String v = builtin(key, ctx);
            if (v != null && hasVisible(v)) return false;
            i = close + 1;
        }
        return sawPlaceholder;
    }

    private static ClickEvent.Action clickAction(String name) {
        String n = name.trim().toLowerCase();
        if ("run".equals(n) || "command".equals(n)) return ClickEvent.Action.RUN_COMMAND;
        if ("suggest".equals(n)) return ClickEvent.Action.SUGGEST_COMMAND;
        if ("url".equals(n) || "open_url".equals(n)) return ClickEvent.Action.OPEN_URL;
        return null;
    }

    /** 片段内部只展开内置占位符；不再递归查样式表，避免配置写错时无限展开。 */
    private static String expand(String text, Ctx ctx, boolean padPlayer) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(text.length() + 16);
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf('{', i);
            if (open < 0) {
                sb.append(text, i, text.length());
                break;
            }
            int close = text.indexOf('}', open);
            if (close < 0) {
                sb.append(text, i, text.length());
                break;
            }
            sb.append(text, i, open);
            String key = text.substring(open + 1, close);
            String value = builtin(key, ctx);
            if (value == null) sb.append(text, open, close + 1);
            else sb.append(padPlayer && "player".equals(key) ? ChatHeads.withMargin(value) : value);
            i = close + 1;
        }
        return sb.toString();
    }

    private static boolean isBuiltin(String key) {
        return "server".equals(key) || "world".equals(key) || "player".equals(key)
                || "team".equals(key) || "teamdesc".equals(key) || "teamrank".equals(key)
                || "teamcolor".equals(key) || "worldid".equals(key) || "worlddim".equals(key)
                || "voltage".equals(key);
    }

    private static String builtin(String key, Ctx ctx) {
        if ("server".equals(key)) return clean(ctx.server);
        // 世界名由管理员用 /gtchat world 写入，允许带 & 颜色码（服主要求名字能上色），
        // 因此这里不做 clean；玩家名等外来字段仍然清洗，避免玩家自己造颜色。
        if ("world".equals(key)) return ctx.world == null ? "" : ctx.world;
        if ("worldid".equals(key)) return clean(ctx.worldId);
        if ("worlddim".equals(key)) return clean(ctx.worldDim);
        // 电压：取值已带 GT 原生颜色码（如 §eHV）。这里不能 clean ——
        // clean 会把 §e 一起剥掉，悬停里的电压就掉成白色，与 GT 物品提示对不上。
        // 只把 & 换成 § 后原样返回，颜色由 GT 的 TIER_COLORS 决定。
        if ("voltage".equals(key)) {
            String v = ctx.voltage == null ? "" : ctx.voltage;
            if (v.isEmpty()) return "";
            return v.indexOf('&') >= 0 ? v.replace('&', '\u00a7') : v;
        }
        if ("player".equals(key)) return clean(ctx.player);
        if ("team".equals(key)) return clean(ctx.team);
        if ("teamdesc".equals(key)) return clean(ctx.teamDesc);
        if ("teamrank".equals(key)) return clean(ctx.teamRank);
        // 队伍颜色：ServerUtilities 里配的那个色，渲染成 &9 这种形式交给后面的颜色解析。
        // 没有队伍时给默认色，避免样式里的 &{teamcolor} 变成字面量。
        if ("teamcolor".equals(key)) {
            String c = ctx.teamColor == null || ctx.teamColor.isEmpty() ? TeamInfo.DEFAULT_COLOR : ctx.teamColor;
            return "&" + c;
        }
        return null;
    }

    /** 玩家名、队伍名里出现颜色码字符会打断整行的着色，这里直接去掉（世界名例外，见 builtin）。 */
    private static String clean(String s) {
        if (s == null) return "";
        return s.replace("&", "").replace("\u00a7", "");
    }

    /**
     * 清洗玩家输入：去掉控制字符，按配置截断。
     *
     * <p>带任务分享标记的消息不截断 —— 客户端靠固定长度的标记定位任务，截断后整条链接失效。
     */
    public static String sanitize(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t') {
                sb.append(' ');
            } else if (c < 0x20 || c == 0x7f) {
                continue;
            } else {
                sb.append(c);
            }
        }
        String s = sb.toString();
        if (s.contains(QUEST_MARKER)) return s;
        int max = Config.maxLength;
        if (max > 0 && s.length() > max) {
            s = s.substring(0, max);
            // 不要以孤立的颜色码字符结尾
            if (s.endsWith("&") || s.endsWith("\u00a7")) s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** 世界显示名：MV alias > config 覆盖 > 内置维度表 > 家园世界 > provider 名 */
    public static String worldName(EntityPlayerMP player) {
        return WorldNames.of(player);
    }

    // ---------------------------------------------------------------- 权限

    private static Method bukkitGetPlayer;
    private static Method bukkitHasPermission;
    private static boolean bukkitChecked;

    /**
     * 权限判断。装了权限插件（服务端是 Cauldron 一类的混合端）时走 Bukkit 权限，
     * 否则退到 op 等级 1 —— 纯 Forge 端没有权限系统，只能这样分级。
     */
    private static boolean hasPermission(EntityPlayerMP player, String node) {
        if (!bukkitChecked) {
            bukkitChecked = true;
            try {
                Class<?> bukkit = Class.forName("org.bukkit.Bukkit");
                bukkitGetPlayer = bukkit.getMethod("getPlayer", UUID.class);
                Class<?> playerClass = Class.forName("org.bukkit.entity.Player");
                bukkitHasPermission = playerClass.getMethod("hasPermission", String.class);
            } catch (Throwable ignored) {
                bukkitGetPlayer = null;
                bukkitHasPermission = null;
            }
        }
        if (bukkitGetPlayer != null && bukkitHasPermission != null) {
            try {
                Object p = bukkitGetPlayer.invoke(null, player.getUniqueID());
                if (p != null) return Boolean.TRUE.equals(bukkitHasPermission.invoke(p, node));
            } catch (Throwable ignored) {}
        }
        return player.canCommandSenderUseCommand(1, "gtchat");
    }
}

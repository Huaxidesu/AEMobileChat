package dev.dsmnh.horizon.chat.client.avatar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ChatLine;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.event.ClickEvent;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.IChatComponent;

import dev.dsmnh.horizon.chat.skin.api.SkinApi;
import dev.dsmnh.horizon.chat.skin.api.SkinIdentity;
import dev.dsmnh.horizon.chat.skin.api.SkinProvider;
import dev.dsmnh.horizon.chat.skin.api.SkinResultState;
import dev.dsmnh.horizon.chat.skin.api.SkinSnapshot;
import com.mojang.authlib.GameProfile;

/** 客户端聊天头像控制：识别发送者与正文提及、预留头像槽位、绑定聊天行并触发异步解析。 */
public final class AvatarChatController {

    private static final Logger LOG = LogManager.getLogger("HorizonChat");
    private static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern MENTION = Pattern.compile("(?<![A-Za-z0-9_@])@([A-Za-z0-9_]{1,16})(?![A-Za-z0-9_])");
    private static final Pattern ARTIFACT = Pattern.compile("^\\([0-9]{1,4}\\)$");
    private static final Pattern FORMATTING = Pattern.compile("(?i)\u00a7[0-9a-fk-or]");
    private static final int AVATAR_WIDTH_PX = 8;
    /** 每个头像在文本中占用的空格数：1 格左留白 + 2 格头像本体 + 1 格右留白。 */
    private static final int AVATAR_SLOT_SPACES = 4;
    private static final Map<ChatLine, LineDecoration> BINDINGS =
        Collections.synchronizedMap(new java.util.WeakHashMap<ChatLine, LineDecoration>());
    private static final Map<IChatComponent, AvatarBinding> PENDING =
        Collections.synchronizedMap(new IdentityHashMap<IChatComponent, AvatarBinding>());
    /** 按改写后的显示副本记录绑定；refreshChat 会重建 ChatLine，借此可恢复关联。 */
    private static final Map<ComponentKey, AvatarBinding> COMPONENT_BINDINGS = new HashMap<ComponentKey, AvatarBinding>();
    private static final ReferenceQueue<IChatComponent> COMPONENT_QUEUE = new ReferenceQueue<IChatComponent>();

    private AvatarChatController() {}

    /** 在 printChatMessage 入口改写客户端显示副本：玩家聊天画发送者与 @ 提及，系统消息画在线玩家名。 */
    public static IChatComponent rewriteIncoming(IChatComponent message) {
        if (message == null) return null;
        try {
            if (!SkinRuntime.chatAvatarsEnabled()) return message;
            SenderFinder finder = new SenderFinder();
            scan(message, null, finder);
            RewriteState state = new RewriteState(finder);
            IChatComponent copy = finder.found ? rewriteTree(message, state) : rewriteSystemTree(message, state);
            if (copy == null || state.slots.isEmpty()) return message;
            AvatarBinding binding = new AvatarBinding(state.slots);
            PENDING.put(copy, binding);
            putComponentBinding(copy, binding);
            return copy;
        } catch (Throwable t) {
            // 头像显示失败不能影响原版聊天显示。
            LOG.error("[SkinCache] 聊天头像改写失败", t);
            return message;
        }
    }

    /** 取出并移除刚才改写组件对应的绑定。 */
    public static AvatarBinding takePending(IChatComponent component) {
        return component == null ? null : PENDING.remove(component);
    }

    /** 首次插入及 refreshChat 重建时都从同一改写副本取回头像槽位。 */
    public static AvatarBinding bindingForComponent(IChatComponent component) {
        if (component == null) return null;
        AvatarBinding pending = PENDING.remove(component);
        if (pending != null) return pending;
        synchronized (COMPONENT_BINDINGS) {
            expungeComponents();
            return COMPONENT_BINDINGS.get(new ComponentKey(component, null));
        }
    }

    private static void putComponentBinding(IChatComponent component, AvatarBinding binding) {
        synchronized (COMPONENT_BINDINGS) {
            expungeComponents();
            COMPONENT_BINDINGS.put(new ComponentKey(component, COMPONENT_QUEUE), binding);
        }
    }

    private static void expungeComponents() {
        Object ref;
        while ((ref = COMPONENT_QUEUE.poll()) != null) COMPONENT_BINDINGS.remove(ref);
    }

    /** 以引用身份而非聊天组件文本作为键，避免相同内容的消息互相覆盖。 */
    private static final class ComponentKey extends WeakReference<IChatComponent> {
        private final int hash;

        ComponentKey(IChatComponent component, ReferenceQueue<IChatComponent> queue) {
            super(component, queue);
            this.hash = System.identityHashCode(component);
        }

        @Override
        public int hashCode() { return hash; }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof ComponentKey)) return false;
            IChatComponent mine = get();
            return mine != null && mine == ((ComponentKey) other).get();
        }
    }

    /** 单个头像槽位在当前换行后聊天行内的横坐标。 */
    public static final class PositionedSlot {
        public final AvatarBinding.Slot slot;
        public final int x;

        PositionedSlot(AvatarBinding.Slot slot, int x) {
            this.slot = slot;
            this.x = x;
        }
    }

    /** 一条最终显示行实际应绘制的头像及其行内坐标。 */
    public static final class LineDecoration {
        public final List<PositionedSlot> positions;

        LineDecoration(List<PositionedSlot> positions) {
            this.positions = Collections.unmodifiableList(new ArrayList<PositionedSlot>(positions));
        }
    }

    public static LineDecoration getDecoration(ChatLine line) {
        return line == null ? null : BINDINGS.get(line);
    }

    /**
     * 在 func_146237_a 返回后，按真实换行结果把头像分配到对应显示行。
     * fieldLines 头部连续 newLines 项属于本条消息，其中 higher index 是更早的显示行。
     */
    public static void bindLines(List<?> fieldLines, int newLines, AvatarBinding binding) {
        if (fieldLines == null || binding == null || newLines <= 0) return;
        List<?> lines = fieldLines;
        int available = Math.min(newLines, lines.size());
        int globalVisible = 0;
        for (int row = 0; row < available; row++) {
            Object value = lines.get(available - 1 - row);
            if (!(value instanceof ChatLine)) continue;
            ChatLine line = (ChatLine) value;
            String formatted = line.func_151461_a() == null ? "" : normalizeForMeasurement(line.func_151461_a().getFormattedText());
            int lineVisible = visibleLength(formatted);
            int lineStart = globalVisible;
            int lineEnd = lineStart + lineVisible;
            List<PositionedSlot> positions = new ArrayList<PositionedSlot>();
            for (AvatarBinding.Slot slot : binding.slots()) {
                if (slot.visibleOffset < lineStart || slot.visibleOffset >= lineEnd) continue;
                int local = slot.visibleOffset - lineStart;
                int x = Minecraft.getMinecraft().fontRenderer.getStringWidth(visiblePrefix(formatted, local));
                positions.add(new PositionedSlot(slot, x));
            }
            if (!positions.isEmpty()) BINDINGS.put(line, new LineDecoration(positions));
            globalVisible = lineEnd;
        }
        for (AvatarBinding.Slot slot : binding.slots()) startResolution(slot);
    }

    /**
     * 将生产客户端 Angelica 支持而原版不认识的 & 效果码转换成 § 形式，用于和真实渲染宽度对齐。
     * 例如世界名里的 &q（彩虹）、&z（波动）以及 &g&#RRGGBB&#RRGGBB（渐变）。
     * 仅在客户端实际启用 Angelica 的 & 转换时生效；未安装或关闭时按普通文本计算。
     */
    private static final boolean ANGELICA_AMPERSAND = detectAngelicaAmpersand();

    private static boolean detectAngelicaAmpersand() {
        try {
            Class<?> utils = Class.forName("com.gtnewhorizons.angelica.client.font.ColorCodeUtils");
            utils.getMethod("convertAmpersandToSectionX", String.class);
            Class<?> config = Class.forName("com.gtnewhorizons.angelica.config.AngelicaConfig");
            return config.getField("enableAmpersandConversion").getBoolean(null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 与 Angelica ColorCodeUtils 的转换语法保持一致，只处理渲染时为零宽的控制码。 */
    static String normalizeAngelicaCodes(String text) {
        if (text == null || text.indexOf('&') < 0) return text;
        final int len = text.length();
        StringBuilder sb = null;
        int last = 0;
        int idx = text.indexOf('&');
        while (idx != -1 && idx + 1 < len) {
            if (idx > 0 && text.charAt(idx - 1) == '\\') {
                if (sb == null) sb = new StringBuilder(len + 16);
                sb.append(text, last, idx - 1);
                sb.append('\uf8ff');
                last = idx + 1;
                idx = text.indexOf('&', last);
                continue;
            }
            if (text.charAt(idx + 1) == '#' && idx + 7 < len) {
                boolean hex = true;
                for (int i = 2; i <= 7; i++) if (Character.digit(text.charAt(idx + i), 16) == -1) { hex = false; break; }
                if (hex) {
                    if (sb == null) sb = new StringBuilder(len + 16);
                    sb.append(text, last, idx).append('\u00a7').append('x');
                    for (int i = 2; i <= 7; i++) sb.append('\u00a7').append(text.charAt(idx + i));
                    last = idx + 8;
                    idx = text.indexOf('&', last);
                    continue;
                }
            }
            if (Character.toLowerCase(text.charAt(idx + 1)) == 'g' && idx + 17 < len
                && text.charAt(idx + 2) == '&' && text.charAt(idx + 3) == '#'
                && text.charAt(idx + 10) == '&' && text.charAt(idx + 11) == '#') {
                boolean hex1 = true, hex2 = true;
                for (int i = 4; i <= 9; i++) if (Character.digit(text.charAt(idx + i), 16) == -1) { hex1 = false; break; }
                for (int i = 12; i <= 17; i++) if (Character.digit(text.charAt(idx + i), 16) == -1) { hex2 = false; break; }
                if (hex1 && hex2) {
                    if (sb == null) sb = new StringBuilder(len + 16);
                    sb.append(text, last, idx).append('\u00a7').append('g');
                    last = idx + 2;
                    idx = text.indexOf('&', last);
                    continue;
                }
            }
            char code = Character.toLowerCase(text.charAt(idx + 1));
            if ("0123456789abcdefklmnorqzvu".indexOf(code) != -1) {
                if (sb == null) sb = new StringBuilder(len + 16);
                sb.append(text, last, idx).append('\u00a7').append(text.charAt(idx + 1));
                last = idx + 2;
            }
            idx = text.indexOf('&', idx + 1);
        }
        if (sb == null) return text;
        sb.append(text, last, len);
        return sb.toString();
    }

    /** 将待测量文本按客户端实际渲染规则统一成零宽格式码，避免把效果码当可见字符。 */
    static String normalizeForMeasurement(String text) {
        return ANGELICA_AMPERSAND ? normalizeAngelicaCodes(text) : text;
    }

    /** 供回归测试验证启用 Angelica 时的可见字符计数。 */
    static int visibleLengthWithAmpersandCodes(CharSequence text, boolean ampersandEffects) {
        return visibleLengthInternal(ampersandEffects ? normalizeAngelicaCodes(text == null ? null : text.toString()) : text);
    }

    /** 不含零宽格式码的可见字符数。 */
    static int visibleLength(CharSequence text) {
        return visibleLengthInternal(normalizeForMeasurement(text == null ? null : text.toString()));
    }

    private static int visibleLengthInternal(CharSequence text) {
        if (text == null) return 0;
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00a7' && i + 1 < text.length()) { i++; continue; }
            count++;
        }
        return count;
    }

    /** 保留格式码并截取实际渲染行开头的 visibleCount 个可见字符。 */
    private static String visiblePrefix(String formatted, int visibleCount) {
        return visiblePrefixInternal(normalizeForMeasurement(formatted), visibleCount);
    }

    /** 供回归测试验证启用 Angelica 时的前缀截取。 */
    static String visiblePrefixWithAmpersandCodes(String formatted, int visibleCount, boolean ampersandEffects) {
        return visiblePrefixInternal(ampersandEffects ? normalizeAngelicaCodes(formatted) : formatted, visibleCount);
    }

    private static String visiblePrefixInternal(String formatted, int visibleCount) {
        if (formatted == null || visibleCount <= 0) return "";
        StringBuilder out = new StringBuilder();
        int seen = 0;
        for (int i = 0; i < formatted.length() && seen < visibleCount; i++) {
            char c = formatted.charAt(i);
            if (c == '\u00a7' && i + 1 < formatted.length()) {
                out.append(c).append(formatted.charAt(++i));
                continue;
            }
            out.append(c);
            seen++;
        }
        return out.toString();
    }

    /**
     * NecroTempus 在部分登录时序下仍会向玩家列表/聊天写入仅含空格的占位行，
     * 与 Angelica 字体渲染组合后会显示为 (数字) 伪字形。接管聊天头像时清理这些占位行，
     * 保留正常消息与已重写的玩家聊天行。
     */
    public static void purgeArtifactLines(List<?> lines) {
        if (lines == null || !SkinRuntime.chatAvatarsActive()) return;
        try {
            Iterator<?> iterator = lines.iterator();
            while (iterator.hasNext()) {
                Object value = iterator.next();
                if (!(value instanceof ChatLine)) continue;
                IChatComponent component = ((ChatLine) value).func_151461_a();
                if (component == null) continue;
                if (BINDINGS.containsKey((ChatLine) value)) continue;
                String text = component.getUnformattedText();
                if (text == null) continue;
                String trimmed = FORMATTING.matcher(text).replaceAll("").trim();
                if (trimmed.isEmpty() || ARTIFACT.matcher(trimmed).matches()) iterator.remove();
            }
        } catch (Throwable ignored) {}
    }

    public static void clearBindings() {
        BINDINGS.clear();
        PENDING.clear();
        synchronized (COMPONENT_BINDINGS) {
            expungeComponents();
            COMPONENT_BINDINGS.clear();
        }
    }

    public static void onDisconnect() {
        clearBindings();
        AvatarTextureCache.releaseAll();
        AvatarTabRenderer.clearCache();
    }

    static void startResolution(final AvatarBinding.Slot slot) {
        if (slot == null || slot.requested) return;
        slot.requested = true;
        final SkinProvider provider = SkinApi.provider();
        SkinSnapshot cached = null;
        try {
            cached = provider.peek(slot.identity);
        } catch (Throwable ignored) {}
        if (cached != null && cached.state == SkinResultState.FOUND && cached.skin != null
            && cached.skin.skin != null) {
            slot.apply(cached);
            AvatarTextureCache.request(cached.skin.skin.contentHash);
            if (!cached.stale) return;
        }
        CompletableFuture<SkinSnapshot> future;
        try {
            future = provider.resolve(slot.identity);
        } catch (Throwable t) {
            return;
        }
        if (future == null) return;
        future.whenComplete((snapshot, error) -> {
            if (snapshot == null) return;
            final SkinSnapshot result = snapshot;
            try {
                Minecraft.getMinecraft().func_152344_a(new Runnable() {
                    @Override
                    public void run() {
                        slot.apply(result);
                        if (result.state == SkinResultState.FOUND && result.skin != null && result.skin.skin != null) {
                            AvatarTextureCache.request(result.skin.skin.contentHash);
                        }
                    }
                });
            } catch (Throwable ignored) {}
        });
    }

    private static SkinIdentity identityFor(String name) {
        UUID uuid = null;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc != null && mc.theWorld != null) {
                for (Object value : mc.theWorld.playerEntities) {
                    if (!(value instanceof EntityPlayer)) continue;
                    EntityPlayer player = (EntityPlayer) value;
                    if (!name.equalsIgnoreCase(player.getCommandSenderName())) continue;
                    GameProfile profile = player.getGameProfile();
                    if (profile != null) uuid = profile.getId();
                    break;
                }
            }
        } catch (Throwable ignored) {}
        return SkinIdentity.of(uuid, name);
    }

    private static Map<String, String> onlinePlayerNames() {
        Map<String, String> names = new HashMap<String, String>();
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc != null && mc.theWorld != null) {
                for (Object value : mc.theWorld.playerEntities) {
                    if (!(value instanceof EntityPlayer)) continue;
                    String name = ((EntityPlayer) value).getCommandSenderName();
                    if (name != null && PLAYER_NAME.matcher(name).matches()) {
                        names.put(name.toLowerCase(Locale.ROOT), name);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return names;
    }

    /** 供同包回归测试使用：只识别一条消息里的玩家聊天发送者名称。 */
    static String senderNameOf(IChatComponent message) {
        if (message == null) return null;
        SenderFinder finder = new SenderFinder();
        scan(message, null, finder);
        return finder.found ? finder.senderName : null;
    }

    private static void scan(IChatComponent node, IChatComponent nextSibling, SenderFinder finder) {
        if (node == null || finder.found) return;
        String sender = senderFromClick(node);
        // 跨服灰字消息默认不保留点击事件（relay.keep-click=false），只能依据玩家名样式与紧邻冒号识别发送者。
        if (sender == null) sender = senderFromRemoteStyle(node);
        // 旧服务端的死亡消息也把玩家名做成 /msg 点击；真正的玩家聊天在名字后紧跟冒号。
        if (sender != null && startsWithChatSeparator(nextSibling)) {
            finder.found = true;
            finder.senderNode = node;
            finder.separatorNode = nextSibling;
            finder.senderName = sender;
            finder.slotIndex = finder.visibleChars;
            int leading = leadingVisibleSpaces(node);
            finder.paddingSpaces = Math.max(0, AVATAR_SLOT_SPACES - leading);
            return;
        }
        finder.visibleChars += node.getUnformattedTextForChat().length();
        List<IChatComponent> siblings = node.getSiblings();
        for (int index = 0; index < siblings.size(); index++) {
            Object value = siblings.get(index);
            if (!(value instanceof IChatComponent)) continue;
            IChatComponent child = (IChatComponent) value;
            IChatComponent next = index + 1 < siblings.size() ? siblings.get(index + 1) : null;
            scan(child, next, finder);
            if (finder.found) return;
        }
    }

    private static String senderFromClick(IChatComponent node) {
        try {
            ChatStyle style = node.getChatStyle();
            if (style == null) return null;
            ClickEvent click = style.getChatClickEvent();
            if (click == null || click.getAction() == null) return null;
            String value = click.getValue();
            if (value == null || value.isEmpty()) return null;
            if (click.getAction() == ClickEvent.Action.RUN_COMMAND) {
                // 新服务端：玩家名点击直接发送 @玩家名。
                if (!value.startsWith("@") || value.length() < 2) return null;
                String name = value.substring(1);
                return PLAYER_NAME.matcher(name).matches() ? name : null;
            }
            if (click.getAction() == ClickEvent.Action.SUGGEST_COMMAND) {
                // 旧服务端：玩家名点击填入 /msg <玩家名> （含尾随空格）；只接受该格式。
                String[] parts = value.trim().split("\\s+");
                if (parts.length != 2) return null;
                String command = parts[0].toLowerCase(Locale.ROOT);
                if (!"/msg".equals(command) && !"/tell".equals(command) && !"/w".equals(command)) {
                    return null;
                }
                return PLAYER_NAME.matcher(parts[1]).matches() ? parts[1] : null;
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 紧跟发送者的组件是否以聊天分隔冒号开头（忽略颜色码与前导空格）。 */
    /**
     * 识别跨服聊天被 grayOut 后失去点击事件的玩家名节点。
     * 玩家片段仍保留悬停样式，且整条灰化会给节点设置灰色；普通系统消息不会同时满足名字词元与紧随冒号。
     */
    private static String senderFromRemoteStyle(IChatComponent node) {
        try {
            ChatStyle style = node.getChatStyle();
            if (style == null) return null;
            // 仅凭灰色会把继承父样式的普通系统词元误认成玩家名；玩家片段始终带有悬停详情。
            if (style.getChatHoverEvent() == null) return null;
            String text = plainVisibleText(node);
            int start = 0;
            while (start < text.length() && text.charAt(start) == ' ') start++;
            if (start >= text.length()) return null;
            String candidate = text.substring(start);
            return PLAYER_NAME.matcher(candidate).matches() ? candidate : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 取节点及其子树的纯可见文本，去掉 § 与 Angelica 效果码，用于比对玩家名。 */
    private static String plainVisibleText(IChatComponent node) {
        String formatted = normalizeForMeasurement(node.getFormattedText());
        StringBuilder out = new StringBuilder(formatted.length());
        for (int i = 0; i < formatted.length(); i++) {
            char c = formatted.charAt(i);
            if (c == '\u00a7' && i + 1 < formatted.length()) { i++; continue; }
            out.append(c);
        }
        return out.toString();
    }

    /** 紧跟发送者的组件是否以聊天分隔冒号开头（忽略颜色码与前导空格）。 */
    private static boolean startsWithChatSeparator(IChatComponent node) {
        if (node == null) return false;
        try {
            return firstVisibleCharIsColon(node);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean firstVisibleCharIsColon(IChatComponent node) {
        if (node == null) return false;
        String own = node.getUnformattedTextForChat();
        if (own != null) {
            for (int i = 0; i < own.length(); i++) {
                char c = own.charAt(i);
                if (c == '\u00a7') {
                    i++;
                    continue;
                }
                if (c == ' ') continue;
                return c == ':';
            }
        }
        for (Object child : node.getSiblings()) {
            if (!(child instanceof IChatComponent)) continue;
            IChatComponent component = (IChatComponent) child;
            if (firstVisibleCharIsColon(component)) return true;
            if (hasVisibleChar(component)) return false;
        }
        return false;
    }

    private static boolean hasVisibleChar(IChatComponent node) {
        if (node == null) return false;
        String own = node.getUnformattedTextForChat();
        if (own != null) {
            for (int i = 0; i < own.length(); i++) {
                char c = own.charAt(i);
                if (c == '\u00a7') {
                    i++;
                    continue;
                }
                if (c != ' ') return true;
            }
        }
        for (Object child : node.getSiblings()) {
            if (child instanceof IChatComponent && hasVisibleChar((IChatComponent) child)) return true;
        }
        return false;
    }

    /** 统计发送者节点实际开头的空格；旧服务端可能把留边空格放在发送者的子组件里。 */
    private static int leadingVisibleSpaces(IChatComponent node) {
        if (node == null) return 0;
        String own = node.getUnformattedTextForChat();
        int spaces = 0;
        if (own != null) {
            for (int i = 0; i < own.length(); i++) {
                char c = own.charAt(i);
                if (c == '\u00a7') {
                    i++;
                    continue;
                }
                if (c == ' ') {
                    spaces++;
                    continue;
                }
                return spaces;
            }
        }
        for (Object child : node.getSiblings()) {
            if (!(child instanceof IChatComponent)) continue;
            IChatComponent component = (IChatComponent) child;
            String text = component.getUnformattedTextForChat();
            if (text != null && !text.isEmpty()) {
                int childSpaces = 0;
                boolean visible = false;
                for (int i = 0; i < text.length(); i++) {
                    char c = text.charAt(i);
                    if (c == '\u00a7') {
                        i++;
                        continue;
                    }
                    if (c == ' ') {
                        childSpaces++;
                        continue;
                    }
                    visible = true;
                    break;
                }
                spaces += childSpaces;
                if (visible) return spaces;
                if (hasVisibleChar(component)) {
                    return spaces + leadingVisibleSpaces(component);
                }
            } else if (hasVisibleChar(component)) {
                return spaces + leadingVisibleSpaces(component);
            }
        }
        return spaces;
    }

    private static IChatComponent rewriteTree(IChatComponent node, RewriteState state) {
        if (node == null) return null;
        if (state.bodyStarted && node instanceof ChatComponentText) {
            String raw = node.getUnformattedTextForChat();
            IChatComponent withMentions = rewriteNames(node, raw, state, true);
            if (withMentions != null) return withMentions;
        }
        IChatComponent copy;
        try {
            copy = node.createCopy();
            copy.getSiblings().clear();
        } catch (Throwable t) {
            return null;
        }
        String own = node.getUnformattedTextForChat();
        if (own != null) state.prefix.append(own);
        List<IChatComponent> siblings = node.getSiblings();
        for (int index = 0; index < siblings.size(); index++) {
            Object value = siblings.get(index);
            if (!(value instanceof IChatComponent)) continue;
            IChatComponent child = (IChatComponent) value;
            if (child == state.finder.senderNode) {
                // 首格空格留在头像左侧，避免中文/方括号字形的右缘伸入头像区域。
                state.slots.add(new AvatarBinding.Slot(identityFor(state.finder.senderName),
                    state.prefix.toString() + " ", visibleLength(state.prefix) + 1));
                if (state.finder.paddingSpaces > 0) {
                    String pad = repeatSpace(state.finder.paddingSpaces);
                    ChatComponentText padding = new ChatComponentText(pad);
                    padding.setChatStyle(new ChatStyle());
                    copy.appendSibling(padding);
                    state.prefix.append(pad);
                }
            }
            IChatComponent childCopy = rewriteTree(child, state);
            if (childCopy != null) copy.appendSibling(childCopy);
            if (child == state.finder.separatorNode) state.bodyStarted = true;
        }
        return copy;
    }

    /** 服务端系统消息（打卡、上下线、AFK 等）中的在线玩家名也预留头像；仅匹配独立的名字词元。 */
    private static IChatComponent rewriteSystemTree(IChatComponent node, RewriteState state) {
        if (node == null) return null;
        if (node instanceof ChatComponentText) {
            IChatComponent withNames = rewriteNames(node, node.getUnformattedTextForChat(), state, false);
            if (withNames != null) return withNames;
        }
        IChatComponent copy;
        try {
            copy = node.createCopy();
            copy.getSiblings().clear();
        } catch (Throwable t) {
            return null;
        }
        String own = node.getUnformattedTextForChat();
        if (own != null) state.prefix.append(own);
        for (Object value : node.getSiblings()) {
            if (!(value instanceof IChatComponent)) continue;
            IChatComponent childCopy = rewriteSystemTree((IChatComponent) value, state);
            if (childCopy != null) copy.appendSibling(childCopy);
        }
        return copy;
    }

    private static final class NameRange {
        final int start;
        final int end;
        final String canonical;

        NameRange(int start, int end, String canonical) {
            this.start = start;
            this.end = end;
            this.canonical = canonical;
        }
    }

    /** 在保留 § 颜色码的原始文本里定位头像应插入的位置。 */
    private static List<NameRange> findNameRanges(String raw, Map<String, String> onlineNames, boolean mentionsOnly) {
        List<NameRange> ranges = new ArrayList<NameRange>();
        if (raw == null || raw.isEmpty() || onlineNames.isEmpty()) return ranges;
        StringBuilder visible = new StringBuilder(raw.length());
        List<Integer> map = new ArrayList<Integer>(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u00a7' && i + 1 < raw.length()) { i++; continue; }
            visible.append(c);
            map.add(Integer.valueOf(i));
        }
        String text = visible.toString();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            int nameStart = -1;
            String canonical = null;
            if (c == '@' && (i == 0 || (!isNameChar(text.charAt(i - 1)) && text.charAt(i - 1) != '@'))) {
                nameStart = i + 1;
                canonical = matchOnlineName(text, nameStart, onlineNames);
            } else if (!mentionsOnly && c != '@' && (i == 0 || (!isNameChar(text.charAt(i - 1)) && text.charAt(i - 1) != '@'))) {
                nameStart = i;
                canonical = matchOnlineName(text, nameStart, onlineNames);
            }
            if (canonical != null && nameStart >= 0) {
                int matchStart = c == '@' ? i : nameStart;
                int matchEnd = i + 1 + (nameStart == i + 1 ? canonical.length() : 0);
                if (nameStart == i) matchEnd = i + canonical.length();
                int rawStart = map.get(matchStart).intValue();
                int rawEnd = map.get(matchEnd - 1).intValue() + 1;
                ranges.add(new NameRange(rawStart, rawEnd, canonical));
                i = matchEnd;
            } else {
                i++;
            }
        }
        return ranges;
    }

    private static boolean isNameChar(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_';
    }

    private static String matchOnlineName(String visible, int start, Map<String, String> onlineNames) {
        for (String canonical : onlineNames.values()) {
            int length = canonical.length();
            int end = start + length;
            if (end > visible.length() || !visible.regionMatches(true, start, canonical, 0, length)) continue;
            if (end < visible.length() && isNameChar(visible.charAt(end))) continue;
            return canonical;
        }
        return null;
    }

    /** 为 @在线玩家（玩家聊天正文）或独立在线玩家名（系统消息）插入头像留边。 */
    private static IChatComponent rewriteNames(IChatComponent node, String raw, RewriteState state, boolean mentionsOnly) {
        List<NameRange> ranges = findNameRanges(raw, state.onlineNames, mentionsOnly);
        if (ranges.isEmpty()) return null;
        ChatComponentText holder = new ChatComponentText("");
        int cursor = 0;
        for (int i = 0; i < ranges.size(); i++) {
            NameRange range = ranges.get(i);
            int start = range.start;
            int end = range.end;
            if (start > cursor) {
                String before = raw.substring(cursor, start);
                holder.appendSibling(styled(before, node.getChatStyle()));
                state.prefix.append(before);
            }
            state.slots.add(new AvatarBinding.Slot(identityFor(range.canonical), state.prefix.toString() + " ",
                visibleLength(state.prefix) + 1));
            ChatComponentText padding = new ChatComponentText(repeatSpace(AVATAR_SLOT_SPACES));
            padding.setChatStyle(new ChatStyle());
            holder.appendSibling(padding);
            state.prefix.append(repeatSpace(AVATAR_SLOT_SPACES));
            String mention = raw.substring(start, end);
            holder.appendSibling(styled(mention, node.getChatStyle()));
            state.prefix.append(mention);
            cursor = end;
        }
        if (cursor < raw.length()) {
            String after = raw.substring(cursor);
            holder.appendSibling(styled(after, node.getChatStyle()));
            state.prefix.append(after);
        }
        if (!node.getSiblings().isEmpty()) {
            IChatComponent tail = new ChatComponentText("");
            tail.setChatStyle(node.getChatStyle().createShallowCopy());
            for (Object child : node.getSiblings()) {
                if (!(child instanceof IChatComponent)) continue;
                IChatComponent childCopy = mentionsOnly ? rewriteTree((IChatComponent) child, state)
                    : rewriteSystemTree((IChatComponent) child, state);
                if (childCopy != null) tail.appendSibling(childCopy);
            }
            holder.appendSibling(tail);
        }
        return holder;
    }

    private static IChatComponent styled(String text, ChatStyle source) {
        ChatComponentText part = new ChatComponentText(text);
        part.setChatStyle(source == null ? new ChatStyle() : source.createShallowCopy());
        return part;
    }

    private static String repeatSpace(int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) sb.append(' ');
        return sb.toString();
    }

    private static final class RewriteState {
        final SenderFinder finder;
        final Map<String, String> onlineNames;
        final List<AvatarBinding.Slot> slots = new ArrayList<AvatarBinding.Slot>();
        final StringBuilder prefix = new StringBuilder();
        boolean bodyStarted;

        RewriteState(SenderFinder finder) {
            this.finder = finder;
            this.onlineNames = onlinePlayerNames();
        }
    }

    private static final class SenderFinder {
        int visibleChars;
        int slotIndex;
        int paddingSpaces;
        String senderName;
        IChatComponent senderNode;
        IChatComponent separatorNode;
        boolean found;
    }
}

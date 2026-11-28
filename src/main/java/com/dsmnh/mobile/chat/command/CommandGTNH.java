package com.dsmnh.mobile.chat.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.IChatComponent;

import com.dsmnh.mobile.chat.Tags;
import com.dsmnh.mobile.chat.bridge.MobileBridge;
import com.dsmnh.mobile.chat.chat.ChatFormat;
import com.dsmnh.mobile.chat.chat.ChatHeads;
import com.dsmnh.mobile.chat.chat.TeamInfo;
import com.dsmnh.mobile.chat.chat.WorldNameTable;
import com.dsmnh.mobile.chat.chat.WorldNames;
import com.dsmnh.mobile.chat.config.Config;
import com.dsmnh.mobile.chat.config.Rule;
import com.dsmnh.mobile.chat.nei.NeiLink;
import com.dsmnh.mobile.chat.net.Caps;
import com.dsmnh.mobile.chat.net.Clients;
import com.dsmnh.mobile.chat.relay.ChatRelay;

/** {@code /gtchat}：重载配置、查看状态、在没人聊天时造几条消息做验证。 */
public class CommandGTNH implements ICommand {

    private static final List<String> SUB = Arrays.asList("reload", "version", "status", "world", "test");

    @Override
    public String getCommandName() {
        return "gtchat";
    }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "/gtchat reload | version | status | world | test <chat|achievement|relay|nei|item> ...";
    }

    @Override
    @SuppressWarnings("rawtypes")
    public List getCommandAliases() {
        return null;
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        if (args.length == 0) {
            reply(sender, getCommandUsage(sender));
            return;
        }
        String sub = args[0].toLowerCase();
        if ("reload".equals(sub)) {
            Config.reload();
            if (Config.lastError == null) {
                reply(sender, "配置已重载：规则 " + Config.rules.size() + " 条，片段 " + Config.styles.size() + " 个");
            } else {
                reply(sender, "配置重载失败，沿用旧值：" + Config.lastError);
            }
            return;
        }
        if ("version".equals(sub)) {
            reply(sender, Tags.MODNAME + " " + Tags.VERSION);
            return;
        }
        if ("status".equals(sub)) {
            reply(sender, "服务器标识: " + Config.serverId + "（" + Config.serverDisplay + "）");
            reply(sender, "跨服转发: " + (Config.relayEnabled ? "开" : "关") + "，通道 " + Config.relayChannel
                + "，协议 " + Config.relayProtocol + "（接受 " + Config.relayMinProtocol + "~" + Config.relayProtocol + "）");
            reply(sender, "公屏对外投递: " + ChatRelay.activeSinkName() + "（relay.sink=" + Config.relaySink + "）");
            reply(sender, "服务端能力: " + Caps.describeServer(ChatRelay.serverCaps()));
            reply(sender, "客户端回执: " + Clients.summary());
            reply(sender, "成就公告: " + (Config.achievementEnabled ? "开" : "关")
                + "，NEI 桥: " + (NeiLink.available() ? (NeiLink.hookApplied() ? "可用（已注入）" : "可用（未注入）") : "不可用"));
            reply(sender, "手机端桥: " + (MobileBridge.enabled()
                ? "已接上 AEMobile，能力 " + mobileCaps()
                : "未发现 AEMobile（手机端相关功能全部关闭，本模组独立可用）"));
            reply(sender, "聊天头像兼容: " + ChatHeads.describe());
            return;
        }
        if ("world".equals(sub)) {
            world(sender, args);
            return;
        }
        if ("test".equals(sub)) {
            test(sender, args);
            return;
        }
        reply(sender, getCommandUsage(sender));
    }

    private void test(ICommandSender sender, String[] args) {
        if (args.length < 2) {
            reply(sender, "/gtchat test chat <内容> | json <内容> | bench [次数] | achievement <成就ID> | relay <内容> | nei | item [物品名]");
            return;
        }
        String kind = args[1].toLowerCase();
        if ("chat".equals(kind)) {
            String text = join(args, 2);
            EntityPlayerMP player = asPlayer(sender);
            if (player == null) {
                // 没有玩家时把渲染结果直接回显，方便在控制台核对格式
                ChatFormat.Ctx ctx = new ChatFormat.Ctx();
                ctx.player = "Steve";
                ctx.world = "主世界";
                ctx.server = Config.serverDisplay;
                ctx.message = ChatFormat.sanitize(text);
                ctx.keepClick = true;
                reply(sender, describe(ChatFormat.render(ctx, Config.rules.isEmpty() ? null : Config.rules.get(Config.rules.size() - 1))));
                return;
            }
            broadcastAs(player, text);
            reply(sender, "已按 " + player.getCommandSenderName() + " 的身份广播一条聊天");
            return;
        }
        if ("achievement".equals(kind)) {
            String id = args.length > 2 ? join(args, 2) : "achievement.mineWood";
            ChatFormat.Ctx ctx = new ChatFormat.Ctx();
            ctx.player = asPlayer(sender) == null ? "Steve" : asPlayer(sender).getCommandSenderName();
            ctx.server = Config.serverDisplay;
            IChatComponent line = ChatFormat.render(ctx, Config.achievementLayout.replace("{achievement}", id));
            // 和真实路径一致：手机端只收成就名，系统行自己拼玩家名
            MobileBridge.push(line, ctx.player, "", id, Config.serverDisplay, false, MobileBridge.KIND_ACHIEVEMENT);
            MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
            ChatRelay.forwardAchievement(ctx.player, id);
            reply(sender, "已广播成就公告: " + id);
            return;
        }
        if ("relay".equals(kind)) {
            String text = join(args, 2);
            ChatRelay.debugInject("test-origin", "测试服", "Steve", text);
            // 没有玩家时把接收端渲染出来的样子回显，方便核对来源服务器名与格式
            ChatFormat.Ctx ctx = sample();
            ctx.server = "测试服";
            ctx.message = ChatFormat.sanitize(text);
            reply(sender, "接收端渲染: " + describe(ChatFormat.render(ctx, Config.rules.isEmpty() ? null : Config.rules.get(Config.rules.size() - 1))));
            return;
        }
        if ("nei".equals(kind)) {
            reply(sender, "NEI 桥: " + (NeiLink.available() ? (NeiLink.hookApplied() ? "可用（已注入）" : "可用（未注入）") : "未检测到 NEI"));
            return;
        }
        if ("app".equals(kind)) {
            // 本机只有一台后端，跨服接收端只能靠伪造一帧来验证
            String name = args.length > 2 ? args[2] : "Tester";
            String text = args.length > 3 ? join(args, 3) : "手机端跨服测试";
            ChatRelay.debugInjectApp("test-origin", "测试服", name, text);
            reply(sender, "已按「测试服 → " + Config.serverDisplay + "」注入手机端消息: "
                + name + ": " + text);
            return;
        }
        if ("team".equals(kind)) {
            EntityPlayerMP target = args.length > 2
                ? MinecraftServer.getServer().getConfigurationManager().func_152612_a(join(args, 2))
                : asPlayer(sender);
            reply(sender, target == null ? "玩家不在线" : TeamInfo.debug(target));
            return;
        }
        if ("item".equals(kind)) {
            // 造一条和 NEI 真实分享同构的消息：文本 + /nei_bookmark 点击 + 多行悬停。
            // 本机没有真人用 NEI 分享时，靠这条验证手机端能否把物品从正文里认出来。
            String name = args.length > 2 ? join(args, 2) : "石头";
            ChatComponentText item = new ChatComponentText("[" + name + "]");
            ChatStyle st = new ChatStyle();
            st.setChatClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/nei_bookmark test" + System.nanoTime()));
            st.setChatHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                new ChatComponentText("GT " + name + "\n可堆叠 64")));
            item.setChatStyle(st);

            ChatFormat.Ctx ctx = sample();
            ctx.server = "测试服";
            ctx.item = item;
            IChatComponent line = ChatFormat.render(ctx, Config.neiLayout);
            MobileBridge.push(line, "Steve", "", "", "测试服", true, MobileBridge.KIND_GAME);
            MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
            reply(sender, "已广播物品链接: " + name);
            return;
        }
        if ("json".equals(kind)) {
            // 第一个参数可以是规则名，用来看指定规则（比如管理员）渲染成什么样
            Rule rule = null;
            String text;
            if (args.length > 2 && findRule(args[2]) != null) {
                rule = findRule(args[2]);
                text = join(args, 3);
            } else {
                text = join(args, 2);
            }
            ChatFormat.Ctx ctx = sample();
            ctx.message = ChatFormat.sanitize(text);
            IChatComponent line = ChatFormat.render(ctx, rule != null ? rule : (Config.rules.isEmpty() ? null : Config.rules.get(Config.rules.size() - 1)));
            String json = com.dsmnh.mobile.chat.util.Reflect.toJson(line);
            reply(sender, json.isEmpty() ? "序列化失败" : json);
            return;
        }
        if ("bench".equals(kind)) {
            bench(sender, args.length > 2 ? args[2] : "20000");
            return;
        }
        reply(sender, "未知的测试类型: " + kind);
    }

    /**
     * {@code /gtchat world}：维护世界显示名。
     *
     * <p>名字存在主世界文件夹的 {@code dsmnhchat-worlds.yml} 里，随存档走；
     * Multiverse 下线后这是唯一的改名入口，因此只保留管理员可用（命令本身要求 op 等级 2）。
     */
    private void world(ICommandSender sender, String[] args) {
        if (args.length < 2) {
            listWorlds(sender);
            return;
        }
        String action = args[1].toLowerCase();
        if ("list".equals(action)) {
            listWorlds(sender);
            return;
        }
        if ("set".equals(action)) {
            if (args.length < 4) {
                reply(sender, "用法: /gtchat world set <维度> <名字>");
                return;
            }
            Integer dim = WorldNameTable.toDim(args[2]);
            if (dim == null) {
                reply(sender, "维度必须是整数，例如 0、-1、180（收到 " + args[2] + "）");
                return;
            }
            String name = join(args, 3);
            if (!WorldNameTable.setName(dim.intValue(), name)) {
                reply(sender, "命名失败: " + (WorldNameTable.lastError == null ? "未知原因" : WorldNameTable.lastError));
                return;
            }
            reply(sender, "维度 " + dim + " 已命名为「" + WorldNameTable.nameOf(dim.intValue()) + "」");
            return;
        }
        if ("remove".equals(action)) {
            if (args.length < 3) {
                reply(sender, "用法: /gtchat world remove <维度>");
                return;
            }
            Integer dim = WorldNameTable.toDim(args[2]);
            if (dim == null) {
                reply(sender, "维度必须是整数，例如 0、-1、180（收到 " + args[2] + "）");
                return;
            }
            if (!WorldNameTable.removeName(dim.intValue())) {
                reply(sender, WorldNameTable.lastError == null ? "删除失败" : WorldNameTable.lastError);
                return;
            }
            reply(sender, "已删除维度 " + dim + " 的命名，恢复默认显示");
            return;
        }
        if ("here".equals(action)) {
            hereWorld(sender, args);
            return;
        }
        reply(sender, "/gtchat world [list] | set <维度> <名字> | remove <维度> | here [名字]");
    }

    /** {@code /gtchat world here [名字]}：查看当前维度，或直接给它命名。 */
    private void hereWorld(ICommandSender sender, String[] args) {
        EntityPlayerMP player = sender instanceof EntityPlayerMP ? (EntityPlayerMP) sender : null;
        if (player == null) {
            reply(sender, "here 需要在游戏里执行，控制台看不到所在维度");
            return;
        }
        int dim;
        try {
            dim = player.worldObj.provider.dimensionId;
        } catch (Throwable t) {
            reply(sender, "读取所在维度失败: " + t);
            return;
        }
        if (args.length >= 3) {
            String name = join(args, 2);
            if (!WorldNameTable.setName(dim, name)) {
                reply(sender, "命名失败: " + (WorldNameTable.lastError == null ? "未知原因" : WorldNameTable.lastError));
                return;
            }
            reply(sender, "当前维度 " + dim + " 已命名为「" + WorldNameTable.nameOf(dim) + "」");
            return;
        }
        String current = WorldNameTable.nameOf(dim);
        reply(sender, "当前维度 " + dim + "，显示名「" + WorldNames.display("", dim, "") + "」"
            + (current == null ? "（未命名，来自内置维度表或后备规则）" : "（文件里的命名）"));
    }

    /** 列出全部命名；文件不存在时提示位置，方便服主手工编辑。 */
    private void listWorlds(ICommandSender sender) {
        WorldNameTable.reloadIfChanged();
        Map<Integer, String> all = WorldNameTable.snapshot();
        reply(sender, "世界名文件: " + WorldNameTable.filePath());
        if (all.isEmpty()) {
            reply(sender, "还没有命名。用 /gtchat world set <维度> <名字> 添加；未命名的世界按内置维度表显示");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, String> e : all.entrySet()) {
            if (sb.length() > 0) sb.append("，");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        reply(sender, "已命名 " + all.size() + " 个世界: " + sb);
    }

    /** 手机端实际能拿到的能力，和 AEMobile 握手下发的 `caps` 是同一套口径 */
    private static String mobileCaps() {
        StringBuilder sb = new StringBuilder("chat");
        if (TeamInfo.available()) sb.append("/team");
        sb.append("/world");
        if (Config.relayEnabled) sb.append("/relay");
        return sb.toString();
    }

    private static Rule findRule(String name) {
        for (Rule r : Config.rules) {
            if (r.name.equals(name)) return r;
        }
        return null;
    }

    private static ChatFormat.Ctx sample() {
        ChatFormat.Ctx ctx = new ChatFormat.Ctx();
        ctx.player = "Steve";
        ctx.world = "主世界";
        ctx.server = Config.serverDisplay;
        ctx.message = "hello world";
        ctx.keepClick = true;
        return ctx;
    }

    /** 渲染开销基准：分别测「布局已编译」和「每次重新编译」两条路径。 */
    private static void bench(ICommandSender sender, String countText) {
        int n;
        try {
            n = Math.max(1000, Math.min(200000, Integer.parseInt(countText.trim())));
        } catch (NumberFormatException e) {
            n = 20000;
        }
        String layout = Config.rules.isEmpty() ? "&6[&e{server}&6]{world}{player}&r: {message}" : Config.rules.get(Config.rules.size() - 1).layout;
        ChatFormat.Ctx ctx = sample();

        for (int i = 0; i < 2000; i++) ChatFormat.render(ctx, layout);

        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) ChatFormat.render(ctx, layout);
        long cached = System.nanoTime() - t0;

        for (int i = 0; i < 2000; i++) ChatFormat.renderUncached(ctx, layout);

        t0 = System.nanoTime();
        for (int i = 0; i < n; i++) ChatFormat.renderUncached(ctx, layout);
        long raw = System.nanoTime() - t0;

        // 不带样式的布局：用来区分「颜色码解析」和「悬停/点击构造」各占多少
        String plainLayout = "&6[&e{server}&6]{world}{player}&r: {message}";
        for (int i = 0; i < 2000; i++) ChatFormat.render(ctx, plainLayout);
        t0 = System.nanoTime();
        for (int i = 0; i < n; i++) ChatFormat.render(ctx, plainLayout);
        long plain = System.nanoTime() - t0;

        reply(sender, String.format("渲染 %d 次：已编译布局 %.0f ns/次，每次重编译 %.0f ns/次，无悬停点击 %.0f ns/次", n,
            cached / (double) n, raw / (double) n, plain / (double) n));
    }

    private static void broadcastAs(EntityPlayerMP player, String message) {
        Rule rule = ChatFormat.pick(player);
        ChatFormat.Ctx ctx = new ChatFormat.Ctx();
        ctx.player = player.getCommandSenderName();
        ctx.world = ChatFormat.worldName(player);
        ctx.server = Config.serverDisplay;
        ctx.message = ChatFormat.sanitize(message);
        ctx.keepClick = true;
        IChatComponent line = ChatFormat.render(ctx, rule);
        MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
        ChatRelay.forwardChat(player, ctx.message, rule.name);
    }

    private static EntityPlayerMP asPlayer(ICommandSender sender) {
        if (sender instanceof EntityPlayerMP) return (EntityPlayerMP) sender;
        List<?> players = MinecraftServer.getServer().getConfigurationManager().playerEntityList;
        for (Object o : players) {
            if (o instanceof EntityPlayerMP) return (EntityPlayerMP) o;
        }
        return null;
    }

    private static String join(String[] args, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(args[i]);
        }
        return sb.toString();
    }

    /** 把组件树摊平成一行，用于在控制台核对渲染结果。 */
    private static String describe(IChatComponent root) {
        StringBuilder sb = new StringBuilder();
        describe(root, sb);
        return sb.toString();
    }

    private static void describe(IChatComponent node, StringBuilder sb) {
        if (node == null) return;
        String text = node.getUnformattedText();
        sb.append('<').append(text).append('>');
        ChatStyle style = node.getChatStyle();
        if (style != null) {
            if (style.getColor() != null) sb.append("(color=").append(style.getColor()).append(')');
            if (style.getChatClickEvent() != null) {
                sb.append("(click=").append(style.getChatClickEvent().getAction()).append(':')
                    .append(style.getChatClickEvent().getValue()).append(')');
            }
            if (style.getChatHoverEvent() != null) sb.append("(hover)");
        }
        for (Object child : node.getSiblings()) {
            if (child instanceof IChatComponent) describe((IChatComponent) child, sb);
        }
    }

    private static void reply(ICommandSender sender, String text) {
        sender.addChatMessage(new ChatComponentText("[HorizonChat] " + text));
    }

    @Override
    public boolean canCommandSenderUseCommand(ICommandSender sender) {
        return sender.canCommandSenderUseCommand(2, "gtchat");
    }

    @Override
    @SuppressWarnings("rawtypes")
    public List addTabCompletionOptions(ICommandSender sender, String[] args) {
        if (args.length == 1) {
            List<String> out = new ArrayList<String>();
            for (String s : SUB) {
                if (s.startsWith(args[0].toLowerCase())) out.add(s);
            }
            return out;
        }
        if (args.length == 2 && "test".equalsIgnoreCase(args[0])) {
            return Arrays.asList("chat", "json", "bench", "achievement", "relay", "nei", "app", "team", "item");
        }
        if (args.length == 2 && "world".equalsIgnoreCase(args[0])) {
            return Arrays.asList("list", "set", "remove", "here");
        }
        return null;
    }

    @Override
    public boolean isUsernameIndex(String[] args, int index) {
        return false;
    }

    @Override
    public int compareTo(Object o) {
        return 0;
    }
}

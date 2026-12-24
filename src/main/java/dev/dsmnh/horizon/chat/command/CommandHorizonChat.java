package dev.dsmnh.horizon.chat.command;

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

import dev.dsmnh.horizon.chat.Tags;
import dev.dsmnh.horizon.chat.bridge.MobileBridge;
import dev.dsmnh.horizon.chat.chat.ChatFormat;
import dev.dsmnh.horizon.chat.chat.ChatHeads;
import dev.dsmnh.horizon.chat.chat.ChatJsonCache;
import dev.dsmnh.horizon.chat.chat.DimResolver;
import dev.dsmnh.horizon.chat.chat.DimensionTeleporter;
import dev.dsmnh.horizon.chat.chat.McText;
import dev.dsmnh.horizon.chat.chat.TeamInfo;
import dev.dsmnh.horizon.chat.chat.VoltageInfo;
import dev.dsmnh.horizon.chat.chat.WorldNames;
import dev.dsmnh.horizon.chat.config.Config;
import dev.dsmnh.horizon.chat.config.Rule;
import dev.dsmnh.horizon.chat.nei.NeiLink;
import dev.dsmnh.horizon.chat.net.Caps;
import dev.dsmnh.horizon.chat.net.Clients;
import dev.dsmnh.horizon.chat.relay.ChatRelay;

/** {@code /gtchat}：重载配置、查看状态、在没人聊天时造几条消息做验证。 */
public class CommandHorizonChat implements ICommand {

    /** 新主名 horizonchat；gtchat 实例作为长期别名保留，共享全部处理逻辑。 */
    private final String commandName;

    public CommandHorizonChat() { this("horizonchat"); }

    public CommandHorizonChat(String commandName) { this.commandName = commandName; }

    private static final List<String> SUB = Arrays.asList("reload", "version", "status", "world", "home", "test", "tpx");

    @Override
    public String getCommandName() {
        return commandName;
    }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "/" + commandName + " reload | version | status | world | home | test ... | tpx <维度> | tpx <玩家> <维度>";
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
            WorldNames.reload();
            if (WorldNames.lastError() != null) reply(sender, "名称文件重载失败：" + WorldNames.lastError());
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
            reply(sender, "服务端能力: " + Caps.describeServer(ChatRelay.serverCaps()));
            reply(sender, "跨服灰化: " + (Config.relayGrayRemote ? "开（别的子服的玩家聊天整条变灰）" : "关（远端聊天保留原配色）"));
            reply(sender, "客户端回执: " + Clients.summary());
            reply(sender, dev.dsmnh.horizon.chat.util.MainThread.summary());
            reply(sender, ChatJsonCache.summary());
            reply(sender, "成就公告: " + (Config.achievementEnabled ? "开" : "关")
                + "，NEI 桥: " + (NeiLink.available() ? (NeiLink.hookApplied() ? "可用（已注入）" : "可用（未注入）") : "不可用"));
            reply(sender, "NEI 分享上限: " + NeiLink.describeLimit());
            reply(sender, "手机端桥: " + (MobileBridge.enabled()
                ? "已接上 AEMobile，能力 " + mobileCaps()
                : "未发现 AEMobile（手机端相关功能全部关闭，本模组独立可用）"));
            reply(sender, "聊天头像兼容: " + ChatHeads.describe());
            reply(sender, "服务端工具: " + ServerTools.statusLine());
            return;
        }
        if ("world".equals(sub)) {
            world(sender, args);
            return;
        }
        if ("home".equals(sub)) {
            home(sender, args);
            return;
        }
        if ("test".equals(sub)) {
            test(sender, args);
            return;
        }
        // 传送：/gtchat tpx <维度> 与 /gtchat tpx <玩家> <维度>
        if ("tpx".equals(sub)) {
            tpx(sender, args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0]);
            return;
        }
        reply(sender, getCommandUsage(sender));
    }

    /**
     * 传送：{@code /gtchat tpx <维度>} 把自己送过去，{@code /gtchat tpx <玩家> <维度>} 送别人。
     *
     * <p><b>必须是 {@code tpx} 这个显式子命令</b>：早先做成「无前缀兜底」时，
     * {@code /gtchat <维度>} 与现有子命令共用第一个参数位，玩家输错一个子命令名
     * 会被当成维度名去解析，回显「找不到维度」，看起来像维度写错了而不是命令写错了。
     * 用固定前缀后，命令名与维度名彻底分开。
     *
     * <p>参数个数决定语义，不做「先当玩家名试、再当维度名试」的回退：
     * 那会让「玩家名恰好和维度名重名」变成隐式行为，排查时极难看出走了哪条分支。
     */
    private void tpx(ICommandSender sender, String[] rest) {
        if (rest.length == 0) {
            reply(sender, "用法：/gtchat tpx <维度>  或  /gtchat tpx <玩家> <维度>");
            reply(sender, "维度可写 ID（1）、dimN（dim1）、world、中文名（末地）或 /gtchat world 起的名字");
            return;
        }
        if (rest.length > 2) {
            reply(sender, "用法：/gtchat tpx <维度>  或  /gtchat tpx <玩家> <维度>");
            return;
        }

        // 单参数：只有自传才合法。这里**必须**要求发送者本人是玩家 ——
        // 不能用 asPlayer()：它对控制台会回退成「第一个在线玩家」，
        // 那样控制台执行 `gtchat tpx 末地` 会把一个无关玩家传走。
        if (rest.length == 1) {
            if (!(sender instanceof EntityPlayerMP)) {
                reply(sender, "控制台请指定玩家名：/gtchat tpx <玩家> <维度>");
                return;
            }
            EntityPlayerMP self = (EntityPlayerMP) sender;
            DimResolver.Result dim = DimResolver.resolve(rest[0]);
            if (!dim.ok()) {
                reply(sender, "传送失败：" + dim.error);
                reply(sender, "可用名字：" + joinShort(DimResolver.candidates(), 12)
                    + "，或直接写维度 ID（如 1、dim1）");
                return;
            }
            doTeleport(sender, self, dim);
            return;
        }

        // 双参数：<玩家> <维度>
        EntityPlayerMP target = MinecraftServer.getServer() == null ? null
            : MinecraftServer.getServer().getConfigurationManager().func_152612_a(rest[0]);
        if (target == null) {
            reply(sender, "玩家不在线：" + rest[0]);
            return;
        }
        DimResolver.Result dim = DimResolver.resolve(rest[1]);
        if (!dim.ok()) {
            reply(sender, "传送失败：" + dim.error);
            reply(sender, "可用名字：" + joinShort(DimResolver.candidates(), 12)
                + "，或直接写维度 ID（如 1、dim1）");
            return;
        }
        doTeleport(sender, target, dim);
    }

    /** 执行一次传送并把结果分别回显给执行者与目标玩家。 */
    private void doTeleport(ICommandSender sender, EntityPlayerMP target,
        DimResolver.Result dim) {
        DimensionTeleporter.Result r = DimensionTeleporter.teleport(target, dim.dim);
        if (!r.ok) {
            reply(sender, "传送失败：" + r.message);
            return;
        }
        String where = "维度 " + r.dim + " 出生点 " + r.x + "," + r.y + "," + r.z;
        boolean self = sender instanceof EntityPlayerMP && sender == target;
        reply(sender, (self ? "已传送到 " : "已把 " + target.getCommandSenderName() + " 传送到 ") + where
            + "（按「" + dim.matchedBy + "」解析）");
        if (!self) {
            IChatComponent note = McText.of("&7[HorizonChat] &e你被管理员传送到了 &f" + where);
            target.addChatMessage(note);
        }
    }

    /** 在线玩家名，供传送命令的 Tab 补全用；服务端未就绪时返回空表。 */
    private static List<String> onlineNames() {
        List<String> out = new ArrayList<String>();
        try {
            MinecraftServer server = MinecraftServer.getServer();
            if (server == null) return out;
            for (Object o : server.getConfigurationManager().playerEntityList) {
                if (o instanceof EntityPlayerMP) {
                    out.add(((EntityPlayerMP) o).getCommandSenderName());
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 把候选列表截断成一行回显，避免刷出一屏。 */
    private static String joinShort(List<String> items, int max) {        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (String s : items) {
            if (n++ >= max) {
                sb.append(" …");
                break;
            }
            if (sb.length() > 0) sb.append("、");
            sb.append(s);
        }
        return sb.toString();
    }

    /**
     * {@code /gtchat world}：维护通用世界名。
     *
     * <p>名字存在主世界文件夹的 {@value dev.dsmnh.horizon.chat.chat.WorldNames#FILE_NAME} 里，随存档走；
     * Multiverse 下线后这是唯一的改名入口，因此只保留管理员可用（命令本身要求 op 等级 2）。
     */
    private void world(ICommandSender sender, String[] args) {
        String usage = "/gtchat world [list] | set <维度> <名字> | remove <维度> | here [名字]";
        String action = args.length > 1 ? args[1].toLowerCase() : "list";
        if ("list".equals(action)) {
            reply(sender, "世界名文件: " + WorldNames.worldsFile());
            Map<Integer, String> all = WorldNames.worlds();
            if (all.isEmpty()) {
                reply(sender, "还没有命名任何世界，用 /gtchat world set <维度> <名字> 添加");
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Integer, String> e : all.entrySet()) {
                if (sb.length() > 0) sb.append('，');
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            reply(sender, "已命名 " + all.size() + " 个世界: " + sb);
            return;
        }
        if ("set".equals(action)) {
            if (args.length < 4) {
                reply(sender, "用法: /gtchat world set <维度> <名字>");
                return;
            }
            Integer dim = WorldNames.toDim(args[2]);
            if (dim == null) {
                reply(sender, "维度必须是整数，例如 0、-1、180（收到 " + args[2] + "）");
                return;
            }
            String name = join(args, 3);
            if (WorldNames.setWorld(dim.intValue(), name)) {
                reply(sender, "维度 " + dim + " 已命名为「" + WorldNames.worldNameOf(dim) + "」");
            } else {
                reply(sender, "命名失败: " + WorldNames.lastError());
            }
            return;
        }
        if ("remove".equals(action)) {
            if (args.length < 3) {
                reply(sender, "用法: /gtchat world remove <维度>");
                return;
            }
            Integer dim = WorldNames.toDim(args[2]);
            if (dim == null) {
                reply(sender, "维度必须是整数，例如 0、-1、180（收到 " + args[2] + "）");
                return;
            }
            if (WorldNames.removeWorld(dim.intValue())) {
                reply(sender, "已删除维度 " + dim + " 的命名，恢复默认显示");
            } else {
                reply(sender, "删除失败: " + WorldNames.lastError());
            }
            return;
        }
        if ("here".equals(action)) {
            EntityPlayerMP player = sender instanceof EntityPlayerMP ? (EntityPlayerMP) sender : null;
            if (player == null) {
                reply(sender, "here 需要在游戏里执行");
                return;
            }
            int dim = player.worldObj.provider.dimensionId;
            if (args.length >= 3) {
                String name = join(args, 2);
                if (WorldNames.setWorld(dim, name)) {
                    reply(sender, "当前维度 " + dim + " 已命名为「" + WorldNames.worldNameOf(dim) + "」");
                } else {
                    reply(sender, "命名失败: " + WorldNames.lastError());
                }
                return;
            }
            String named = WorldNames.worldNameOf(dim);
            String shown = dev.dsmnh.horizon.chat.chat.ChatFormat.worldName(player);
            String id = dev.dsmnh.horizon.chat.chat.WorldNames.ofId(player);
            reply(sender, "当前维度 " + dim + "，显示名「" + shown + "」"
                + (named != null ? "（来自世界名文件）" : "（未命名，来自内置维度表或后备规则）"));
            reply(sender, "原始标识: " + (id.isEmpty() ? "读不到" : id) + "，鼠标悬停世界名可见");
            return;
        }
        reply(sender, usage);
    }

    /**
     * {@code /gtchat home}：维护家园世界名。
     *
     * <p>家园世界的名字单独存 {@value dev.dsmnh.horizon.chat.chat.WorldNames#HOME_FILE_NAME}，
     * 键是家园编号而不是维度 ID —— 家园被重建后维度 ID 会变，编号才是玩家认得的。
     */
    private void home(ICommandSender sender, String[] args) {
        String usage = "/gtchat home [list] | <编号> <名字> | set <编号> <名字> | remove <编号> | here [名字]";
        String action = args.length > 1 ? args[1].toLowerCase() : "list";
        if ("list".equals(action)) {
            reply(sender, "家园名文件: " + WorldNames.homesFile());
            Map<Integer, String> all = WorldNames.homes();
            if (all.isEmpty()) {
                reply(sender, "还没有命名任何家园，用 /gtchat home <编号> <名字> 添加");
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Integer, String> e : all.entrySet()) {
                if (sb.length() > 0) sb.append('，');
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            reply(sender, "已命名 " + all.size() + " 个家园: " + sb);
            return;
        }
        if ("remove".equals(action)) {
            if (args.length < 3) {
                reply(sender, "用法: /gtchat home remove <编号>");
                return;
            }
            Integer num = WorldNames.toDim(args[2]);
            if (num == null) {
                reply(sender, "家园编号必须是整数，例如 180（收到 " + args[2] + "）");
                return;
            }
            if (WorldNames.removeHome(num.intValue())) {
                reply(sender, "已删除家园 #" + num + " 的命名，恢复默认显示");
            } else {
                reply(sender, "删除失败: " + WorldNames.lastError());
            }
            return;
        }
        if ("here".equals(action)) {
            EntityPlayerMP player = sender instanceof EntityPlayerMP ? (EntityPlayerMP) sender : null;
            if (player == null) {
                reply(sender, "here 需要在游戏里执行");
                return;
            }
            String folder = player.worldObj.provider.getSaveFolder();
            if (folder == null || folder.isEmpty()) folder = player.worldObj.getWorldInfo().getWorldName();
            if (!WorldNames.isPersonal(folder)) {
                reply(sender, "当前不在家园世界（" + dev.dsmnh.horizon.chat.chat.ChatFormat.worldName(player) + "）");
                return;
            }
            Integer num = WorldNames.homeNumber(folder, player.worldObj.provider.dimensionId);
            if (args.length >= 3) {
                String name = join(args, 2);
                if (WorldNames.setHome(num.intValue(), name)) {
                    reply(sender, "家园 #" + num + " 已命名为「" + WorldNames.homeNameOf(num) + "」");
                } else {
                    reply(sender, "命名失败: " + WorldNames.lastError());
                }
                return;
            }
            String named = WorldNames.homeNameOf(num);
            reply(sender, "当前家园 #" + num + "，显示名「" + dev.dsmnh.horizon.chat.chat.ChatFormat.worldName(player) + "」"
                + (named != null ? "（来自家园名文件）" : "（未命名，显示为 家园 #编号）"));
            return;
        }
        // 省略 set 的写法：/gtchat home <编号> <名字>
        if (args.length >= 3) {
            Integer num = WorldNames.toDim("set".equals(action) ? args[2] : args[1]);
            String name = join(args, "set".equals(action) ? 3 : 2);
            if (num == null) {
                reply(sender, "家园编号必须是整数，例如 180（收到 " + ("set".equals(action) ? args[2] : args[1]) + "）");
                return;
            }
            if (WorldNames.setHome(num.intValue(), name)) {
                reply(sender, "家园 #" + num + " 已命名为「" + WorldNames.homeNameOf(num) + "」");
            } else {
                reply(sender, "命名失败: " + WorldNames.lastError());
            }
            return;
        }
        reply(sender, usage);
    }

    private void test(ICommandSender sender, String[] args) {
        if (args.length < 2) {
            reply(sender, "/gtchat test chat <内容> | json <内容> | relayjson <内容> | bench [次数] | achievement <成就ID> | relay <内容> | nei | neiguard [字节数] [live] | item [物品名] | voltage [玩家名] | broadcast <正文>");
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
                ctx.worldId = dev.dsmnh.horizon.chat.chat.WorldNames.describeWorldId(0);
                ctx.worldDim = "0";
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
            // 没有玩家时把接收端渲染出来的样子回显，方便核对来源服务器名与格式。
            // 走 ChatRelay.renderRemote 而不是在这里另建一个 ctx 手渲：
            // 手渲会绕过接收端的灰化，改坏了也看不出区别 —— 这正是「灰化未实现」
            // 长期没被发现的原因（验证路径与真实路径不是同一条）。
            reply(sender, "接收端渲染: " + describe(ChatRelay.renderRemoteDebug(
                "测试服", "Steve", "主世界", "world", "0", text, "")));
            return;
        }
        if ("nei".equals(kind)) {
            reply(sender, "NEI 桥: " + (NeiLink.available() ? (NeiLink.hookApplied() ? "可用（已注入）" : "可用（未注入）") : "未检测到 NEI"));
            reply(sender, "分享上限: " + NeiLink.describeLimit());
            return;
        }
        if ("neiguard".equals(kind)) {
            boolean live = args.length > 3 && "live".equalsIgnoreCase(args[3]);
            neiGuard(sender, args.length > 2 ? args[2] : "41036", live);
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
            // 玩家执行时用他自己的位置，才能核对家园世界的原始标识与悬停内容
            EntityPlayerMP self = asPlayer(sender);
            if (self != null) {
                ctx.player = self.getCommandSenderName();
                ctx.world = ChatFormat.worldName(self);
                ctx.worldId = dev.dsmnh.horizon.chat.chat.WorldNames.ofId(self);
                ctx.worldDim = String.valueOf(self.worldObj.provider.dimensionId);
            }
            ctx.message = ChatFormat.sanitize(text);
            IChatComponent line = ChatFormat.render(ctx, rule != null ? rule : (Config.rules.isEmpty() ? null : Config.rules.get(Config.rules.size() - 1)));
            String json = dev.dsmnh.horizon.chat.util.Reflect.toJson(line);
            reply(sender, json.isEmpty() ? "序列化失败" : json);
            return;
        }
        if ("relayjson".equals(kind)) {
            String text = join(args, 2);
            IChatComponent line = ChatRelay.renderRemoteDebug(
                "测试服", "Steve", "主世界", "world", "0", text, "");
            String json = dev.dsmnh.horizon.chat.util.Reflect.toJson(line);
            reply(sender, json.isEmpty() ? "序列化失败" : json);
            return;
        }
        if ("bench".equals(kind)) {
            bench(sender, args.length > 2 ? args[2] : "20000");
            return;
        }
        if ("voltage".equals(kind)) {
            voltage(sender, args.length > 2 ? join(args, 2) : null);
            return;
        }
        if ("dim".equals(kind)) {
            dimSelfTest(sender, args.length > 2 ? join(args, 2) : null);
            return;
        }
        if ("broadcast".equals(kind)) {            String text = join(args, 2);
            if (text.isEmpty()) {
                reply(sender, "用法：/gtchat test broadcast <播报正文>");
                reply(sender, "当前前缀表 " + Config.broadcastLocalPrefixes.size() + " 条："
                    + String.join(" ", Config.broadcastLocalPrefixes));
                return;
            }
            boolean local = ChatRelay.isLocalOnlyBroadcast(text);
            reply(sender, "判定: " + (local ? "只在本服显示（不跨服）" : "会跨服"));
            reply(sender, "前缀表: " + Config.broadcastLocalPrefixes.size() + " 条");
            return;
        }
        reply(sender, "未知的测试类型: " + kind);
    }

    /**
     * {@code /gtchat test dim [输入]}：核对维度名解析。
     *
     * <p>不带参数时跑一整张固定用例表（含你要求的那几种写法），带参数时只解析那一个输入。
     * 解析依赖 Minecraft 的类，纯 JVM 单测跑不了，所以在服务端内做同源验证 ——
     * 这也是之前「测试路径与生产路径不同源」那条教训的延续。
     */
    private void dimSelfTest(ICommandSender sender, String only) {
        if (only != null && !only.trim().isEmpty()) {
            DimResolver.Result r = DimResolver.resolve(only);
            reply(sender, "输入 [" + only + "] → " + (r.ok()
                ? ("维度 " + r.dim + "（按 " + r.matchedBy + " 解析）")
                : r.error));
            return;
        }
        // 已注册但未加载的维度：这正是「按需加载」要验证的对象
        StringBuilder idle = new StringBuilder();
        int idleCount = 0;
        try {
            // Forge 1.7.10 的 getIDs() 仅列出已加载的世界，getWorld() 只查询内存。
            Integer[] ids = net.minecraftforge.common.DimensionManager.getStaticDimensionIDs();
            if (ids != null) {
                for (Integer id : ids) {
                    if (id == null) continue;
                    if (net.minecraftforge.common.DimensionManager.getWorld(id.intValue()) != null) continue;
                    idleCount++;
                    if (idle.length() < 200) {
                        if (idle.length() > 0) idle.append(',');
                        idle.append(id);
                    }
                }
            }
        } catch (Throwable t) {
            idle.append("查询失败:").append(t);
        }
        reply(sender, "已注册但未加载的维度 " + idleCount + " 个：" + idle);
        reply(sender, "已加载 " + WorldNames.loadedProviderIndex().size() + " 个维度名可反查");

        String[] cases = {
            "1", "DIM1", "dim1", "末地", "&c末地", "§c末地", "末地 ", "下界", "-1", "world", "0"
        };
        int ok = 0;
        int expectDim1 = 0;
        StringBuilder sb = new StringBuilder();
        for (String c : cases) {
            DimResolver.Result r = DimResolver.resolve(c);
            if (r.ok()) ok++;
            if (r.ok() && r.dim == 1) expectDim1++;
            if (sb.length() > 0) sb.append(" | ");
            sb.append(c).append("→").append(r.ok() ? String.valueOf(r.dim) : "✗");
        }
        reply(sender, "解析用例：" + sb);
        reply(sender, "成功 " + ok + "/" + cases.length + "，其中解析到维度 1 的有 " + expectDim1 + " 个"
            + "（期望：1/ DIM1/ dim1/ 末地/ &c末地/ §c末地/ 末地(带空格) 共 7 个）");
        reply(sender, "非法输入应报错：");
        for (String bad : new String[] { "不存在的世界", "", "dimx", "1.5" }) {
            DimResolver.Result r = DimResolver.resolve(bad);
            reply(sender, "  [" + bad + "] → " + (r.ok() ? ("误判为维度 " + r.dim) : r.error));
        }
        reply(sender, "候选：" + joinShort(DimResolver.candidates(), 20));
    }

    /**
     * {@code /gtchat test voltage [玩家名]}：查出这个玩家被判成哪一档，以及每个档位的命中情况。
     *
     * <p>存在的理由：电压是「静默失败」最集中的地方 —— 里程碑 UUID 写错、任务库换了版本、
     * BetterQuesting 没挂上，表现都是同一件事：什么也不显示，也不报错。
     * 没有这条命令，只能靠猜。上一版把 UIV/UMV 的两个 UUID 判成「错的值」，
     * 就是因为在日志里找不到任何线索。
     *
     * <p>查询会在主线程（命令本来就在主线程）直接读任务库，与生产路径同源。
     */
    private void voltage(ICommandSender sender, String name) {
        if (!VoltageInfo.available()) {
            reply(sender, "BetterQuesting 不可用，电压功能整体关闭");
            reply(sender, "排查：确认装了 BetterQuesting，任务库已加载；本模组在首次用到时才探测");
            return;
        }
        EntityPlayerMP target;
        if (name == null || name.trim().isEmpty()) {
            target = asPlayer(sender);
            if (target == null) {
                reply(sender, "控制台请指定玩家名：/gtchat test voltage <玩家名>");
                return;
            }
        } else {
            target = MinecraftServer.getServer().getConfigurationManager().func_152612_a(name.trim());
            if (target == null) {
                reply(sender, "玩家不在线: " + name.trim());
                return;
            }
        }
        String who = target.getCommandSenderName();
        // 强制重算，绕过缓存，这样即便轮转还没轮到这名玩家也能看到真实结果
        int index = VoltageInfo.refresh(target);
        reply(sender, "=== " + who + " 电压诊断 ===");
        reply(sender, "判定结果: " + VoltageInfo.describeIndex(index));
        reply(sender, "缓存文案: [" + VoltageInfo.label(target.getUniqueID()) + "]");
        reply(sender, "里程碑命中（从高到低，第一条命中的即判定档位）:");
        for (String line : VoltageInfo.describeMilestones(target.getUniqueID())) {
            reply(sender, "  " + line);
        }
    }

    /**
     * {@code /gtchat test neiguard [字节数] [live]}：验证 NEI 分享的体积守卫。
     *
     * <p>造一个与 NEI 真实分享同构的 payload（{@code linkType / item{strId,Count,Damage,tag}}），
     * 其中 {@code tag} 里塞入指定长度的字符串，然后走一遍与注入点相同的判定。
     *
     * <p>带 {@code live} 时再多走一步：经反射真正调用一次 {@code NEIServerUtils.sendChatItemLink}，
     * 用来确认注入确实生效、超限时原方法被取消。<b>只在没有在线玩家时允许</b> ——
     * 这条路径会把数据编码给每个在线连接，有玩家时调用正是本次要避免的事故。
     */
    private void neiGuard(ICommandSender sender, String sizeText, boolean live) {
        int want;
        try {
            want = Integer.parseInt(sizeText.trim());
        } catch (NumberFormatException e) {
            reply(sender, "字节数必须是整数，例如 /gtchat test neiguard 41036");
            return;
        }
        int payloadSize = Math.max(1, Math.min(1 << 20, want));

        net.minecraft.nbt.NBTTagCompound payload = new net.minecraft.nbt.NBTTagCompound();
        payload.setString("linkType", "item");
        net.minecraft.nbt.NBTTagCompound item = new net.minecraft.nbt.NBTTagCompound();
        item.setString("strId", "minecraft:stone");
        item.setInteger("Count", 1);
        item.setInteger("Damage", 0);
        net.minecraft.nbt.NBTTagCompound tag = new net.minecraft.nbt.NBTTagCompound();
        tag.setString("test", repeat('A', payloadSize));
        item.setTag("tag", tag);
        payload.setTag("item", item);

        int limit = Config.neiMaxShareBytes;
        int actual = NeiLink.sizeOf(payload);
        reply(sender, "构造的 payload 为 " + actual + " 字节（NBT 未压缩长度）");
        reply(sender, "分享上限: " + NeiLink.describeLimit());
        if (limit > 0) {
            byte[] accepted = NeiLink.encodeCapped(payload, limit);
            if (accepted == null) {
                reply(sender, "结论：超限，会被拒绝 —— NEI 不会广播，只有分享者收到提示，全服不掉线");
            } else {
                reply(sender, "结论：允许转发，跨服帧约 " + (accepted.length + 64) + " 字节（含帧头）");
            }
        } else {
            reply(sender, "结论：守卫关闭，这次分享会照常广播（不推荐）");
        }
        if (live) liveGuard(sender, payload);
    }

    /**
     * 真实调用一次 NEI 的入口，确认注入拦得住。
     *
     * <p>在线玩家数为 0 才执行：这条路径会逐玩家编码，有任何人在线时调用等同于人为制造事故。
     */
    private void liveGuard(ICommandSender sender, net.minecraft.nbt.NBTTagCompound payload) {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null || server.getCurrentPlayerCount() > 0) {
            reply(sender, "live 验证已跳过：有在线玩家时不允许调用 NEI 的广播入口");
            return;
        }
        if (!NeiLink.available() || !NeiLink.hookApplied()) {
            reply(sender, "live 验证已跳过：NEI 桥不可用或注入未生效");
            return;
        }
        try {
            Class<?> target = Class.forName("codechicken.nei.NEIServerUtils");
            java.lang.reflect.Method m = target.getMethod("sendChatItemLink",
                Class.forName("net.minecraft.entity.player.EntityPlayerMP"),
                net.minecraft.nbt.NBTTagCompound.class);
            // 控制台不是玩家，传 null：守卫命中时只写一条日志，不会给任何人发提示
            m.invoke(null, new Object[] { null, payload });
            reply(sender, "live 调用已返回。请核对日志：超限时应出现「NEI 分享被拒绝」，且没有异常栈");
        } catch (java.lang.reflect.InvocationTargetException e) {
            reply(sender, "live 调用抛出异常（说明原方法被执行了）: " + e.getCause());
        } catch (Throwable t) {
            reply(sender, "live 调用失败: " + t);
        }
    }

    private static String repeat(char c, int n) {
        char[] buf = new char[n];
        java.util.Arrays.fill(buf, c);
        return new String(buf);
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
        ctx.worldId = dev.dsmnh.horizon.chat.chat.WorldNames.describeWorldId(0);
        ctx.worldDim = "0";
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

        IChatComponent rendered = ChatFormat.render(ctx, layout);
        String json = dev.dsmnh.horizon.chat.util.Reflect.toJson(rendered);
        // 序列化一次约 58 µs，n 取到 20 万时会把 tick 线卡住十几秒；序列化子测试单独封顶。
        int serializedCount = Math.min(n, 2000);
        for (int i = 0; i < 200; i++) dev.dsmnh.horizon.chat.util.Reflect.toJson(rendered);
        t0 = System.nanoTime();
        for (int i = 0; i < serializedCount; i++) json = dev.dsmnh.horizon.chat.util.Reflect.toJson(rendered);
        long serialized = System.nanoTime() - t0;

        reply(sender, String.format("渲染 %d 次：已编译布局 %.0f ns/次，每次重编译 %.0f ns/次，无悬停点击 %.0f ns/次", n,
            cached / (double) n, raw / (double) n, plain / (double) n));
        reply(sender, String.format("聊天 JSON：%d 字符，序列化 %.0f ns/次（%d 次）",
            json.length(), serialized / (double) serializedCount, serializedCount));
    }

    private static void broadcastAs(EntityPlayerMP player, String message) {
        Rule rule = ChatFormat.pick(player);
        ChatFormat.Ctx ctx = new ChatFormat.Ctx();
        ctx.player = player.getCommandSenderName();
        ctx.world = ChatFormat.worldName(player);
        ctx.worldId = dev.dsmnh.horizon.chat.chat.WorldNames.ofId(player);
        ctx.worldDim = String.valueOf(player.worldObj.provider.dimensionId);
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
        // 颜色内联后 getUnformattedText 会带 § 控制码，控制台回显看不清，先去掉。
        String text = McText.plain(node.getUnformattedText());
        sb.append('<').append(text).append('>');
        ChatStyle style = node.getChatStyle();
        if (style != null) {
            // 用枚举名而不是 getColor()：EnumChatFormatting.toString() 返回的是 § 控制码，
            // 控制台里会连同 § 一起被渲染成空白，回显就成了「(color=)」——
            // 灰化这类改动恰恰只有颜色能看出来，读不到颜色等于无法验证。
            if (style.getColor() != null) sb.append("(color=").append(style.getColor().name()).append(')');
            if (style.getChatClickEvent() != null) {
                sb.append("(click=").append(style.getChatClickEvent().getAction()).append(':')
                    .append(style.getChatClickEvent().getValue()).append(')');
            }
            // 悬停里是多行文字，逐行摊平后括号显示，便于在控制台核对排版
            if (style.getChatHoverEvent() != null) {
                sb.append("(hover=").append(describe(style.getChatHoverEvent().getValue())).append(')');
            }
        }
        for (Object child : node.getSiblings()) {
            if (child instanceof IChatComponent) describe((IChatComponent) child, sb);
        }
    }

    /**
     * 回显一行。
     *
     * <p>走 {@link McText} 而不是直接塞进 {@link ChatComponentText}：世界名允许带颜色码，
     * 回显「维度 0 已命名为「&c红色」」时服主应当看到红色，而不是字面上的 &amp;c。
     */
    private static void reply(ICommandSender sender, String text) {
        IChatComponent line = McText.of("&7[HorizonChat] &r" + text);
        sender.addChatMessage(line);
    }

    @Override
    public boolean canCommandSenderUseCommand(ICommandSender sender) {
        return sender.canCommandSenderUseCommand(2, "gtchat");
    }

    @Override
    @SuppressWarnings("rawtypes")
    public List addTabCompletionOptions(ICommandSender sender, String[] args) {
        if (args.length == 1) {
            String head = args[0].toLowerCase();
            List<String> out = new ArrayList<String>();
            // 子命令与传送关键字在前，维度名在后：输入前缀匹配时优先给出子命令
            for (String s : SUB) {
                if (s.startsWith(head)) out.add(s);
            }
            for (String name : DimResolver.candidates()) {
                if (name.toLowerCase().startsWith(head) && !out.contains(name)) out.add(name);
            }
            return out;
        }
        if (args.length == 2 && "test".equalsIgnoreCase(args[0])) {
            return Arrays.asList("chat", "json", "bench", "achievement", "relay", "relayjson", "nei", "neiguard", "item", "voltage", "broadcast", "dim", "team", "app");
        }
        if (args.length == 2 && "world".equalsIgnoreCase(args[0])) {
            return Arrays.asList("list", "set", "remove", "here");
        }
        if (args.length == 2 && "home".equalsIgnoreCase(args[0])) {
            return Arrays.asList("list", "set", "remove", "here");
        }
        // /gtchat tpx <维度> 与 /gtchat tpx <玩家> <维度>
        if (args.length == 2 && "tpx".equalsIgnoreCase(args[0])) {
            List<String> out = new ArrayList<String>(onlineNames());
            for (String name : DimResolver.candidates()) {
                if (!out.contains(name)) out.add(name);
            }
            return out;
        }
        if (args.length == 3 && "tpx".equalsIgnoreCase(args[0])) {
            return DimResolver.candidates();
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

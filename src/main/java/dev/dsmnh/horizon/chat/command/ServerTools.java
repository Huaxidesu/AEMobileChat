package dev.dsmnh.horizon.chat.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;

import dev.dsmnh.horizon.chat.HorizonChat;
import dev.dsmnh.horizon.chat.config.Config;

import cpw.mods.fml.common.event.FMLServerStartingEvent;

/** 服务端管理工具：全体踢出、单玩家踢出、当前后端公告，以及 Essentials 兼容让位。 */
public final class ServerTools {

    public enum Tool {
        KICKALL("kickall", "停服全体踢出"),
        KICK("kick", "单玩家踢出"),
        BROADCAST("broadcast", "全服公告");

        public final String id;
        public final String label;
        Tool(String id, String label) { this.id = id; this.label = label; }
    }

    private static final Map<Tool, List<String>> REGISTERED = new LinkedHashMap<Tool, List<String>>();

    private static final Map<Tool, String[]> COMPAT_NAMES = new LinkedHashMap<Tool, String[]>();
    static {
        COMPAT_NAMES.put(Tool.KICKALL, new String[] {
            "essentials:kickall", "kickall", "ekickall", "essentials:ekickall"
        });
        // 裸 kick 是 Minecraft 原版命令，不注册兼容名，避免覆盖原版行为。
        COMPAT_NAMES.put(Tool.KICK, new String[] { "essentials:kick", "ekick" });
        COMPAT_NAMES.put(Tool.BROADCAST, new String[] {
            "essentials:broadcast", "broadcast", "ebc", "bc", "bcast", "ebcast", "ebroadcast", "shout", "eshout",
            "essentials:bc", "essentials:ebc", "essentials:bcast", "essentials:ebcast", "essentials:ebroadcast", "essentials:shout", "essentials:eshout"
        });
    }

    private ServerTools() {}

    public static String nativeName(Tool tool) {
        return "horizonchat:" + tool.id;
    }

    /** 1.11.0 及以前的 Forge 原生限定名，作为长期兼容入口同时注册。 */
    public static String legacyNativeName(Tool tool) {
        return "gtchat:" + tool.id;
    }

    public static boolean featureActive(boolean configuredEnabled, boolean essentialsEnabled) {
        return configuredEnabled && !essentialsEnabled;
    }

    public static boolean configured(Tool tool) {
        if (tool == Tool.KICKALL) return Config.serverToolsKickAllEnabled;
        if (tool == Tool.KICK) return Config.serverToolsKickEnabled;
        return Config.serverToolsBroadcastEnabled;
    }

    public static boolean active(Tool tool) {
        return featureActive(configured(tool), EssentialsCompat.isEnabled());
    }

    /** 服务端启动时由 FMLServerStartingEvent 调用。Essentials 已启用时一个入口也不注册。 */
    public static synchronized void register(FMLServerStartingEvent event) {
        REGISTERED.clear();
        if (EssentialsCompat.isEnabled()) {
            HorizonChat.LOG.info("检测到 Essentials 已启用：HorizonChat 的 kickall/kick/broadcast 全部禁用，命令交给 Essentials。");
            return;
        }
        MinecraftServer server = event.getServer();
        @SuppressWarnings("rawtypes")
        Map commands = server.getCommandManager().getCommands();
        for (Tool tool : Tool.values()) {
            List<String> accepted = new ArrayList<String>();
            if (!configured(tool)) continue;
            List<String> candidates = new ArrayList<String>();
            candidates.add(nativeName(tool));
            candidates.add(legacyNativeName(tool));
            candidates.addAll(Arrays.asList(COMPAT_NAMES.get(tool)));
            for (String name : candidates) {
                if (commands.containsKey(name)) {
                    HorizonChat.LOG.warn("命令名 /" + name + " 已被占用，跳过 HorizonChat 的 " + tool.label + " 兼容入口。");
                    continue;
                }
                try {
                    ServerToolCommand command = new ServerToolCommand(tool, name);
                    event.registerServerCommand(command);
                    commands.put(name, command);
                    accepted.add(name);
                } catch (Throwable t) {
                    HorizonChat.LOG.warn("注册命令 /" + name + " 失败: " + t);
                }
            }
            REGISTERED.put(tool, Collections.unmodifiableList(accepted));
            if (!accepted.isEmpty()) HorizonChat.LOG.info("已注册 " + tool.label + " 命令: " + accepted);
        }
    }

    public static synchronized List<String> registeredNames(Tool tool) {
        List<String> names = REGISTERED.get(tool);
        return names == null ? Collections.<String>emptyList() : names;
    }

    public static String statusLine() {
        boolean essentials = EssentialsCompat.isEnabled();
        StringBuilder sb = new StringBuilder();
        for (Tool tool : Tool.values()) {
            if (sb.length() > 0) sb.append("；");
            sb.append(tool.label).append(": ");
            if (essentials) sb.append("已禁用（检测到 Essentials 已启用）");
            else if (!configured(tool)) sb.append("配置关闭");
            else {
                List<String> names = registeredNames(tool);
                sb.append(names.isEmpty() ? "配置开启但未注册（请查看启动日志）" : "开 " + names);
            }
        }
        return sb.toString();
    }

    static void execute(Tool tool, ICommandSender sender, String[] args) {
        if (!active(tool)) {
            reply(sender, EssentialsCompat.isEnabled() ? "该功能已自动禁用：检测到 Essentials 已启用。" : tool.label + "已在配置中关闭。");
            return;
        }
        if (!canUse(tool, sender)) {
            reply(sender, "只有服务端控制台/RCON 可使用此命令。");
            return;
        }
        if (tool == Tool.KICKALL) kickAll(sender);
        else if (tool == Tool.KICK) kick(sender, args);
        else broadcast(sender, args);
    }

    public static boolean isConsole(ICommandSender sender) {
        if (sender == null || sender instanceof EntityPlayerMP) return false;
        if (sender instanceof MinecraftServer) return true;
        String cls = sender.getClass().getName().toLowerCase(Locale.ROOT);
        if (cls.contains("rcon") || cls.contains("console")) return true;
        String name = sender.getCommandSenderName();
        return "server".equalsIgnoreCase(name) || "console".equalsIgnoreCase(name) || "rcon".equalsIgnoreCase(name)
            || "mcdr".equalsIgnoreCase(name);
    }

    public static boolean isOperator(EntityPlayerMP player) {
        try {
            return MinecraftServer.getServer().getConfigurationManager().func_152596_g(player.getGameProfile());
        } catch (Throwable ignored) {
            return player.canCommandSenderUseCommand(4, "gtchat");
        }
    }

    static boolean canUse(Tool tool, ICommandSender sender) {
        if (!active(tool)) return false;
        if (isConsole(sender)) return true;
        if (tool == Tool.KICKALL) return false;
        return sender instanceof EntityPlayerMP && isOperator((EntityPlayerMP) sender);
    }

    private static List<EntityPlayerMP> onlinePlayers() {
        List<EntityPlayerMP> out = new ArrayList<EntityPlayerMP>();
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return out;
        for (Object o : server.getConfigurationManager().playerEntityList) {
            if (o instanceof EntityPlayerMP) out.add((EntityPlayerMP) o);
        }
        return out;
    }

    private static void kickAll(ICommandSender sender) {
        String reason = ServerToolText.chooseReason(new String[0], 0, Config.serverToolsKickAllDefaultReason);
        Map<String, String> vars = new LinkedHashMap<String, String>();
        vars.put("server", ServerToolText.plainValue(Config.serverDisplay, 64));
        vars.put("reason", reason);
        String rendered = ServerToolText.render(Config.serverToolsKickAllFormat, vars);
        if (rendered.trim().isEmpty()) rendered = "\u00a7c" + "服务器正在停服维护：\u00a7f" + reason;
        List<EntityPlayerMP> players = onlinePlayers();
        boolean reported = false;
        if (Config.serverToolsKickAllNotifyProxy && !players.isEmpty()) {
            reported = MaintenanceReporter.report(players.get(0), reason);
        }
        int count = 0;
        for (EntityPlayerMP p : players) {
            try {
                p.playerNetServerHandler.kickPlayerFromServer(rendered);
                count++;
            } catch (Throwable t) {
                HorizonChat.LOG.warn("踢出玩家 " + p.getCommandSenderName() + " 失败", t);
            }
        }
        String report = Config.serverToolsKickAllNotifyProxy
            ? (players.isEmpty() ? "跳过（无在线玩家作为连接载体）" : (reported ? "已交给代理连接" : "发送失败，仅本地踢出")) : "关闭";
        String line = "已踢出 " + count + " 名玩家；理由：" + ServerToolText.oneLine(reason) + "；代理理由上报：" + report;
        HorizonChat.LOG.info("[ServerTools] " + line);
        reply(sender, line);
    }

    private static void kick(ICommandSender sender, String[] args) {
        if (args.length < 1 || args[0].trim().isEmpty()) {
            reply(sender, "用法：/gtchat:kick <在线玩家> [理由...]");
            return;
        }
        String wanted = args[0].trim();
        EntityPlayerMP target = null;
        for (EntityPlayerMP p : onlinePlayers()) {
            if (p.getCommandSenderName().equalsIgnoreCase(wanted)) { target = p; break; }
        }
        if (target == null) {
            reply(sender, "玩家 " + ServerToolText.oneLine(wanted) + " 不在线。");
            return;
        }
        String reason = ServerToolText.chooseReason(args, 1, Config.serverToolsKickDefaultReason);
        String operator = sender.getCommandSenderName();
        Map<String, String> vars = new LinkedHashMap<String, String>();
        vars.put("player", target.getCommandSenderName());
        vars.put("server", ServerToolText.plainValue(Config.serverDisplay, 64));
        vars.put("reason", reason);
        vars.put("operator", operator);
        String rendered = ServerToolText.render(Config.serverToolsKickFormat, vars);
        if (rendered.trim().isEmpty()) rendered = "\u00a7c你已被服务器踢出：\u00a7f" + reason;
        try {
            target.playerNetServerHandler.kickPlayerFromServer(rendered);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("踢出玩家 " + target.getCommandSenderName() + " 失败", t);
            reply(sender, "踢出 " + target.getCommandSenderName() + " 失败：" + t.getClass().getSimpleName());
            return;
        }
        String line = "已将 " + target.getCommandSenderName() + " 踢出；理由：" + ServerToolText.oneLine(reason);
        HorizonChat.LOG.info("[ServerTools] " + ServerToolText.oneLine(operator) + " " + line);
        reply(sender, line);
        if (Config.serverToolsKickNotifyOps) {
            Map<String, String> noticeVars = new LinkedHashMap<String, String>();
            noticeVars.put("operator", operator);
            noticeVars.put("player", target.getCommandSenderName());
            noticeVars.put("reason", reason);
            noticeVars.put("server", ServerToolText.plainValue(Config.serverDisplay, 64));
            String notice = ServerToolText.render("&e[管理] &f{operator} 将 {player} 踢出：{reason}", noticeVars);
            for (EntityPlayerMP p : onlinePlayers()) {
                if (p == target || p == sender) continue;
                if (isOperator(p)) p.addChatMessage(new ChatComponentText(notice));
            }
        }
    }

    private static void broadcast(ICommandSender sender, String[] args) {
        String message = ServerToolText.plainValue(ServerToolText.joinArgs(args, 0).trim(), ServerToolText.MAX_BROADCAST).trim();
        if (message.isEmpty()) {
            reply(sender, "用法：/gtchat:broadcast <公告正文...>");
            return;
        }
        String operator = sender.getCommandSenderName();
        Map<String, String> vars = new LinkedHashMap<String, String>();
        vars.put("message", message);
        vars.put("sender", operator);
        vars.put("server", ServerToolText.plainValue(Config.serverDisplay, 64));
        String rendered = ServerToolText.render(Config.serverToolsBroadcastFormat, vars);
        if (rendered.trim().isEmpty()) rendered = "\u00a76[全服公告] \u00a7f" + message;
        List<EntityPlayerMP> players = onlinePlayers();
        for (EntityPlayerMP p : players) p.addChatMessage(new ChatComponentText(rendered));
        String line = "已向本服 " + players.size() + " 名在线玩家公告：" + ServerToolText.oneLine(message);
        HorizonChat.LOG.info("[ServerTools] " + ServerToolText.oneLine(operator) + " " + line);
        reply(sender, line);
    }

    private static void reply(ICommandSender sender, String text) {
        if (sender == null) return;
        sender.addChatMessage(new ChatComponentText(ServerToolText.oneLine("[HorizonChat] " + text)));
    }
}

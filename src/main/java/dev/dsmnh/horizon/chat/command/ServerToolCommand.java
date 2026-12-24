package dev.dsmnh.horizon.chat.command;

import java.util.List;

import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandSender;

/** 一个命令名对应一个实例；原生与 Essentials 兼容名都委托给 {@link ServerTools}。 */
public final class ServerToolCommand implements ICommand {

    private final ServerTools.Tool tool;
    private final String name;

    public ServerToolCommand(ServerTools.Tool tool, String name) {
        this.tool = tool;
        this.name = name;
    }

    @Override public String getCommandName() { return name; }

    @Override public String getCommandUsage(ICommandSender sender) {
        if (tool == ServerTools.Tool.KICKALL) return "/" + name + " [理由...]";
        if (tool == ServerTools.Tool.KICK) return "/" + name + " <在线玩家> [理由...]";
        return "/" + name + " <公告正文...>";
    }

    @Override @SuppressWarnings("rawtypes")
    public List getCommandAliases() { return null; }

    @Override public void processCommand(ICommandSender sender, String[] args) { ServerTools.execute(tool, sender, args); }

    @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return ServerTools.canUse(tool, sender); }

    @Override @SuppressWarnings("rawtypes")
    public List addTabCompletionOptions(ICommandSender sender, String[] args) {
        if (tool == ServerTools.Tool.KICK && args != null && args.length == 1) {
            String prefix = args[0] == null ? "" : args[0].toLowerCase();
            java.util.List<String> names = new java.util.ArrayList<String>();
            net.minecraft.server.MinecraftServer server = net.minecraft.server.MinecraftServer.getServer();
            if (server != null) for (Object o : server.getConfigurationManager().playerEntityList) {
                if (o instanceof net.minecraft.entity.player.EntityPlayerMP) {
                    String n = ((net.minecraft.entity.player.EntityPlayerMP) o).getCommandSenderName();
                    if (n.toLowerCase().startsWith(prefix)) names.add(n);
                }
            }
            return names;
        }
        return null;
    }

    @Override public boolean isUsernameIndex(String[] args, int index) { return tool == ServerTools.Tool.KICK && index == 0; }
    @Override public int compareTo(Object o) {
        if (o instanceof ICommand) return getCommandName().compareToIgnoreCase(((ICommand) o).getCommandName());
        return 0;
    }
}

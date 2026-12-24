package dev.dsmnh.horizon.chat.mixins;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.server.MinecraftServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.dsmnh.horizon.chat.chat.MentionCompleter;

/**
 * 1.7.10 客户端的 Tab 补全请求最终由服务端 {@code processTabComplete} 计算并回包。
 * 原版只按用户名匹配最后一个词，{@code @Ste} 不会命中；这里在原版结果之外补充
 * {@code @在线玩家名} 候选，客户端自身会处理公共前缀与多次 Tab 轮换。
 */
@Mixin(NetHandlerPlayServer.class)
public abstract class MixinNetHandlerPlayServer {

    /** 部分 1.7.10 服务端核心在聊天处理入口仍有 100 字符检查；存在时一并放宽到 256。 */
    @ModifyConstant(method = "processChatMessage", constant = @Constant(intValue = 100), require = 0)
    private int gtnchat$allowLongerChat(int originalLimit) {
        return Math.max(originalLimit, 256);
    }

    @Redirect(
        method = "processTabComplete",
        // 其它模组改写调用点或签名变化时只禁用 @ 补全，不能让服务端起不来。
        require = 0,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;getPossibleCompletions(Lnet/minecraft/command/ICommandSender;Ljava/lang/String;)Ljava/util/List;"
        )
    )
    private List<String> gtnchat$completeMentions(MinecraftServer server, ICommandSender sender, String text) {
        List<String> original = server.getPossibleCompletions(sender, text);
        try {
            if (server.getConfigurationManager() == null) return original;
            List<String> names = new ArrayList<String>();
            for (Object entry : server.getConfigurationManager().playerEntityList) {
                if (entry instanceof EntityPlayerMP) names.add(((EntityPlayerMP) entry).getCommandSenderName());
            }
            String self = sender instanceof EntityPlayerMP ? sender.getCommandSenderName() : null;
            List<String> mentions = MentionCompleter.complete(text, names, self);
            if (mentions.isEmpty()) return original;
            List<String> merged = new ArrayList<String>(original.size() + mentions.size());
            merged.addAll(original);
            merged.addAll(mentions);
            return merged;
        } catch (Throwable ignored) {
            return original;
        }
    }
}

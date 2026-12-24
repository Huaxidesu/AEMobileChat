package dev.dsmnh.horizon.chat.mixins;

import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.client.C01PacketChatMessage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 将 1.7.10 服务端的聊天单包上限从 100 字符放宽到 256，与 GTNH 客户端 Hodgepodge
 * {@code longerSentMessages=true} 对齐。仅服务端加载；上限由代理 ChatGuard 与本补丁共同保证。
 */
@Mixin(C01PacketChatMessage.class)
public abstract class MixinC01PacketChatMessage {

    private static final int GTNCHAT_CHAT_LIMIT = 256;

    /** 入站解码原本固定按 100 字符读取；放宽后代理转发的单段 256 字符可进入原版聊天流程。 */
    @Redirect(
        method = "readPacketData",
        require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/network/PacketBuffer;readStringFromBuffer(I)Ljava/lang/String;")
    )
    private String gtnchat$readLongerChat(PacketBuffer buffer, int originalLimit) throws java.io.IOException {
        return buffer.readStringFromBuffer(Math.max(originalLimit, GTNCHAT_CHAT_LIMIT));
    }

    /** 其它服务端代码直接构造本包时也不再按原版 100 字符截断。 */
    @ModifyConstant(method = "<init>", constant = @Constant(intValue = 100), require = 0)
    private int gtnchat$allowLongerChat(int originalLimit) {
        return GTNCHAT_CHAT_LIMIT;
    }
}

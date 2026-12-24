package dev.dsmnh.horizon.chat.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.dsmnh.horizon.chat.chat.ChatJsonCache;
import dev.dsmnh.horizon.chat.config.Config;

import net.minecraft.network.play.server.S02PacketChat;
import net.minecraft.util.IChatComponent;

/**
 * 广播同一条聊天时，原版会为每个接收者重新序列化一次组件。
 *
 * <p>同一条 {@code sendChatMsg} 发出的所有 {@code S02PacketChat} 共享同一个组件树。
 * 首次写出时保留 JSON，同一包再次写出时直接使用。缓存放在包对象上：
 * 每个接收者拿到的是不同实例，但同一实例的组件不会被原地修改。
 */
@Mixin(S02PacketChat.class)
public abstract class MixinS02PacketChat {

    @Unique
    private volatile String gtnchat$jsonCache;

    @Redirect(
        method = "writePacketData",
        // 其它模组改写调用点或签名变化时，宁可这项优化不生效，也不能让服务端起不来。
        require = 0,
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/util/IChatComponent$Serializer;func_150696_a(Lnet/minecraft/util/IChatComponent;)Ljava/lang/String;"
        )
    )
    private String gtnchat$cachedJson(IChatComponent component) {
        if (!Config.chatJsonCache) return IChatComponent.Serializer.func_150696_a(component);
        String json = this.gtnchat$jsonCache;
        if (json != null) {
            ChatJsonCache.recordReused();
            return json;
        }
        json = IChatComponent.Serializer.func_150696_a(component);
        this.gtnchat$jsonCache = json;
        ChatJsonCache.recordGenerated(json);
        return json;
    }
}

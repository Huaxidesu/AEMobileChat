package dev.dsmnh.horizon.chat.mixins;

import codechicken.nei.NEIServerUtils;
import codechicken.nei.recipe.StackInfo;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.dsmnh.horizon.chat.HorizonChat;
import dev.dsmnh.horizon.chat.chat.McText;
import dev.dsmnh.horizon.chat.config.Config;
import dev.dsmnh.horizon.chat.nei.NeiLink;

/**
 * 在 NEI 生成物品链接前取一份物品数据，并拦下会让客户端编码失败的过大分享。
 *
 * <p>NEI 把物品数据推给自己服的客户端后，只在本地缓存里留一个短标识；
 * <p>其它服务器没有这份数据，转发过去的链接点击后会提示找不到。这里取到原始数据，
 * 随聊天一起转给其它服务器，接收端再推给自己服的客户端。
 *
 * <p><b>注入点声明为 {@code cancellable}</b>：NEI 的 {@code sendChatItemLink} 会把同一份
 * NBT 无条件广播给全部在线玩家，而这份数据在 netty 出站编码阶段才会被写进包 ——
 * 编码失败抛出的异常发生在别的线程，逐连接 {@code try/catch} 拦不住，结果是所有连接
 * 一起被强制断开。唯一的拦截点是广播之前，也就是这里。
 *
 * <p>取消之后 NEI 原方法末尾那条「某某分享了某物」的全服提示也会被一并取消，
 * 因此超限时由本模组单独给分享者发一条说明，不再走全服广播。
 *
 * <p>{@code debug: true} 时同时输出 payload 结构和 NEI 自己的解析结果：
 * NEI 的 catch 只回 {@code e.toString()}，玩家聊天里只能看到一行
 * {@code java.lang.NullPointerException}，没有堆栈，定位不了。
 */
@Mixin(value = NEIServerUtils.class, remap = false)
public class MixinNeiServerUtils {

    @Inject(method = "sendChatItemLink", at = @At("HEAD"), remap = false, cancellable = true, require = 1)
    private static void gtnchat$captureItemLink(EntityPlayerMP sender, NBTTagCompound payload, CallbackInfo ci) {
        // payload 为 null 时不介入：NEI 自己会回一句 Invalid bookmark payload
        if (payload == null) return;

        // 先按上限序列化一次，超限直接取消，NEI 的广播不会发生
        int limit = Config.neiMaxShareBytes;
        byte[] bytes = null;
        if (limit > 0) {
            bytes = NeiLink.encodeCapped(payload, limit);
            if (bytes == null) {
                ci.cancel();
                reject(sender, limit);
                return;
            }
        }

        if (Config.debug) diagnose(payload);
        // 守卫关闭时仍要序列化一份用于跨服转发，口径放宽到配置允许的最大值：
        // 「关闭守卫」的语义是不拦截，而不是偷偷把大物件留在本服
        if (bytes == null) bytes = NeiLink.encodeCapped(payload, NeiLink.MAX_SHARE_BYTES_LIMIT);
        NeiLink.onLocalShare(sender, bytes);
    }

    /** 超限时只提示分享者本人，避免把「被拒绝」这件事再广播一遍。 */
    private static void reject(EntityPlayerMP sender, int limit) {
        String name = sender == null ? "?" : sender.getCommandSenderName();
        HorizonChat.LOG.warn("[gtnchat] NEI 分享被拒绝，数据超过上限: player=" + name + " limit=" + limit);
        if (sender == null) return;
        try {
            sender.addChatMessage(McText.of("&7[HorizonChat] &r该物品数据过大（超过 " + limit + " 字节），无法分享。"));
        } catch (Throwable ignored) {}
    }

    private static void diagnose(NBTTagCompound payload) {
        HorizonChat.LOG.info("[NEI] payload keys=" + payload.func_150296_c()
            + " linkType=" + payload.getString("linkType"));
        if (!payload.hasKey("item")) {
            HorizonChat.LOG.warn("[NEI] payload 里没有 item 标签");
            return;
        }
        NBTTagCompound item = payload.getCompoundTag("item");
        HorizonChat.LOG.info("[NEI] item keys=" + item.func_150296_c()
            + " strId=" + item.getString("strId")
            + " Count=" + item.getInteger("Count")
            + " Damage=" + item.getInteger("Damage"));
        try {
            ItemStack stack = StackInfo.loadFromNBT(item);
            HorizonChat.LOG.info("[NEI] StackInfo.loadFromNBT -> " + stack);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("[NEI] StackInfo.loadFromNBT 抛异常", t);
        }
    }
}

package dev.dsmnh.horizon.chat.mixins;

import java.util.List;

import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.util.IChatComponent;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.dsmnh.horizon.chat.client.avatar.AvatarBinding;
import dev.dsmnh.horizon.chat.client.avatar.AvatarChatController;
import dev.dsmnh.horizon.chat.client.avatar.AvatarRenderer;

/** 仅客户端加载：改写玩家聊天显示副本、绑定聊天行并叠加头像。 */
@Mixin(GuiNewChat.class)
public abstract class MixinGuiNewChat {

    @Shadow @Final private List field_146253_i;
    @Shadow private int field_146250_j;

    private final ThreadLocal<Object[]> gtnchat$pending = new ThreadLocal<Object[]>();

    @ModifyVariable(method = "printChatMessage", at = @At("HEAD"), argsOnly = true)
    private IChatComponent gtnchat$rewrite(IChatComponent message) {
        return AvatarChatController.rewriteIncoming(message);
    }

    @Inject(method = "func_146237_a", at = @At("HEAD"))
    private void gtnchat$beforeAdd(IChatComponent component, int id, int updateCounter, boolean displayOnly,
        CallbackInfo ci) {
        AvatarBinding binding = AvatarChatController.bindingForComponent(component);
        Object oldTop = field_146253_i.isEmpty() ? null : field_146253_i.get(0);
        gtnchat$pending.set(new Object[] { binding, Integer.valueOf(field_146253_i.size()), oldTop });
    }

    @Inject(method = "func_146237_a", at = @At("RETURN"))
    private void gtnchat$afterAdd(IChatComponent component, int id, int updateCounter, boolean displayOnly,
        CallbackInfo ci) {
        Object[] state = gtnchat$pending.get();
        gtnchat$pending.remove();
        if (state == null || state[0] == null) return;
        int before = ((Integer) state[1]).intValue();
        int added = field_146253_i.size() - before;
        int newLines = added;
        if (newLines <= 0 && state[2] != null) {
            // 列表已满 100 行时原版先插入新行再移除末尾，总行数不变；按原首行位置计算新增前缀。
            int oldTopIndex = field_146253_i.indexOf(state[2]);
            if (oldTopIndex > 0) newLines = oldTopIndex;
        }
        if (newLines <= 0 || newLines > field_146253_i.size()) return;
        // 原版按从末行到首行的顺序逐行插入到下标 0；由控制器按实际显示行分配头像槽位。
        AvatarChatController.bindLines(field_146253_i, newLines, (AvatarBinding) state[0]);
    }

    /**
     * 聊天界面打开时，原版会在文字绘制完成、绘制滚动条之前额外平移 (-3, 0)。
     * 头像必须和文字共用平移前的矩阵，因此放在该平移调用之前绘制。
     */
    @Inject(method = "drawChat", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glTranslatef(FFF)V",
        ordinal = 1, shift = At.Shift.BEFORE, remap = false))
    private void gtnchat$drawAvatarsOpen(int updateCounter, CallbackInfo ci) {
        gtnchat$drawAvatars(updateCounter, true);
    }

    /** 聊天界面关闭时不会执行滚动条分支的 glTranslatef，因此在共同的 glPopMatrix 前绘制。 */
    @Inject(method = "drawChat", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL11;glPopMatrix()V",
        shift = At.Shift.BEFORE, remap = false))
    private void gtnchat$drawAvatarsClosed(int updateCounter, CallbackInfo ci) {
        if (!(net.minecraft.client.Minecraft.getMinecraft().currentScreen instanceof net.minecraft.client.gui.GuiChat)) {
            gtnchat$drawAvatars(updateCounter, false);
        }
    }

    private void gtnchat$drawAvatars(int updateCounter, boolean chatOpen) {
        net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getMinecraft();
        AvatarRenderer.draw(client, field_146253_i, field_146250_j, updateCounter, func_146232_i(), chatOpen);
    }

    @Inject(method = "drawChat", at = @At("HEAD"))
    private void gtnchat$purgeArtifacts(int updateCounter, CallbackInfo ci) {
        AvatarChatController.purgeArtifactLines(field_146253_i);
    }

    @Inject(method = "clearChatMessages", at = @At("RETURN"))
    private void gtnchat$clear(CallbackInfo ci) {
        AvatarChatController.clearBindings();
    }

    @Shadow public abstract int func_146232_i();
}

package dev.dsmnh.horizon.chat.mixins;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.dsmnh.horizon.chat.client.avatar.AvatarTabRenderer;
import dev.dsmnh.horizon.chat.client.avatar.SkinRuntime;

/**
 * 仅两模组同时加载时启用：保留 NecroTempus 的 Tab 布局、留位与其它界面，
 * 将其头像开关关闭后的槽位强制恢复，并把实际头像绘制重定向到本模组 SkinCache。
 */
@Pseudo
@Mixin(targets = "io.github.cruciblemc.necrotempus.modules.features.playertab.client.render.PlayerTabGui", remap = false)
public abstract class MixinNecroPlayerTabGui {

    @Shadow private boolean drawPlayerHeads;

    @Inject(method = "render", at = @At(value = "INVOKE",
        target = "Lio/github/cruciblemc/necrotempus/modules/features/playertab/client/render/PlayerTabGui;drawPlayerList(ILjava/util/List;)V",
        shift = At.Shift.BEFORE, remap = false))
    private void gtnchat$forceAvatarLayout(int width, CallbackInfo ci) {
        try {
            if (SkinRuntime.tabAvatarsActive()) this.drawPlayerHeads = true;
        } catch (Throwable ignored) {}
    }

    @Redirect(method = "drawTabCells", at = @At(value = "INVOKE",
        target = "Lio/github/cruciblemc/necrotempus/modules/features/playertab/client/render/PlayerTabGui;drawPlayerHead(IILio/github/cruciblemc/necrotempus/api/playertab/TabCell;)I",
        remap = false))
    private int gtnchat$drawTabAvatar(@Coerce Object gui, int x, int y, @Coerce Object cell) {
        return AvatarTabRenderer.drawNecroTabHead(gui, x, y, cell);
    }
}

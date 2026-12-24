package dev.dsmnh.horizon.chat.client.avatar;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.util.ResourceLocation;

import org.lwjgl.opengl.GL11;

/** 在聊天文字绘制完成后，把头像叠加到客户端预留的占位区。 */
public final class AvatarRenderer {

    private AvatarRenderer() {}

    public static void draw(Minecraft mc, List<?> lines, int scroll, int updateCounter, int visibleCount,
        boolean chatOpen) {
        if (mc == null || lines == null || !SkinRuntime.chatAvatarsActive()) return;
        if (mc.gameSettings == null || mc.gameSettings.chatVisibility == null) return;
        int max = Math.min(visibleCount, lines.size());
        float opacity = mc.gameSettings.chatOpacity * 0.9F + 0.1F;
        for (int i = 0; i < max; i++) {
            int index = i + scroll;
            if (index < 0 || index >= lines.size()) continue;
            Object value = lines.get(index);
            if (!(value instanceof ChatLine)) continue;
            ChatLine line = (ChatLine) value;
            AvatarChatController.LineDecoration decoration = AvatarChatController.getDecoration(line);
            if (decoration == null) continue;
            int updated = updateCounter - line.getUpdatedCounter();
            if (updated >= 200 && !chatOpen) continue;
            double fade = (double) updated / 200.0D;
            fade = 1.0D - fade;
            fade *= 10.0D;
            if (fade < 0.0D) fade = 0.0D;
            if (fade > 1.0D) fade = 1.0D;
            fade *= fade;
            int alpha = (int) (255.0D * fade);
            if (chatOpen) alpha = 255;
            alpha = (int) ((float) alpha * opacity);
            if (alpha <= 3) continue;
            int y = -i * 9 - 8;
            for (AvatarChatController.PositionedSlot positioned : decoration.positions) {
                ResourceLocation location = AvatarTextureCache.get(positioned.slot.textureHash());
                if (location == null) location = AvatarTextureCache.defaultTexture();
                if (location == null) continue;
                drawFace(mc, location, positioned.x, y, alpha);
            }
        }
    }

    /** 直接用 0..1 纹理坐标绘制 8×8 动态头像，不能用按 256 图集换算的 Gui.drawTexturedModalRect。 */
    public static void drawFace(Minecraft mc, ResourceLocation location, int x, int y, int alpha) {
        if (mc == null || location == null) return;
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        try {
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glColor4f(1.0F, 1.0F, 1.0F, alpha / 255.0F);
            mc.getTextureManager().bindTexture(location);
            // 使用原版 Tessellator 提交绘制，兼容 Angelica 的批量字体与渲染管线；
            // 纹理坐标直接取 0..1，避免 Gui.drawTexturedModalRect 的 256 图集换算。
            Tessellator tessellator = Tessellator.instance;
            tessellator.startDrawingQuads();
            tessellator.addVertexWithUV((double) (x), (double) (y + 8), 0.0D, 0.0D, 1.0D);
            tessellator.addVertexWithUV((double) (x + 8), (double) (y + 8), 0.0D, 1.0D, 1.0D);
            tessellator.addVertexWithUV((double) (x + 8), (double) y, 0.0D, 1.0D, 0.0D);
            tessellator.addVertexWithUV((double) (x), (double) y, 0.0D, 0.0D, 0.0D);
            tessellator.draw();
        } catch (Throwable ignored) {
        } finally {
            GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
            GL11.glPopAttrib();
        }
    }
}

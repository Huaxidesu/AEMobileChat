package dev.dsmnh.horizon.chat.client.avatar;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;

import dev.dsmnh.horizon.chat.skin.api.SkinIdentity;
import com.mojang.authlib.GameProfile;

/** Tab 玩家列表的本地头像绘制；由 NecroTempus PlayerTabGui 重定向到 SkinCache 槽位。 */
public final class AvatarTabRenderer {

    private static final String TAB_CELL_CLASS =
        "io.github.cruciblemc.necrotempus.api.playertab.TabCell";
    private static final Map<String, AvatarBinding.Slot> SLOTS =
        new ConcurrentHashMap<String, AvatarBinding.Slot>();
    private static volatile Method originalDrawHead;
    private static volatile boolean originalResolved;

    private AvatarTabRenderer() {}

    public static boolean active() {
        return SkinRuntime.tabAvatarsActive();
    }

    public static void clearCache() {
        SLOTS.clear();
    }

    /** 参数与 NecroTempus PlayerTabGui.drawPlayerHead(int,int,TabCell) 对应。 */
    public static int drawNecroTabHead(Object gui, int x, int y, Object cell) {
        if (!active()) return drawOriginal(gui, x, y, cell);
        try {
            SkinIdentity identity = identityOf(cell);
            if (identity == null) return x + 9;
            String key = identity.cacheKey();
            AvatarBinding.Slot slot = SLOTS.get(key);
            if (slot == null) {
                AvatarBinding.Slot created = new AvatarBinding.Slot(identity, "");
                AvatarBinding.Slot existing = SLOTS.putIfAbsent(key, created);
                slot = existing == null ? created : existing;
            }
            AvatarChatController.startResolution(slot);
            ResourceLocation location = AvatarTextureCache.get(slot.textureHash());
            if (location == null) location = AvatarTextureCache.defaultTexture();
            AvatarRenderer.drawFace(Minecraft.getMinecraft(), location, x, y, 255);
            return x + 9;
        } catch (Throwable ignored) {
            return x + 9;
        }
    }

    private static SkinIdentity identityOf(Object cell) {
        if (cell == null) return null;
        UUID uuid = null;
        String name = null;
        try {
            Object profile = cell.getClass().getMethod("getSkullProfile").invoke(cell);
            if (profile instanceof GameProfile) {
                GameProfile gameProfile = (GameProfile) profile;
                uuid = gameProfile.getId();
                name = gameProfile.getName();
            }
        } catch (Throwable ignored) {}
        if (name == null || name.isEmpty()) {
            try {
                Object value = cell.getClass().getMethod("getLinkedUserName").invoke(cell);
                if (value instanceof String) name = (String) value;
            } catch (Throwable ignored) {}
        }
        if ((name == null || name.isEmpty()) && uuid == null) return null;
        return SkinIdentity.of(uuid, name);
    }

    /** 关闭接管时调用 NecroTempus 原始私有无头渲染方法。 */
    private static int drawOriginal(Object gui, int x, int y, Object cell) {
        try {
            Method method = originalMethod();
            if (method == null) return x + 9;
            Object value = method.invoke(gui, Integer.valueOf(x), Integer.valueOf(y), cell);
            return value instanceof Integer ? ((Integer) value).intValue() : x + 9;
        } catch (Throwable ignored) {
            return x + 9;
        }
    }

    private static Method originalMethod() {
        if (!originalResolved) {
            synchronized (AvatarTabRenderer.class) {
                if (!originalResolved) {
                    try {
                        Class<?> baseline = Class.forName(
                            "io.github.cruciblemc.necrotempus.modules.features.playertab.client.render.PlayerTabGui",
                            false, AvatarTabRenderer.class.getClassLoader());
                        Class<?> cellClass = Class.forName(TAB_CELL_CLASS, false,
                            AvatarTabRenderer.class.getClassLoader());
                        Method method = baseline.getDeclaredMethod("drawPlayerHead",
                            int.class, int.class, cellClass);
                        method.setAccessible(true);
                        originalDrawHead = method;
                    } catch (Throwable ignored) {}
                    originalResolved = true;
                }
            }
        }
        return originalDrawHead;
    }
}

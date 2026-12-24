package dev.dsmnh.horizon.chat.client.avatar;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import javax.imageio.ImageIO;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;

import dev.dsmnh.horizon.chat.skin.api.SkinApi;
import dev.dsmnh.horizon.chat.skin.internal.SkinCacheStore;

/** 客户端头像纹理缓存：工作线程读取并裁剪 PNG，主线程上传 GL 纹理。 */
public final class AvatarTextureCache {

    private static final Map<String, ResourceLocation> READY = new ConcurrentHashMap<String, ResourceLocation>();
    private static final Map<String, Boolean> REQUESTED = new ConcurrentHashMap<String, Boolean>();
    private static volatile ResourceLocation defaultLocation;
    private static volatile ExecutorService worker;

    private AvatarTextureCache() {}

    private static synchronized ExecutorService worker() {
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable, "SkinCache-AvatarDecode");
                    thread.setDaemon(true);
                    return thread;
                }
            });
        }
        return worker;
    }

    public static void request(final String hash) {
        if (hash == null || READY.containsKey(hash)) return;
        if (REQUESTED.putIfAbsent(hash, Boolean.TRUE) != null) return;
        try {
            worker().execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        byte[] bytes = SkinApi.provider().readTexture(hash);
                        final BufferedImage face = faceFromPng(bytes);
                        if (face == null) {
                            REQUESTED.remove(hash);
                            return;
                        }
                        Minecraft.getMinecraft().func_152344_a(new Runnable() {
                            @Override
                            public void run() {
                                upload(hash, face);
                            }
                        });
                    } catch (Throwable ignored) {
                        REQUESTED.remove(hash);
                    }
                }
            });
        } catch (Throwable ignored) {
            REQUESTED.remove(hash);
        }
    }

    private static void upload(String hash, BufferedImage face) {
        try {
            if (READY.containsKey(hash)) return;
            DynamicTexture texture = new DynamicTexture(face);
            ResourceLocation location = Minecraft.getMinecraft().getTextureManager()
                .getDynamicTextureLocation("gtnchat_avatar_" + hash, texture);
            READY.put(hash, location);
        } catch (Throwable ignored) {
        } finally {
            REQUESTED.remove(hash);
        }
    }

    static BufferedImage faceFromPng(byte[] bytes) {
        if (!SkinCacheStore.validPng(bytes)) return null;
        try {
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
            if (source == null) return null;
            int width = source.getWidth();
            int height = source.getHeight();
            if (width < 64 || width % 64 != 0 || (height != width && height != width / 2)) return null;
            int scale = width / 64;
            boolean modern = height == width;
            BufferedImage face = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int base = averageRegion(source, (8 + x) * scale, (8 + y) * scale, scale);
                    if (modern) {
                        int hat = averageRegion(source, (40 + x) * scale, (8 + y) * scale, scale);
                        int hatAlpha = hat >>> 24;
                        if (hatAlpha > 0) base = blend(base, hat, hatAlpha);
                    }
                    face.setRGB(x, y, base | 0xff000000);
                }
            }
            return face;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 将高清皮肤的一个逻辑像素区域按 alpha 加权平均为 8×8 头像像素。 */
    private static int averageRegion(BufferedImage image, int left, int top, int span) {
        if (span == 1) return image.getRGB(left, top);
        long alphaSum = 0L, red = 0L, green = 0L, blue = 0L;
        for (int y = top; y < top + span; y++) {
            for (int x = left; x < left + span; x++) {
                int argb = image.getRGB(x, y);
                int a = argb >>> 24;
                alphaSum += a;
                red += (long) ((argb >> 16) & 0xff) * a;
                green += (long) ((argb >> 8) & 0xff) * a;
                blue += (long) (argb & 0xff) * a;
            }
        }
        if (alphaSum == 0L) return 0;
        long area = (long) span * span;
        int a = (int) (alphaSum / area);
        int r = (int) (red / alphaSum);
        int g = (int) (green / alphaSum);
        int b = (int) (blue / alphaSum);
        return a << 24 | r << 16 | g << 8 | b;
    }

    private static int blend(int base, int over, int overAlpha) {
        int inv = 255 - overAlpha;
        int r = (((over >> 16) & 0xff) * overAlpha + ((base >> 16) & 0xff) * inv) / 255;
        int g = (((over >> 8) & 0xff) * overAlpha + ((base >> 8) & 0xff) * inv) / 255;
        int b = ((over & 0xff) * overAlpha + (base & 0xff) * inv) / 255;
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    public static ResourceLocation get(String hash) {
        return hash == null ? null : READY.get(hash);
    }

    /** 返回内置默认头像纹理；只在客户端主线程调用。 */
    public static ResourceLocation defaultTexture() {
        ResourceLocation existing = defaultLocation;
        if (existing != null) return existing;
        try {
            BufferedImage face = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int color = 0xff8b8b8b;
                    if (y < 2) color = 0xff4b4b4b;
                    else if (y > 4 && x >= 2 && x <= 5) color = 0xffb8a88f;
                    face.setRGB(x, y, color);
                }
            }
            DynamicTexture texture = new DynamicTexture(face);
            ResourceLocation location = Minecraft.getMinecraft().getTextureManager()
                .getDynamicTextureLocation("gtnchat_avatar_default", texture);
            defaultLocation = location;
            return location;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 释放所有动态纹理；只在客户端主线程调用。 */
    public static void releaseAll() {
        TextureManager manager = Minecraft.getMinecraft().getTextureManager();
        for (ResourceLocation location : new ArrayList<ResourceLocation>(READY.values())) {
            try {
                manager.deleteTexture(location);
            } catch (Throwable ignored) {}
        }
        READY.clear();
        REQUESTED.clear();
        ResourceLocation fallback = defaultLocation;
        if (fallback != null) {
            try {
                manager.deleteTexture(fallback);
            } catch (Throwable ignored) {}
        }
        defaultLocation = null;
    }
}

package com.huaxidesu.gtnchat.client.avatar;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 与 NecroTempus 的头像接管适配。
 *
 * <p>只通过反射临时切换其公开静态开关，不修改配置文件，也不改变非头像功能。
 * 接管时同时关闭聊天头像（ChatHeadsEnabled）与 Tab 玩家列表头像（drawPlayersHeads），
 * 对应绘制由本模组本地 SkinCache 完成；关闭接管时原样恢复。
 */
public final class NecroTempusCompat {

    private static final Logger LOG = LogManager.getLogger("AEMobileChat");
    private static final String CONFIG_CLASS = "io.github.cruciblemc.necrotempus.NecroTempusConfig";
    private static boolean resolved;
    private static boolean present;
    private static Field chatHeadsField;
    private static Field tabHeadsField;
    private static Field modernFontsField;
    private static Field glyphsField;
    private static boolean chatFieldAvailable;
    private static boolean tabFieldAvailable;
    private static boolean modernFontsAvailable;
    private static boolean glyphsAvailable;
    private static boolean savedChat;
    private static boolean wroteChat;
    private static boolean originalChat;
    private static boolean savedTab;
    private static boolean wroteTab;
    private static boolean originalTab;
    private static boolean savedModern;
    private static boolean wroteModern;
    private static boolean originalModern;
    private static boolean savedGlyphs;
    private static boolean wroteGlyphs;
    private static boolean originalGlyphs;
    private static boolean loggedChat;
    private static boolean loggedTab;

    private NecroTempusCompat() {}

    public static synchronized void init() {
        if (resolved) return;
        resolved = true;
        try {
            Class<?> type = Class.forName(CONFIG_CLASS, false, NecroTempusCompat.class.getClassLoader());
            present = true;
            chatHeadsField = resolveBoolean(type, "ChatHeadsEnabled");
            chatFieldAvailable = chatHeadsField != null;
            tabHeadsField = resolveBoolean(type, "drawPlayersHeads");
            tabFieldAvailable = tabHeadsField != null;
            modernFontsField = resolveBoolean(type, "modernFonts");
            modernFontsAvailable = modernFontsField != null;
            glyphsField = resolveBoolean(type, "glyphs");
            glyphsAvailable = glyphsField != null;
            if (!chatFieldAvailable) {
                LOG.warn("[SkinCache] NecroTempus ChatHeadsEnabled 字段不可写，将在其启用时让出聊天头像绘制");
            }
            if (!tabFieldAvailable) {
                LOG.warn("[SkinCache] NecroTempus drawPlayersHeads 字段不可写，将在其启用时让出 Tab 头像绘制");
            }
        } catch (ClassNotFoundException e) {
            present = false;
        } catch (Throwable t) {
            present = true;
            LOG.warn("[SkinCache] 读取 NecroTempus 头像开关失败，将在其启用时让出头像绘制", t);
        }
    }

    private static Field resolveBoolean(Class<?> type, String name) {
        try {
            Field field = type.getField(name);
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == boolean.class
                && !Modifier.isFinal(field.getModifiers())) {
                field.setAccessible(true);
                return field;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** 聊天头像（发送者与正文提及）是否由本模组接管并绘制。 */
    public static synchronized boolean oursShouldDraw() {
        if (!SkinRuntime.chatAvatarsEnabled()) return false;
        if (!SkinRuntime.overrideNecroTempus()) {
            return !readEnabled(chatHeadsField, chatFieldAvailable);
        }
        if (!present) return true;
        if (!chatFieldAvailable) return false;
        applyOverride();
        return chatFieldAvailable && chatHeadsField != null;
    }

    /** Tab 玩家列表头像是否由本模组接管（NecroTempus 的 PlayerTabGui 仍保留其余界面）。 */
    public static synchronized boolean tabOursShouldDraw() {
        if (!SkinRuntime.chatAvatarsEnabled()) return false;
        if (!present) return false;
        if (!SkinRuntime.overrideNecroTempus()) {
            return tabFieldAvailable && !readEnabled(tabHeadsField, tabFieldAvailable);
        }
        if (!tabFieldAvailable) return false;
        applyOverride();
        return tabFieldAvailable && tabHeadsField != null;
    }

    public static synchronized void tick() {
        if (!resolved) init();
        if (!present) return;
        if (SkinRuntime.chatAvatarsEnabled() && SkinRuntime.overrideNecroTempus()) {
            applyOverride();
        } else {
            restore();
        }
    }

    private static void applyOverride() {
        applyOne(chatHeadsField, chatFieldAvailable, true);
        applyOne(tabHeadsField, tabFieldAvailable, false);
        applyExtra(modernFontsField, modernFontsAvailable, true);
        applyExtra(glyphsField, glyphsAvailable, false);
    }

    /** NecroTempus 的字形/字体改写与 Angelica 批量字体同时启用时会残留 (数字) 伪字形；接管头像时一并暂停。 */
    private static void applyExtra(Field field, boolean available, boolean modern) {
        if (!available || field == null) return;
        try {
            boolean current = field.getBoolean(null);
            if (modern) {
                if (!savedModern) { originalModern = current; savedModern = true; }
                if (current) { field.setBoolean(null, false); wroteModern = true; }
            } else {
                if (!savedGlyphs) { originalGlyphs = current; savedGlyphs = true; }
                if (current) { field.setBoolean(null, false); wroteGlyphs = true; }
            }
        } catch (Throwable t) {
            if (modern) modernFontsAvailable = false; else glyphsAvailable = false;
        }
    }

    private static void applyOne(Field field, boolean available, boolean chat) {
        if (!available || field == null) return;
        try {
            boolean current = field.getBoolean(null);
            if (chat) {
                if (!loggedChat) {
                    loggedChat = true;
                    LOG.info("[SkinCache] 接管 NecroTempus 聊天头像：原开关=" + current + "，写入关闭="
                        + (current ? false : current));
                }
                if (!savedChat) {
                    originalChat = current;
                    savedChat = true;
                }
                if (current) {
                    field.setBoolean(null, false);
                    wroteChat = true;
                }
            } else {
                if (!loggedTab) {
                    loggedTab = true;
                    LOG.info("[SkinCache] 接管 NecroTempus Tab 头像：原开关=" + current);
                }
                if (!savedTab) {
                    originalTab = current;
                    savedTab = true;
                }
                if (current) {
                    field.setBoolean(null, false);
                    wroteTab = true;
                }
            }
        } catch (Throwable t) {
            if (chat) {
                chatFieldAvailable = false;
                LOG.warn("[SkinCache] 无法关闭 NecroTempus 聊天头像，本模组让出聊天头像绘制", t);
            } else {
                tabFieldAvailable = false;
                LOG.warn("[SkinCache] 无法关闭 NecroTempus Tab 头像，本模组让出 Tab 头像绘制", t);
            }
        }
    }

    private static void restore() {
        restoreOne(chatHeadsField, chatFieldAvailable, true);
        restoreOne(tabHeadsField, tabFieldAvailable, false);
        restoreExtra(modernFontsField, modernFontsAvailable, true);
        restoreExtra(glyphsField, glyphsAvailable, false);
    }

    private static void restoreExtra(Field field, boolean available, boolean modern) {
        if (!available || field == null) return;
        try {
            if (modern) {
                if (savedModern) {
                    if (wroteModern && !field.getBoolean(null)) field.setBoolean(null, originalModern);
                    wroteModern = false; savedModern = false;
                }
            } else {
                if (savedGlyphs) {
                    if (wroteGlyphs && !field.getBoolean(null)) field.setBoolean(null, originalGlyphs);
                    wroteGlyphs = false; savedGlyphs = false;
                }
            }
        } catch (Throwable t) {
            if (modern) modernFontsAvailable = false; else glyphsAvailable = false;
        }
    }

    private static void restoreOne(Field field, boolean available, boolean chat) {
        if (!available || field == null) return;
        if (chat) {
            if (!savedChat) return;
            try {
                boolean current = field.getBoolean(null);
                if (wroteChat && !current) field.setBoolean(null, originalChat);
                wroteChat = false;
                savedChat = false;
            } catch (Throwable t) {
                chatFieldAvailable = false;
            }
        } else {
            if (!savedTab) return;
            try {
                boolean current = field.getBoolean(null);
                if (wroteTab && !current) field.setBoolean(null, originalTab);
                wroteTab = false;
                savedTab = false;
            } catch (Throwable t) {
                tabFieldAvailable = false;
            }
        }
    }

    private static boolean readEnabled(Field field, boolean available) {
        if (!present || !available || field == null) return false;
        try {
            return field.getBoolean(null);
        } catch (Throwable t) {
            return false;
        }
    }
}

package com.dsmnh.mobile.chat.config;

/** relay.channel 旧值迁移的纯文本处理，供配置加载与 mock 联调共用。 */
public final class ChannelMigration {
    public static final String LEGACY = "gtnchat";
    public static final String CURRENT = "dsmnhchat";

    private ChannelMigration() {
    }

    public static boolean isLegacy(String channel) {
        return LEGACY.equalsIgnoreCase(channel);
    }

    /** 只替换值为 gtnchat 的 channel 行，保留缩进、注释与其余内容。 */
    public static String migrate(String text) {
        return text == null ? "" : text.replaceAll("(?m)^(\\s*channel:\\s*)gtnchat\\s*$", "$1dsmnhchat");
    }
}

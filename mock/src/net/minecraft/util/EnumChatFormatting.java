package net.minecraft.util;

/**
 * 仅 mock 用的签名桩：真实 Minecraft 的同名枚举不在 mock 类路径上。
 * {@code toString()} 与 1.7.10 一致返回「颜色符 + 码字」，{@link com.dsmnh.mobile.chat.chat.McText}
 * 的静态表按这个形态解析。
 */
public enum EnumChatFormatting {
    BLACK('0'), DARK_BLUE('1'), DARK_GREEN('2'), DARK_AQUA('3'),
    DARK_RED('4'), DARK_PURPLE('5'), GOLD('6'), GRAY('7'),
    DARK_GRAY('8'), BLUE('9'), GREEN('a'), AQUA('b'),
    RED('c'), LIGHT_PURPLE('d'), YELLOW('e'), WHITE('f'),
    OBFUSCATED('k'), BOLD('l'), STRIKETHROUGH('m'), UNDERLINE('n'),
    ITALIC('o'), RESET('r');

    private final char code;

    EnumChatFormatting(char code) {
        this.code = code;
    }

    @Override
    public String toString() {
        return "\u00a7" + code;
    }
}

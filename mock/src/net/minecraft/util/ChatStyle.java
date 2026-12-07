package net.minecraft.util;

/** 仅 mock 用的签名桩：只保留 {@link com.dsmnh.mobile.chat.chat.McText} 用到的那组读写方法。 */
public class ChatStyle {

    private EnumChatFormatting color;
    private Boolean bold;
    private Boolean italic;
    private Boolean underlined;
    private Boolean strikethrough;
    private Boolean obfuscated;

    public EnumChatFormatting getColor() { return color; }

    public void setColor(EnumChatFormatting color) { this.color = color; }

    public Boolean getBold() { return bold; }

    public void setBold(Boolean bold) { this.bold = bold; }

    public Boolean getItalic() { return italic; }

    public void setItalic(Boolean italic) { this.italic = italic; }

    public Boolean getUnderlined() { return underlined; }

    public void setUnderlined(Boolean underlined) { this.underlined = underlined; }

    public Boolean getStrikethrough() { return strikethrough; }

    public void setStrikethrough(Boolean strikethrough) { this.strikethrough = strikethrough; }

    public Boolean getObfuscated() { return obfuscated; }

    public void setObfuscated(Boolean obfuscated) { this.obfuscated = obfuscated; }
}

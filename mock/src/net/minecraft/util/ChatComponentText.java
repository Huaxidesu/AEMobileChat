package net.minecraft.util;

import java.util.ArrayList;
import java.util.List;

/** 仅 mock 用的签名桩。 */
public class ChatComponentText implements IChatComponent {

    private final String text;
    private final List<IChatComponent> siblings = new ArrayList<IChatComponent>();
    private ChatStyle style = new ChatStyle();

    public ChatComponentText(String text) {
        this.text = text == null ? "" : text;
    }

    @Override
    public void appendSibling(IChatComponent sibling) {
        if (sibling != null) siblings.add(sibling);
    }

    @Override
    public List<IChatComponent> getSiblings() {
        return siblings;
    }

    @Override
    public void setChatStyle(ChatStyle style) {
        this.style = style == null ? new ChatStyle() : style;
    }

    @Override
    public ChatStyle getChatStyle() {
        return style;
    }

    @Override
    public String toString() {
        return text;
    }
}

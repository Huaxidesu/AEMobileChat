package net.minecraft.util;

import java.util.List;

/** 仅 mock 用的签名桩。 */
public interface IChatComponent {

    void appendSibling(IChatComponent sibling);

    List<IChatComponent> getSiblings();

    void setChatStyle(ChatStyle style);

    ChatStyle getChatStyle();
}

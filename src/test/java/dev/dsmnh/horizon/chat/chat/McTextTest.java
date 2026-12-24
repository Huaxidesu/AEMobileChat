package dev.dsmnh.horizon.chat.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import net.minecraft.event.HoverEvent;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;

import org.junit.Test;

/** 验证内联颜色码改造后的文本、JSON 与灰化行为。 */
public class McTextTest {

    private static String json(IChatComponent component) {
        return IChatComponent.Serializer.func_150696_a(component);
    }

    @SuppressWarnings("unchecked")
    private static List<IChatComponent> children(IChatComponent component) {
        return (List<IChatComponent>) component.getSiblings();
    }

    @Test
    public void plainColorsBecomeOneInlineTextNode() {
        IChatComponent root = ChatFormat.renderPlain("&eHello &bWorld");

        assertEquals(1, children(root).size());
        IChatComponent child = children(root).get(0);
        assertNull(child.getChatStyle().getColor());
        assertTrue(json(root).contains("§eHello §bWorld"));
        assertEquals("Hello World", McText.plain(root.getUnformattedText()));
    }

    @Test
    public void grayOutRewritesBodyColorsButKeepsHoverColors() {
        IChatComponent root = new ChatComponentText("");
        IChatComponent body = ChatFormat.renderPlain("&eYellow &bCyan &rReset");
        root.appendSibling(body);

        IChatComponent hovered = new ChatComponentText("");
        hovered.appendSibling(ChatFormat.renderPlain("&aHover me"));
        ChatStyle hoverStyle = new ChatStyle().setChatHoverEvent(
            new HoverEvent(HoverEvent.Action.SHOW_TEXT, ChatFormat.renderPlain("&eHV &bTip")));
        hovered.setChatStyle(hoverStyle);
        root.appendSibling(hovered);

        IChatComponent gray = ChatFormat.grayOut(root, EnumChatFormatting.DARK_GRAY);
        String grayJson = json(gray);

        assertTrue(json(root).contains("§eYellow"));
        assertTrue(grayJson.contains("§8Yellow"));
        assertTrue(grayJson.contains("§8Cyan"));
        assertTrue(grayJson.contains("§r§8Reset"));
        assertTrue(grayJson.contains("§eHV"));
        assertTrue(grayJson.contains("§bTip"));
        assertTrue(grayJson.contains("§8Hover me"));
        assertFalse(grayJson.contains("§eYellow"));
    }

    @Test
    public void grayOutPreservesVisibleText() {
        IChatComponent root = ChatFormat.renderPlain("&eHello &lworld &rAgain");
        IChatComponent gray = ChatFormat.grayOut(root);
        assertNotNull(gray);
        assertEquals(McText.plain(root.getUnformattedText()), McText.plain(gray.getUnformattedText()));
        assertEquals("Hello world Again", McText.plain(gray.getUnformattedText()));
    }

    @Test
    public void nonColorFormattingStaysInChatStyleForExistingComponentReaders() {
        IChatComponent root = ChatFormat.renderPlain("&eYellow &lBold &rReset");
        String json = json(root);
        assertTrue(json.contains("\"bold\":true"));
        assertFalse(json.contains("§lBold"));
        assertEquals("Yellow Bold Reset", McText.plain(root.getUnformattedText()));
        String grayJson = json(ChatFormat.grayOut(root));
        assertTrue(grayJson.contains("\"bold\":true"));
        assertTrue(grayJson.contains("\"color\":\"gray\""));
    }
}

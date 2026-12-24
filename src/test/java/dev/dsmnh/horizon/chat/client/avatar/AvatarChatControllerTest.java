package dev.dsmnh.horizon.chat.client.avatar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;

import org.junit.Test;

import dev.dsmnh.horizon.chat.chat.ChatFormat;

public class AvatarChatControllerTest {

    private static IChatComponent senderNode(String display, ClickEvent.Action action, String value) {
        IChatComponent sender = new ChatComponentText("");
        sender.setChatStyle(new ChatStyle().setChatClickEvent(new ClickEvent(action, value)));
        sender.appendSibling(new ChatComponentText(display));
        return sender;
    }

    private static IChatComponent playerChat(ClickEvent.Action action, String value, String displayedName) {
        IChatComponent root = new ChatComponentText("");
        root.appendSibling(new ChatComponentText("[世界岛][猪世界]"));
        root.appendSibling(senderNode(displayedName, action, value));
        root.appendSibling(new ChatComponentText(": "));
        root.appendSibling(new ChatComponentText("1"));
        return root;
    }

    @Test
    public void detectsNewServerRunAtClick() {
        IChatComponent line = playerChat(ClickEvent.Action.RUN_COMMAND, "@Huaxidesu", " Huaxidesu");
        assertEquals("Huaxidesu", AvatarChatController.senderNameOf(line));
    }

    @Test
    public void detectsLegacyServerMsgSuggestClick() {
        IChatComponent line = playerChat(ClickEvent.Action.SUGGEST_COMMAND, "/msg Huaxidesu ", " Huaxidesu");
        assertEquals("Huaxidesu", AvatarChatController.senderNameOf(line));
    }

    @Test
    public void detectsLegacyTellSuggestClick() {
        IChatComponent line = playerChat(ClickEvent.Action.SUGGEST_COMMAND, "/tell ttest", " ttest");
        assertEquals("ttest", AvatarChatController.senderNameOf(line));
    }

    @Test
    public void ignoresDeathMessageWithMsgClickButNoChatColon() {
        IChatComponent root = new ChatComponentText("");
        root.appendSibling(senderNode("Huaxidesu", ClickEvent.Action.SUGGEST_COMMAND, "/msg Huaxidesu "));
        root.appendSibling(new ChatComponentText(" 被 悍勇无畏的 堕落骑士 杀死了"));
        assertNull(AvatarChatController.senderNameOf(root));
    }

    @Test
    public void ignoresUnrelatedRunCommandAndOtherSuggestCommands() {
        IChatComponent otherCommand = playerChat(ClickEvent.Action.RUN_COMMAND, "/nei_bookmark @Huaxidesu", " Huaxidesu");
        assertNull(AvatarChatController.senderNameOf(otherCommand));
        IChatComponent otherSuggest = playerChat(ClickEvent.Action.SUGGEST_COMMAND, "/tp Huaxidesu 0 64 0", " Huaxidesu");
        assertNull(AvatarChatController.senderNameOf(otherSuggest));
    }

    @Test
    public void rejectsInvalidPlayerNames() {
        IChatComponent invalid = playerChat(ClickEvent.Action.RUN_COMMAND, "@not a player", " Huaxidesu");
        assertNull(AvatarChatController.senderNameOf(invalid));
    }

    @Test
    public void detectsCrossServerGraySenderWithoutClickEvent() {
        IChatComponent root = new ChatComponentText("");
        root.appendSibling(ChatFormat.renderPlain("&e[诺文斯克]"));
        root.appendSibling(ChatFormat.renderPlain("&b[诺文斯克之狼]"));
        IChatComponent playerBox = new ChatComponentText("");
        playerBox.setChatStyle(new ChatStyle().setChatHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
            new ChatComponentText("玩家名称: XingKKKKK"))));
        playerBox.appendSibling(new ChatComponentText("&b    XingKKKKK"));
        root.appendSibling(playerBox);
        root.appendSibling(new ChatComponentText("&f: 抽卡"));
        // 跨服默认 relay.keep-click=false，玩家名没有点击事件；接收端整条 grayOut 后仍应识别。
        IChatComponent gray = ChatFormat.grayOut(root);
        assertNull(playerBox.getChatStyle().getChatClickEvent());
        assertEquals(EnumChatFormatting.GRAY, ((IChatComponent) gray.getSiblings().get(2)).getChatStyle().getColor());
        assertEquals("XingKKKKK", AvatarChatController.senderNameOf(gray));
    }

    @Test
    public void plainGraySystemPrefixIsNotMistakenForPlayerSender() {
        IChatComponent warning = new ChatComponentText("");
        warning.appendSibling(new ChatComponentText("Warning: server restarting soon"));
        warning.setChatStyle(new ChatStyle().setColor(EnumChatFormatting.GRAY));
        assertNull(AvatarChatController.senderNameOf(warning));
        IChatComponent singleWord = new ChatComponentText("");
        singleWord.appendSibling(new ChatComponentText("Warning"));
        singleWord.appendSibling(new ChatComponentText(": server restarting soon"));
        singleWord.setChatStyle(new ChatStyle().setColor(EnumChatFormatting.GRAY));
        assertNull(AvatarChatController.senderNameOf(singleWord));
    }

    @Test
    public void productionRainbowAndWaveCodesAreZeroWidthForMeasurement() {
        String prefix = "[&q&z华溪岛][华溪岛-招工中]";
        String normalized = AvatarChatController.normalizeAngelicaCodes(prefix);
        assertEquals("[§q§z华溪岛][华溪岛-招工中]", normalized);
        assertEquals(14, AvatarChatController.visibleLengthWithAmpersandCodes(prefix, true));
        assertEquals(18, AvatarChatController.visibleLengthWithAmpersandCodes(prefix, false));
        // 槽位应在前缀之后一个空格，而不是把 &q&z 当成四个可见字符后多退四格。
        int offset = AvatarChatController.visibleLengthWithAmpersandCodes(prefix, true) + 1;
        String line = prefix + "    Huaxidesu: 参加";
        assertEquals("[§q§z华溪岛][华溪岛-招工中] ", AvatarChatController.visiblePrefixWithAmpersandCodes(line, offset, true));
    }

    @Test
    public void productionGradientAndWaveCodesAreZeroWidthForMeasurement() {
        String prefix = "[&g&#FAEEA6&#FBBBBB&z星空岛][烧心]";
        String normalized = AvatarChatController.normalizeAngelicaCodes(prefix);
        assertEquals("[§g§x§F§A§E§E§A§6§x§F§B§B§B§B§B§z星空岛][烧心]", normalized);
        assertEquals(9, AvatarChatController.visibleLengthWithAmpersandCodes(prefix, true));
        assertEquals(29, AvatarChatController.visibleLengthWithAmpersandCodes(prefix, false));
        int offset = AvatarChatController.visibleLengthWithAmpersandCodes(prefix, true) + 1;
        String line = prefix + "    XingKKKKK: 抽卡";
        String visible = AvatarChatController.visiblePrefixWithAmpersandCodes(line, offset, true);
        assertEquals(normalized + " ", visible);
    }

    @Test
    public void plainAndIncompleteAmpersandTextKeepTheirRenderedWidth() {
        String plain = "[家园 #214][奥林匹斯]    zxcadas: 测试";
        assertEquals(plain, AvatarChatController.normalizeAngelicaCodes(plain));
        assertEquals(plain.length(), AvatarChatController.visibleLengthWithAmpersandCodes(plain, true));
        // 非完整渐变色不能吞字符，但其中合法的 &z 效果码仍与 Angelica 一样零宽；单独的 & 按普通文本计宽。
        assertEquals("[&g&#GGGGGG§z岛]", AvatarChatController.normalizeAngelicaCodes("[&g&#GGGGGG&z岛]"));
        assertEquals(13, AvatarChatController.visibleLengthWithAmpersandCodes("[&g&#GGGGGG&z岛]", true));
        assertEquals(15, AvatarChatController.visibleLengthWithAmpersandCodes("[&g&#GGGGGG&z岛]", false));
        assertEquals("A & B", AvatarChatController.normalizeAngelicaCodes("A & B"));
        assertEquals(5, AvatarChatController.visibleLengthWithAmpersandCodes("A & B", true));
    }
}

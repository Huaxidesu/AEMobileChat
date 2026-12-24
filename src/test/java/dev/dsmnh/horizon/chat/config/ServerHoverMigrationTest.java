package dev.dsmnh.horizon.chat.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ServerHoverMigrationTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static final String OLD_CONFIG = "chat:\n  rules:\n    admin:\n      op: 1\n"
        + "      layout: '{server}{world}{team}{playerop}&f: {message}'\n"
        + "    default:\n      layout: '{server}{world}{team}{player}&f: {message}'\n";

    private static final String OLD_STYLE = "player:\n  text: '{teamcolor}{player}'\n  hover:\n"
        + "    - '&6玩家名称: &f{player}'\n    - '&6电压: &f{voltage}'\n    - ''\n    - '&c点击与我聊天'\n"
        + "playerop:\n  text: '&c{player}'\n  hover:\n    - '&6名字: &c{player}'\n    - '&c管理员'\n"
        + "    - '&6电压: &f{voltage}'\n    - '&6团队: &b{team}'\n    - '&6团队职务: &e{teamrank}'\n";

    private void initWith(String configYaml, String styleYaml) throws Exception {
        File dir = temp.getRoot();
        Files.write(new File(dir, "config.yml").toPath(), configYaml.getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "style.yml").toPath(), styleYaml.getBytes(StandardCharsets.UTF_8));
        Config.init(dir);
        assertNull(Config.lastError);
    }

    @Test
    public void newDefaultsHideServerAndShowItInPlayerHover() throws Exception {
        Config.init(temp.getRoot());
        assertNull(Config.lastError);
        assertEquals("{world}{team}{playerop}&f: {message}", Config.rules.get(0).layout);
        assertEquals("{world}{team}{player}&f: {message}", Config.rules.get(1).layout);
        for (String styleName : new String[] { "player", "playerop", "world" }) {
            List<String> hover = Config.styles.get(styleName).hover;
            assertTrue(styleName + " 应包含服务器悬停", hover.contains("&6服务器: &f{server}"));
        }
        List<String> worldHover = Config.styles.get("world").hover;
        assertEquals("&6当前所在位置:", worldHover.get(0));
        assertEquals("&6服务器: &f{server}", worldHover.get(1));
        assertEquals("&6世界: &f{world}", worldHover.get(2));
    }

    @Test
    public void oldDefaultLayoutAndHoverAreMigrated() throws Exception {
        initWith(OLD_CONFIG, OLD_STYLE);
        assertEquals("{world}{team}{playerop}&f: {message}", Config.rules.get(0).layout);
        assertEquals("{world}{team}{player}&f: {message}", Config.rules.get(1).layout);
        List<String> playerHover = Config.styles.get("player").hover;
        assertEquals("&6玩家名称: &f{player}", playerHover.get(0));
        assertEquals("&6服务器: &f{server}", playerHover.get(1));
        assertEquals("&6电压: &f{voltage}", playerHover.get(2));
        assertEquals("&6私聊: &f/tell {player}", playerHover.get(playerHover.size() - 1));
        List<String> opHover = Config.styles.get("playerop").hover;
        assertEquals("&6名字: &c{player}", opHover.get(0));
        assertEquals("&6服务器: &f{server}", opHover.get(1));
        assertEquals("&c管理员", opHover.get(2));
        assertEquals("&6私聊: &f/tell {player}", opHover.get(opHover.size() - 1));
    }

    @Test
    public void customLayoutAndExistingServerHoverArePreserved() throws Exception {
        String customConfig = "chat:\n  rules:\n    custom:\n"
            + "      layout: '&6[{server}]&r{world}{team}{player}&f: {message}'\n";
        String styleWithServer = "player:\n  text: '{teamcolor}{player}'\n  hover:\n"
            + "    - '&6玩家名称: &f{player}'\n    - '&6服务器: &f{server}'\n"
            + "    - '&6电压: &f{voltage}'\n";
        initWith(customConfig, styleWithServer);
        assertEquals("&6[{server}]&r{world}{team}{player}&f: {message}", Config.rules.get(0).layout);
        List<String> hover = Config.styles.get("player").hover;
        int serverLines = 0;
        for (String line : hover) {
            if (line.contains("{server}")) serverLines++;
        }
        assertEquals(1, serverLines);
        assertEquals("&6服务器: &f{server}", hover.get(1));
    }

    @Test
    public void legacyWorldHoverReceivesServerLineOnce() throws Exception {
        String style = "world:\n  text: '&6[&e{world}&6]'\n  hover:\n"
            + "    - '&6当前所在位置:'\n    - '&6世界: &f{world}'\n    - '&8维度标识: &7{worldid}'\n";
        initWith(OLD_CONFIG, style);
        List<String> hover = Config.styles.get("world").hover;
        assertEquals(4, hover.size());
        assertEquals("&6当前所在位置:", hover.get(0));
        assertEquals("&6服务器: &f{server}", hover.get(1));
        assertEquals("&6世界: &f{world}", hover.get(2));
        assertEquals("&8维度标识: &7{worldid}", hover.get(3));
    }
}

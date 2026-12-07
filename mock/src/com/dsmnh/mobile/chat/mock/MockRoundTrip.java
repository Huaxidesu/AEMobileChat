package com.dsmnh.mobile.chat.mock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;

import com.dsmnh.mobile.chat.chat.DimResolver;
import com.dsmnh.mobile.chat.chat.WorldNames;
import com.dsmnh.mobile.chat.config.ChannelMigration;
import com.dsmnh.mobile.chat.config.Config;
import com.dsmnh.mobile.chat.relay.HorizonNodeChatSink;
import com.dsmnh.mobile.chat.relay.RelayMessage;

/**
 * 聊天域 mock 层往返联调：游戏内公聊 → chat.relay → 后端分发 → 另一子服游戏内显示，
 * 以及世界名文件与维度名解析。
 *
 * <p>假 NodePlane 替换真实节点连接，复用生产 HorizonNodeChatSink.deliver 路径；不启动真实服务器。
 * 世界名与维度解析直接调生产类（{@link WorldNames}、{@link DimResolver}），Minecraft 侧类型由
 * {@code mock/src/net/minecraft} 下的签名桩提供，桩只保证可编译，不代表真实行为。
 */
public final class MockRoundTrip {

    private static int checks;
    private static int failures;

    public static void main(String[] args) {
        System.out.println("== HorizonChat 聊天域 mock 层往返联调 ==");

        relayChecks();
        channelMigrationChecks();
        worldNameChecks();
        dimResolverChecks();

        System.out.println("== 断言 " + checks + " 项，失败 " + failures + " 项 ==");
        if (failures > 0) {
            System.out.println("结论：mock 联调未通过");
            System.exit(1);
        }
        System.out.println("结论：mock 联调通过，往返链路可验证");
    }

    // ------------------------------------------------------------ chat.relay 载荷

    private static void relayChecks() {
        FakeBackend backend = new FakeBackend();
        FakeSubserver origin = new FakeSubserver("子服 A");
        FakeSubserver other = new FakeSubserver("子服 B");
        backend.subscribe(origin);
        backend.subscribe(other);

        FakeNodePlane plane = new FakeNodePlane(backend);
        HorizonNodeChatSink sink = new HorizonNodeChatSink(plane);

        String uuid = "3f2a9c10-7b6d-4e58-9a01-2c8f5d4e7b90";
        String text = "跨服公聊联调：中文与 English 混排";
        String srv = "子服 A";

        RelayMessage message = RelayMessage.publicMessage(uuid, text, srv);
        try {
            sink.deliver(message, null);
            pass("chat.relay 投递未抛异常");
        } catch (Exception e) {
            fail("chat.relay 投递抛异常: " + e);
        }

        check("节点平面 REQ 只发一次", plane.calls == 1);
        check("op 为 chat.relay", "chat.relay".equals(plane.lastOp));
        Map<String, String> p = plane.lastParams;
        check("载荷含 channel=public", p != null && "public".equals(p.get("channel")));
        check("载荷含 from=玩家 UUID", p != null && uuid.equals(p.get("from")));
        check("载荷含 text=原始公屏正文", p != null && text.equals(p.get("text")));
        check("载荷含 srv=子服显示名", p != null && srv.equals(p.get("srv")));
        check("载荷键数恰为 4", p != null && p.size() == 4);

        // 1.6.4 尾部追加：有队伍时多两个键，无队伍保持四字段
        Map<String, String> tagged = RelayMessage.publicMessage(uuid, text, srv, "TeamApp01", "9").params();
        check("有队伍时载荷追加 team", "TeamApp01".equals(tagged.get("team")));
        check("有队伍时载荷追加 teamColor", "9".equals(tagged.get("teamColor")));
        check("有队伍时载荷键数为 6", tagged.size() == 6);
        check("非法颜色码回落缺省 b",
            "b".equals(RelayMessage.publicMessage(uuid, text, srv, "T", "zz").teamColor()));
        check("队伍名清洗 § 与控制字符",
            "ab".equals(RelayMessage.publicMessage(uuid, text, srv, "a§b\u0001", "9").team()));
        check("队伍名超长截断 32",
            RelayMessage.publicMessage(uuid, text, srv,
                "1234567890123456789012345678901234567890", "9").team().length() == 32);
        check("队伍 JSON 含 team 字段",
            RelayMessage.publicMessage(uuid, text, srv, "TeamApp01", "9").toJson().contains("\"team\":\"TeamApp01\""));
        check("无队伍 JSON 不含 team 字段", !message.toJson().contains("\"team\":"));

        // 1.6.5 尾部追加：队伍来源随 team 一起出现，旧调用方不携带
        Map<String, String> sourced = RelayMessage.publicMessage(
            uuid, text, srv, "TeamApp01", "9", RelayMessage.TEAM_OFFICIAL).params();
        check("1.6.5 载荷追加 teamSource=official", "official".equals(sourced.get("teamSource")));
        check("1.6.5 有队伍时载荷键数为 7", sourced.size() == 7);
        check("旧调用方不携带 teamSource", !tagged.containsKey("teamSource"));
        check("来源只接受 official/su，其他值丢弃",
            "".equals(RelayMessage.publicMessage(uuid, text, srv, "T", "9", "other").teamSource()));
        check("无队伍时不带 teamSource",
            !RelayMessage.publicMessage(uuid, text, srv, "", "", RelayMessage.TEAM_SU)
                .params().containsKey("teamSource"));
        check("SU 来源可表达",
            "su".equals(RelayMessage.publicMessage(uuid, text, srv, "T", "9", RelayMessage.TEAM_SU)
                .params().get("teamSource")));
        check("队伍 JSON 含 teamSource",
            RelayMessage.publicMessage(uuid, text, srv, "TeamApp01", "9", RelayMessage.TEAM_OFFICIAL)
                .toJson().contains("\"teamSource\":\"official\""));

        // 1.6.7 尾部追加：世界显示名、维度与电压，各自「非空才写」，与队伍尾部互不影响
        Map<String, String> rendered = RelayMessage.publicMessage(uuid, text, srv,
            "TeamApp01", "9", RelayMessage.TEAM_OFFICIAL, "华溪主城", "-1", "HV").params();
        check("1.6.7 载荷追加 world", "华溪主城".equals(rendered.get("world")));
        check("1.6.7 载荷追加 dim", "-1".equals(rendered.get("dim")));
        check("1.6.7 载荷追加 voltage", "HV".equals(rendered.get("voltage")));
        check("1.6.7 七键载荷尾部追加后为 10 键", rendered.size() == 10);
        check("1.6.7 尾部键序为 team,teamColor,teamSource,world,dim,voltage",
            "[team, teamColor, teamSource, world, dim, voltage]".equals(
                new ArrayList<String>(rendered.keySet()).subList(4, 10).toString()));
        check("1.6.7 三键缺省时四/六/七键形态不变",
            message.params().size() == 4 && tagged.size() == 6 && sourced.size() == 7);
        check("1.6.7 三键缺省时载荷不含 world/dim/voltage",
            !message.params().containsKey("world") && !message.params().containsKey("dim")
                && !message.params().containsKey("voltage") && !sourced.containsKey("world"));
        check("无队伍也带跨服渲染信息",
            RelayMessage.publicMessage(uuid, text, srv, "", "", "", "华溪主城", "0", "LV")
                .params().size() == 7);

        // 清洗与上限：与后端 §4.5 的清洗规则对齐，超界值不进入载荷
        StringBuilder longWorld = new StringBuilder();
        for (int i = 0; i < 40; i++) longWorld.append('W');
        RelayMessage trimmed = RelayMessage.publicMessage(uuid, text, srv, "", "", "",
            longWorld.toString(), "minecraft:overworld", "VVVVVVVVVVVVVVVVVVVV");
        check("世界名按 32 字符截断", trimmed.world().length() == 32);
        check("含冒号的维度整值丢弃", trimmed.dim().isEmpty() && !trimmed.params().containsKey("dim"));
        check("电压档位按 16 字符截断", trimmed.voltage().length() == 16);
        // 世界名允许带颜色码：& 形式原样保留（接收端按样式解析），§ 形式只去掉 § 字符，
        // 与后端的清洗规则一致（只剩颜色字母），避免载荷与事件里的值不同
        check("世界名的 & 颜色码原样保留",
            "&c华溪主城".equals(RelayMessage.publicMessage(uuid, text, srv, "", "", "", "&c华溪主城", "0", "")
                .world()));
        check("世界名的 § 被裁除",
            "a主世界".equals(RelayMessage.publicMessage(uuid, text, srv, "", "", "", "\u00a7a主世界", "0", "")
                .world()));
        check("电压档位的 § 写成 &",
            "&eHV".equals(RelayMessage.publicMessage(uuid, text, srv, "", "", "", "", "", "\u00a7eHV").voltage()));
        check("1.6.7 JSON 含 world/dim/voltage",
            RelayMessage.publicMessage(uuid, text, srv, "", "", "", "华溪主城", "-1", "&eHV").toJson()
                .contains("\"world\":\"华溪主城\"")
                && RelayMessage.publicMessage(uuid, text, srv, "", "", "", "华溪主城", "-1", "&eHV").toJson()
                .contains("\"dim\":\"-1\"")
                && RelayMessage.publicMessage(uuid, text, srv, "", "", "", "华溪主城", "-1", "&eHV").toJson()
                .contains("\"voltage\":\"&eHV\""));
        check("三键缺省时 JSON 不含 world",
            !RelayMessage.publicMessage(uuid, text, srv, "TeamApp01", "9").toJson().contains("\"world\":")
                && !RelayMessage.publicMessage(uuid, text, srv, "TeamApp01", "9")
                    .toJson().contains("\"voltage\":"));

        // 生产取值路径：世界显示名与维度取自发送者，电压取不到时该键不出现
        EntityPlayerMP player = new EntityPlayerMP("Bot_1", UUID.fromString(uuid));
        player.dimension = 0;
        Map<String, String> facts = HorizonNodeChatSink.withFacts(
            RelayMessage.publicMessage(uuid, text, srv), player).params();
        check("withFacts 补上世界显示名（内置维度表）", "主世界".equals(facts.get("world")));
        check("withFacts 补上维度", "0".equals(facts.get("dim")));
        check("withFacts 无电压时不写该键（mock 无 BetterQuesting）", !facts.containsKey("voltage"));
        check("withFacts 补齐后载荷为 6 键", facts.size() == 6);
        check("withFacts 玩家为空时原样返回",
            HorizonNodeChatSink.withFacts(RelayMessage.publicMessage(uuid, text, srv), null).params().size() == 4);

        check("后端接受一条 relay", backend.relayCount == 1);
        ChatEvent event = backend.lastEvent;
        check("后端产出 chat 流 msg 事件", event != null && "msg".equals(event.k));
        check("msg.from 为玩家 UUID", event != null && uuid.equals(event.from));
        check("msg.text 保持原文", event != null && text.equals(event.text));
        check("msg.srv 保持子服显示名", event != null && srv.equals(event.srv));
        check("msg.ts 为 unix 秒正数", event != null && event.ts > 0);
        check("msg 不带 private 标记", event != null && !event.privateFlag);

        check("另一子服收到 1 条下行", other.displayed.size() == 1);
        String line = other.displayed.isEmpty() ? "" : other.displayed.get(0);
        check("另一子服游戏内显示含正文", line.contains(text));
        check("另一子服游戏内显示含来源服", line.contains(srv));
        System.out.println("    " + other.id() + " 渲染: " + line);
        System.out.println("    " + origin.id() + " 渲染: " + (origin.displayed.isEmpty() ? "(无)" : origin.displayed.get(0))
            + "  ← 来源服自身也会收到 chat 流回显，属下行链路既有行为，需真服核对");

        // 后端按契约校验 channel：非 public 应拒绝（登记表 §4.5 BAD_PARAMS:channel）
        Map<String, String> bad = new LinkedHashMap<String, String>();
        bad.put("channel", "private");
        bad.put("from", uuid);
        bad.put("text", text);
        bad.put("srv", srv);
        check("非 public 通道被后端拒绝", !backend.relay(bad));
        check("拒绝后不产生 chat 流事件", backend.relayCount == 1);

        // 载荷裁剪：后端拒绝 § 与控制字符，且 text 上限 500
        RelayMessage dirty = RelayMessage.publicMessage(uuid, "a§b\u0001c", srv);
        check("§ 与控制字符被裁除", "abc".equals(dirty.text()));
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 600; i++) longText.append('x');
        check("过长文本按 500 上限截断", RelayMessage.publicMessage(uuid, longText.toString(), srv).text().length() == 500);
        String quoted = RelayMessage.publicMessage(uuid, "say \"hi\" \\ ok", srv).toJson();
        check("JSON 转义引号与反斜杠", quoted.contains("\\\"hi\\\"") && quoted.contains("\\\\ ok"));

        // 向后兼容：三键缺省与带三键的载荷走同一条投递路径
        String legacyText = "旧端载荷";
        try {
            sink.deliver(RelayMessage.publicMessage(uuid, legacyText, srv), null);
            sink.deliver(HorizonNodeChatSink.withFacts(
                RelayMessage.publicMessage(uuid, "带渲染信息", srv), player), null);
            pass("三键缺省与带三键的载荷均可投递");
        } catch (Exception e) {
            fail("载荷投递抛异常: " + e);
        }
        check("投递次数累计 3 次", plane.calls == 3);
        String lastLine = other.displayed.isEmpty() ? "" : other.displayed.get(other.displayed.size() - 1);
        check("带三键的载荷照常到达另一子服", lastLine.contains("带渲染信息") && lastLine.contains(srv));

        // 反射类存在性检查：mock 类路径下无 HorizonModServer，应触发回退判定
        check("未安装 HorizonModServer 时类存在性检查为假", !HorizonNodeChatSink.present());
        check("未安装时 detect() 返回 null（触发 Forward 回退）", HorizonNodeChatSink.detect() == null);
    }

    // ------------------------------------------------------------ 旧通道名迁移

    private static void channelMigrationChecks() {
        String legacyCfg = "relay:\n  enabled: true\n  channel: gtnchat\n  protocol: 1\n";
        check("gtnchat 迁移为 dsmnhchat", ChannelMigration.migrate(legacyCfg).contains("channel: dsmnhchat"));
        check("迁移保留其余配置行", ChannelMigration.migrate(legacyCfg).contains("  protocol: 1"));
        check("其他 channel 行不受影响",
            ChannelMigration.migrate("chat:\n  channel: other\n").contains("channel: other"));
        check("已是新值时不重复替换",
            "  channel: dsmnhchat\n".equals(ChannelMigration.migrate("  channel: dsmnhchat\n")));
        check("旧值识别忽略大小写", ChannelMigration.isLegacy("GTNChat"));
    }

    // ------------------------------------------------------------ 世界名文件

    private static void worldNameChecks() {
        Config.worldNames.clear();
        java.io.File dir = tempDir("worlds");

        WorldNames.init(dir);
        check("启动后世界名表为空", WorldNames.worldCount() == 0);
        check("启动后家园名表为空", WorldNames.homeCount() == 0);
        check("世界名文件名为 dsmnhchat-worlds.yml", WorldNames.worldsFile().endsWith("dsmnhchat-worlds.yml"));
        check("家园名文件名为 dsmnhchat-homes.yml", WorldNames.homesFile().endsWith("dsmnhchat-homes.yml"));
        check("启动时创建空的世界名文件", new java.io.File(dir, WorldNames.FILE_NAME).isFile());

        check("未命名时走内置维度表", "主世界".equals(WorldNames.display("world", 0, "Overworld")));
        check("未命名时下界仍为内置名", "下界".equals(WorldNames.display("DIM-1", -1, "Hell")));
        check("未命名家园显示编号", "家园 #180".equals(WorldNames.display("PERSONAL_DIM_180", 180, "Personal")));
        check("内置表未覆盖时回退 provider", "Twilight".equals(WorldNames.display("DIM7x", 1007, "Twilight")));
        check("世界文件夹为空时回退 DIM+编号", "DIM999".equals(WorldNames.display("", 999, "")));

        check("命名写入成功", WorldNames.setWorld(0, "主城"));
        check("命名后优先于内置维度表", "主城".equals(WorldNames.display("world", 0, "Overworld")));

        // 重新绑定并读盘，确认名字真的落在文件里而不是只在内存
        WorldNames.init(dir);
        check("重新读盘后命名的世界仍在", "主城".equals(WorldNames.worldNameOf(0)));
        check("文件里的条目数正确", WorldNames.worldCount() == 1);

        check("颜色码保留在名字里", WorldNames.setWorld(7, "&a暮色") && "&a暮色".equals(WorldNames.worldNameOf(7)));
        check("颜色码名字按色渲染进显示名", "&a暮色".equals(WorldNames.display("DIM7", 7, "Twilight")));
        check("名字首尾空白被压掉", WorldNames.setWorld(4, "  暮色  ") && "暮色".equals(WorldNames.worldNameOf(4)));
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 40; i++) longName.append('名');
        WorldNames.setWorld(2, longName.toString());
        check("名字超长按可见长度截断到 32", WorldNames.worldNameOf(2).length() == 32);
        check("空名字被拒绝", !WorldNames.setWorld(3, "   "));

        check("删除命名后回落内置维度表",
            WorldNames.removeWorld(0) && "主世界".equals(WorldNames.display("world", 0, "Overworld")));
        check("删除不存在的命名返回失败", !WorldNames.removeWorld(424242));

        check("维度写法接受整数", WorldNames.toDim("180") != null && WorldNames.toDim("180").intValue() == 180);
        check("维度写法接受 # 前缀", WorldNames.toDim("#180") != null && WorldNames.toDim("#180").intValue() == 180);
        check("维度写法拒绝非整数", WorldNames.toDim("abc") == null);

        // 家园名单独一个文件，并且优先于同号的世界名
        check("家园命名写入家园文件",
            WorldNames.setHome(180, "华溪岛") && WorldNames.homeNameOf(180).equals("华溪岛")
                && new java.io.File(dir, WorldNames.HOME_FILE_NAME).isFile());
        WorldNames.setWorld(180, "同号世界名");
        check("家园名优先于同号的世界名",
            "华溪岛".equals(WorldNames.display("PERSONAL_DIM_180", 180, "Personal")));

        // 手工编辑的文件也要能读：键带引号、条目顺序无关、覆盖内置表
        java.io.File manualDir = tempDir("manual");
        writeText(new java.io.File(manualDir, WorldNames.FILE_NAME),
            "# 手工写的\nworlds:\n  '70': 暮色森林\n  '-1': 地狱\n");
        WorldNames.init(manualDir);
        check("手工编辑的文件可读", WorldNames.worldCount() == 2);
        check("手工条目生效并优先于内置表", "地狱".equals(WorldNames.display("DIM-1", -1, "Hell")));

        // 旧配置 world-names 一次性迁移：只在文件不存在时执行
        Config.worldNames.clear();
        Config.worldNames.put(180, "华溪岛");
        Config.worldNames.put(0, "主世界");
        WorldNames.init(manualDir);
        check("文件已存在时不迁移", WorldNames.worldCount() == 2);
        java.io.File migrateDir = tempDir("migrate");
        WorldNames.init(migrateDir);
        check("文件不存在时迁移旧配置", WorldNames.worldCount() == 2);
        check("迁移后文件已创建", new java.io.File(migrateDir, WorldNames.FILE_NAME).isFile());
        check("迁移结果可读", "华溪岛".equals(WorldNames.display("PERSONAL_DIM_180", 180, "P")));
        WorldNames.init(migrateDir);
        check("再次启动不重复累加", WorldNames.worldCount() == 2);
    }

    // ------------------------------------------------------------ 维度名解析

    private static void dimResolverChecks() {
        Config.worldNames.clear();
        java.io.File dir = tempDir("dims");
        WorldNames.init(dir);
        WorldNames.setWorld(0, "主城");
        WorldNames.setHome(931, "华溪岛");

        check("数字 ID 可解析", dimOk("1", 1));
        check("DIM 前缀可解析", dimOk("DIM1", 1));
        check("dim-1 负号可解析", dimOk("dim-1", -1));
        check("world 解析为主世界", dimOk("world", 0));
        check("内置中文名可解析", dimOk("末地", 1));
        check("带颜色码的名字也能解析", dimOk("&c末地", 1));
        check("服主命名的世界可解析", dimOk("主城", 0));
        check("家园名可解析", dimOk("华溪岛", 931));
        check("未知名字报错", !DimResolver.resolve("abc").ok());
        check("空输入报错", !DimResolver.resolve("").ok());
        check("解析结果带命中方式", "id".equals(DimResolver.resolve("1").matchedBy));

        List<String> candidates = DimResolver.candidates();
        check("Tab 候选含内置维度名", candidates.contains("末地"));
        check("Tab 候选含服主命名的世界", candidates.contains("主城"));
        check("Tab 候选不重复", candidates.size() == new java.util.LinkedHashSet<String>(candidates).size());
    }

    private static boolean dimOk(String input, int expected) {
        DimResolver.Result r = DimResolver.resolve(input);
        return r.ok() && r.dim == expected;
    }

    // ------------------------------------------------------------ 工具

    private static java.io.File tempDir(String prefix) {
        java.io.File dir = new java.io.File(System.getProperty("java.io.tmpdir"),
            "dsmnhchat-" + prefix + "-" + System.nanoTime());
        dir.mkdirs();
        return dir;
    }

    private static void writeText(java.io.File f, String text) {
        try {
            java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(f), "UTF-8");
            try {
                w.write(text);
            } finally {
                w.close();
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void check(String name, boolean ok) {
        checks++;
        if (ok) {
            pass(name);
        } else {
            fail(name);
        }
    }

    private static void pass(String name) {
        System.out.println("  [PASS] " + name);
    }

    private static void fail(String name) {
        failures++;
        System.out.println("  [FAIL] " + name);
    }

    /** chat 流 msg 事件（契约 1.6.0 §8.3）。 */
    private static final class ChatEvent {
        final String k;
        final String from;
        final String text;
        final long ts;
        final String srv;
        final boolean privateFlag;

        ChatEvent(String k, String from, String text, long ts, String srv, boolean privateFlag) {
            this.k = k;
            this.from = from;
            this.text = text;
            this.ts = ts;
            this.srv = srv;
            this.privateFlag = privateFlag;
        }
    }

    /** 假后端：校验 chat.relay 并转化为 chat 流 msg 事件广播给全部订阅者。 */
    private static final class FakeBackend {
        private final List<FakeSubserver> subscribers = new ArrayList<FakeSubserver>();
        int relayCount;
        ChatEvent lastEvent;

        void subscribe(FakeSubserver subserver) {
            subscribers.add(subserver);
        }

        boolean relay(Map<String, String> params) {
            if (!"public".equals(params.get("channel"))) return false;
            relayCount++;
            lastEvent = new ChatEvent("msg", params.get("from"), params.get("text"),
                System.currentTimeMillis() / 1000, params.get("srv"), false);
            for (FakeSubserver s : subscribers) {
                s.onChatMessage(lastEvent);
            }
            return true;
        }
    }

    /** 假子服：按 HorizonModServer.onChatMessage 的样式把 chat 流消息渲染进游戏内公屏。 */
    private static final class FakeSubserver {
        private final String id;
        final List<String> displayed = new ArrayList<String>();

        FakeSubserver(String id) {
            this.id = id;
        }

        void onChatMessage(ChatEvent event) {
            String prefix = event.srv == null || event.srv.isEmpty() ? "" : "§7[" + event.srv + "]§r ";
            displayed.add("§b[Horizon]§r " + prefix + event.text);
        }

        String id() {
            return id;
        }
    }

    /** 假 NodePlane：替换反射调用，把 REQ 交给假后端。 */
    private static final class FakeNodePlane implements HorizonNodeChatSink.NodePlane {
        private final FakeBackend backend;
        int calls;
        String lastOp;
        Map<String, String> lastParams;

        FakeNodePlane(FakeBackend backend) {
            this.backend = backend;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public boolean req(String op, Map<String, String> params) throws Exception {
            calls++;
            lastOp = op;
            lastParams = new LinkedHashMap<String, String>(params);
            return backend.relay(params);
        }
    }

    private MockRoundTrip() {}
}

package com.dsmnh.mobile.chat.mock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dsmnh.mobile.chat.config.ChannelMigration;
import com.dsmnh.mobile.chat.relay.HorizonNodeChatSink;
import com.dsmnh.mobile.chat.relay.RelayMessage;

/**
 * 聊天域 mock 层往返联调：游戏内公聊 → chat.relay → 后端分发 → 另一子服游戏内显示。
 * 假 NodePlane 替换真实节点连接，复用生产 HorizonNodeChatSink.deliver 路径；不启动真实服务器。
 */
public final class MockRoundTrip {

    private static int checks;
    private static int failures;

    public static void main(String[] args) {
        System.out.println("== HorizonChat 聊天域 mock 层往返联调 ==");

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

        // 反射类存在性检查：mock 类路径下无 HorizonModServer，应触发回退判定
        check("未安装 HorizonModServer 时类存在性检查为假", !HorizonNodeChatSink.present());
        check("未安装时 detect() 返回 null（触发 Forward 回退）", HorizonNodeChatSink.detect() == null);

        // 旧通道名自动迁移：只替换 relay.channel 的旧值，其余内容不动
        String legacyCfg = "relay:\n  enabled: true\n  channel: gtnchat\n  protocol: 1\n";
        check("gtnchat 迁移为 dsmnhchat", ChannelMigration.migrate(legacyCfg).contains("channel: dsmnhchat"));
        check("迁移保留其余配置行", ChannelMigration.migrate(legacyCfg).contains("  protocol: 1"));
        check("其他 channel 行不受影响",
            ChannelMigration.migrate("chat:\n  channel: other\n").contains("channel: other"));
        check("已是新值时不重复替换",
            "  channel: dsmnhchat\n".equals(ChannelMigration.migrate("  channel: dsmnhchat\n")));
        check("旧值识别忽略大小写", ChannelMigration.isLegacy("GTNChat"));

        System.out.println("== 断言 " + checks + " 项，失败 " + failures + " 项 ==");
        if (failures > 0) {
            System.out.println("结论：mock 联调未通过");
            System.exit(1);
        }
        System.out.println("结论：mock 联调通过，往返链路可验证");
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

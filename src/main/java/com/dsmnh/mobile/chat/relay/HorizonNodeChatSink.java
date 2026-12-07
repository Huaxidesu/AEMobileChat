package com.dsmnh.mobile.chat.relay;

import java.lang.reflect.Method;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;

import com.dsmnh.mobile.chat.chat.VoltageInfo;
import com.dsmnh.mobile.chat.chat.WorldNames;

/**
 * 节点平面投递：经同服 HorizonModServer 的 NodeClient 发送 REQ chat.relay。
 * 节点凭证与连接由 HorizonModServer 持有，本类只做反射调用，不建立第二套鉴权连接。
 *
 * <p>投递的是 {@link RelayMessage#params()}，1.6.7 起尾部可带世界、维度与电压（见 {@link #withFacts}）。
 */
public final class HorizonNodeChatSink implements ChatSink {

    private static final String MODSERVER = "com.dsmnh.mobile.modserver.HorizonModServer";
    private static final String NODE_JSON = "com.dsmnh.mobile.modserver.node.NodeJson";
    private static final String OBJECT_NODE = "com.fasterxml.jackson.databind.node.ObjectNode";
    private static final String JSON_NODE = "com.fasterxml.jackson.databind.JsonNode";
    private static final String OP = "chat.relay";

    /** 节点平面请求入口；联调时可替换为假实现，无需真实后端或真实节点连接。 */
    public interface NodePlane {
        /** 同服节点连接是否已完成鉴权。 */
        boolean isReady();

        /** 发送节点平面 REQ，返回后端是否接受。 */
        boolean req(String op, Map<String, String> params) throws Exception;
    }

    private final NodePlane plane;

    public HorizonNodeChatSink(NodePlane plane) {
        this.plane = plane;
    }

    /** 类存在性检查：同服未安装 HorizonModServer 时返回 null，由调用方回退。 */
    public static HorizonNodeChatSink detect() {
        if (!present()) return null;
        return new HorizonNodeChatSink(new ReflectiveNodePlane());
    }

    public static boolean present() {
        try {
            Class.forName(MODSERVER);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 节点连接是否已就绪，未鉴权时不应投递。 */
    public boolean available() {
        try {
            return plane.isReady();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public String name() {
        return "horizon-node";
    }

    @Override
    public boolean needsGtcFrame() {
        return false;
    }

    @Override
    public boolean async() {
        return true;
    }

    /**
     * 补齐节点平面载荷尾部的跨服渲染信息：世界显示名、维度与电压。
     *
     * <p><b>必须在主线程调用</b>：世界名要读玩家所在世界与维度，电压要查 BetterQuesting 的任务缓存。
     * {@code chat.relay} 的 REQ 在另一个线程等待后端响应，因此三项在这里取好后再交给
     * {@link #deliver}，投递线程不再碰玩家与世界对象。
     *
     * <p>三项各自按「取到才写」处理：任何一项为空时该键不出现，载荷与 1.6.6 的形态一致。
     * 世界名优先取显示名（与 {@code Forward} 帧里的世界段同源），显示名取不到时退世界标识。
     */
    public static RelayMessage withFacts(RelayMessage message, EntityPlayerMP sender) {
        if (message == null || sender == null) return message;
        String world = WorldNames.of(sender);
        if (world.isEmpty()) world = WorldNames.ofId(sender);
        String dim = "";
        String voltage = "";
        try {
            dim = String.valueOf(sender.dimension);
        } catch (Throwable ignored) {
            // 取不到维度时该键不出现
        }
        try {
            voltage = VoltageInfo.label(sender.getUniqueID());
        } catch (Throwable ignored) {
            // 没装 BetterQuesting 或尚未算过电压时该键不出现
        }
        return RelayMessage.publicMessage(message.from(), message.text(), message.srv(),
            message.team(), message.teamColor(), message.teamSource(), world, dim, voltage);
    }

    @Override
    public void deliver(RelayMessage message, byte[] gtcFrame) throws Exception {
        if (!plane.req(OP, message.params())) {
            throw new IllegalStateException("chat.relay 未被后端接受");
        }
    }

    /** 反射调用 HorizonModServer.INSTANCE.node().req(...)，不引入编译依赖。 */
    private static final class ReflectiveNodePlane implements NodePlane {

        @Override
        public boolean isReady() {
            try {
                return nodeClient() != null;
            } catch (Throwable t) {
                return false;
            }
        }

        @Override
        public boolean req(String op, Map<String, String> params) throws Exception {
            Object client = nodeClient();
            if (client == null) throw new IllegalStateException("节点连接尚未就绪");
            Class<?> objectNode = Class.forName(OBJECT_NODE);
            Object p = Class.forName(NODE_JSON).getMethod("object").invoke(null);
            Method put = objectNode.getMethod("put", String.class, String.class);
            for (Map.Entry<String, String> e : params.entrySet()) {
                put.invoke(p, e.getKey(), e.getValue());
            }
            Object res = client.getClass().getMethod("req", String.class, objectNode).invoke(client, op, p);
            return accepted(res);
        }

        /** 取当前已鉴权的 NodeClient；未鉴权或未创建时返回 null。 */
        private Object nodeClient() throws Exception {
            Class<?> mod = Class.forName(MODSERVER);
            Object instance = mod.getField("INSTANCE").get(null);
            if (instance == null) return null;
            Object client = mod.getMethod("node").invoke(instance);
            if (client == null) return null;
            Object authed = client.getClass().getMethod("isAuthenticated").invoke(client);
            return Boolean.TRUE.equals(authed) ? client : null;
        }

        /** 复核 RES 的 ok 位；NodeClient.req 在 ok:false 时已抛异常。 */
        private boolean accepted(Object res) throws Exception {
            if (res == null) return false;
            Class<?> jsonNode = Class.forName(JSON_NODE);
            Object ok = jsonNode.getMethod("path", String.class).invoke(res, "ok");
            return Boolean.TRUE.equals(jsonNode.getMethod("asBoolean", boolean.class).invoke(ok, false));
        }
    }
}

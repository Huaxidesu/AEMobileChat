package dev.dsmnh.horizon.chat.net;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;

import dev.dsmnh.horizon.chat.HorizonChat;
import dev.dsmnh.horizon.chat.client.ClientNet;
import dev.dsmnh.horizon.chat.config.Config;
import dev.dsmnh.horizon.chat.relay.ChatRelay;
import io.netty.buffer.ByteBuf;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.network.FMLEventChannel;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import io.netty.buffer.Unpooled;

/**
 * 模组自己的网络通道，只承载本模组定义的帧。
 *
 * <p>服务端方向的帧有两类来源：客户端上报的成就，以及代理转发过来的其它服务器的消息。
 * 两者字节格式相同，靠帧头区分，因此这里只做一次拆包再分发。
 */
public final class ChatNet {

    public static final String CHANNEL = "gtnchat";

    /**
     * 代理转发用的通道名。
     *
     * <p>BungeeCord 的 {@code Forward} 子通道不走模组自己的通道：代理把载荷原样发回
     * 目标后端时，外层通道固定是 {@code BungeeCord}（见 {@code DownstreamBridge}
     * 里 {@code sendData("BungeeCord", data)}）。后端若没有在这个通道上注册处理器，
     * {@code FMLProxyPacket.processPacket} 取到 null 通道会直接 return，
     * <b>包被静默丢弃且没有任何日志</b> —— 表现就是发送侧一切正常、接收侧一条都收不到。
     */
    public static final String PROXY_CHANNEL = "BungeeCord";

    private static FMLEventChannel channel;
    /** 代理通道上的处理器；只在服务端注册。 */
    private static FMLEventChannel proxyChannel;

    private ChatNet() {}

    public static void register() {
        try {
            channel = NetworkRegistry.INSTANCE.newEventDrivenChannel(CHANNEL);
            channel.register(new ServerHandler());
            if (FMLCommonHandler.instance().getSide().isClient()) channel.register(new ClientHandler());
        } catch (Throwable t) {
            HorizonChat.LOG.warn("网络通道注册失败，跨服与成就上报将不可用", t);
        }
        registerProxyChannel();
    }

    /**
     * 在 {@value #PROXY_CHANNEL} 通道上注册服务端处理器，接收代理转发来的帧。
     *
     * <p>只注册服务端方向：客户端不需要收代理转发的消息。
     * 独立注册、失败只告警不抛出 —— 跨服不可用不应影响聊天格式化与成就。
     */
    private static void registerProxyChannel() {
        if (FMLCommonHandler.instance().getSide().isClient()) return;
        try {
            proxyChannel = NetworkRegistry.INSTANCE.newEventDrivenChannel(PROXY_CHANNEL);
            proxyChannel.register(new ProxyHandler());
        } catch (Throwable t) {
            HorizonChat.LOG.warn("代理转发通道注册失败，跨服消息将收不到", t);
        }
    }

    public static void sendToPlayer(EntityPlayerMP player, byte[] data) {
        if (channel == null || player == null || data == null) return;
        try {
            channel.sendTo(new FMLProxyPacket(Unpooled.wrappedBuffer(data), CHANNEL), player);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("向玩家发送数据失败", t);
        }
    }

    public static void sendToServer(byte[] data) {
        if (channel == null || data == null) return;
        try {
            channel.sendToServer(new FMLProxyPacket(Unpooled.wrappedBuffer(data), CHANNEL));
        } catch (Throwable t) {
            HorizonChat.LOG.warn("向服务端发送数据失败", t);
        }
    }

    /** 服务端收到的帧：客户端上报、代理转发。 */
    public static final class ServerHandler {

        @SubscribeEvent
        public void onPacket(FMLNetworkEvent.ServerCustomPacketEvent event) {
            try {
                byte[] bytes = new byte[event.packet.payload().readableBytes()];
                event.packet.payload().getBytes(event.packet.payload().readerIndex(), bytes);
                // 代理转发的帧不带 sender；只有客户端上报需要按连接反查玩家，
                // 普通聊天/播报不必每次遍历在线列表。
                ChatRelay.handle(bytes, needsSender(bytes) ? playerOf(event.manager) : null);
            } catch (Throwable t) {
                if (dev.dsmnh.horizon.chat.config.Config.debug) HorizonChat.LOG.warn("处理网络帧失败", t);
            }
        }

        /** 用连接反查玩家：不依赖帧里写的名字。 */
        private static EntityPlayerMP playerOf(NetworkManager manager) {
            MinecraftServer server = MinecraftServer.getServer();
            if (server == null || manager == null) return null;
            for (Object o : server.getConfigurationManager().playerEntityList) {
                if (!(o instanceof EntityPlayerMP)) continue;
                EntityPlayerMP p = (EntityPlayerMP) o;
                if (p.playerNetServerHandler != null && p.playerNetServerHandler.netManager == manager) return p;
            }
            return null;
        }
    }

    /**
     * 代理转发帧的解析器：{@value #PROXY_CHANNEL} 通道上收到的载荷。
     *
     * <p>代理把发送端写的 {@code Forward/ALL/channel/长度/帧} 拆开后，以
     * {@code writeUTF(子通道名) + writeShort(长度) + 帧} 重新封装再发回后端
     * （见 {@code DownstreamBridge} 的 Forward 分支）。所以这里要先读子通道名，
     * 只处理 {@code Config.relayChannel} 那一个，其余一律忽略 —— 同一通道上还有
     * BungeeCord 自己的 {@code Connect}/{@code PlayerList} 等子通道消息。
     */
    public static final class ProxyHandler {

        @SubscribeEvent
        public void onPacket(FMLNetworkEvent.ServerCustomPacketEvent event) {
            try {
                ByteBuf payload = event.packet.payload();
                byte[] frame = readProxyFrame(payload, Config.relayChannel);
                if (frame == null) return;
                ChatRelay.handle(frame, null);
            } catch (Throwable t) {
                if (Config.debug) HorizonChat.LOG.warn("处理代理转发帧失败", t);
            }
        }
    }

    /**
     * 从 {@code BungeeCord} 通道的载荷里取出本模组子通道的帧；别的子通道返回 {@code null}。
     *
     * <p>只在 {@link ByteBuf} 上读子通道名与长度，之后才复制帧本身。原实现先把整个载荷
     * 复制成数组，等于为每个 Connect / PlayerList 类消息也多付一次分配。读取位置无论成功失败
     * 都恢复，避免影响同一事件上后续的处理器。
     */
    static byte[] readProxyFrame(ByteBuf payload, String channel) {
        if (payload == null || channel == null) return null;
        final int start = payload.readerIndex();
        try {
            if (payload.readableBytes() < 2) return null;
            int nameLength = payload.readUnsignedShort();
            if (nameLength > payload.readableBytes()) return null;
            byte[] name = new byte[nameLength + 2];
            name[0] = (byte) (nameLength >>> 8);
            name[1] = (byte) nameLength;
            payload.readBytes(name, 2, nameLength);
            String subChannel = new DataInputStream(new ByteArrayInputStream(name)).readUTF();
            if (!channel.equals(subChannel)) return null;
            if (payload.readableBytes() < 2) return null;
            int length = payload.readUnsignedShort();
            if (length > payload.readableBytes()) return null;
            byte[] frame = new byte[length];
            payload.readBytes(frame);
            return frame;
        } catch (Throwable t) {
            return null;
        } finally {
            payload.readerIndex(start);
        }
    }

    /** 这个帧是否需要按连接反查发送者：只有客户端自己的上报需要。 */
    static boolean needsSender(byte[] data) {
        return data != null && data.length >= 6 && ChatRelay.requiresPlayer(data[5]);
    }

    /** 客户端收到的帧：只有握手。 */
    public static final class ClientHandler {

        @SubscribeEvent
        public void onPacket(FMLNetworkEvent.ClientCustomPacketEvent event) {
            try {
                byte[] bytes = new byte[event.packet.payload().readableBytes()];
                event.packet.payload().getBytes(event.packet.payload().readerIndex(), bytes);
                ClientNet.handle(bytes);
            } catch (Throwable ignored) {}
        }
    }
}

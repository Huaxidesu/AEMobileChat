package dev.dsmnh.horizon.chat.command;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.S3FPacketCustomPayload;

import dev.dsmnh.horizon.chat.HorizonChat;
import dev.dsmnh.horizon.chat.config.Config;

/**
 * 停服踢出前向代理上报本次理由。只使用在线玩家已有连接，不新建线程、端口或持久化状态。
 *
 * <p>频道名 20 个 ASCII 字符，符合 1.7.10 旧版通道限制。负载：
 * 版本(1) + 操作(1=update_reason) + 理由 UTF-8 字节长度(short) + 字节。
 */
public final class MaintenanceReporter {

    public static final String CHANNEL = "aemobile:maintenance";
    public static final int VERSION = 1;
    public static final int OP_UPDATE_REASON = 1;

    private MaintenanceReporter() {}

    public static byte[] encode(String reason) {
        try {
            byte[] text = reason.getBytes(StandardCharsets.UTF_8);
            if (text.length > 65535) throw new IllegalArgumentException("reason too long");
            ByteArrayOutputStream out = new ByteArrayOutputStream(text.length + 4);
            DataOutputStream data = new DataOutputStream(out);
            data.writeByte(VERSION);
            data.writeByte(OP_UPDATE_REASON);
            data.writeShort(text.length);
            data.write(text);
            data.flush();
            return out.toByteArray();
        } catch (java.io.IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 在踢出载体玩家之前调用；返回值只表示数据包已交给该玩家的网络连接。 */
    public static boolean report(EntityPlayerMP carrier, String reason) {
        if (carrier == null || reason == null || carrier.playerNetServerHandler == null) return false;
        try {
            S3FPacketCustomPayload packet = new S3FPacketCustomPayload(CHANNEL, encode(reason));
            carrier.playerNetServerHandler.sendPacket(packet);
            if (Config.debug) HorizonChat.LOG.info("停服理由上报已交给代理: " + ServerToolText.oneLine(reason));
            return true;
        } catch (Throwable t) {
            HorizonChat.LOG.warn("停服理由上报代理失败，本地踢出继续: " + t);
            return false;
        }
    }
}

package dev.dsmnh.horizon.chat.net;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

import org.junit.Test;

import dev.dsmnh.horizon.chat.relay.ChatRelay;

public class ChatNetTest {

    private static ByteBuf payload(String channel, byte[] frame) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeUTF(channel);
        out.writeShort(frame.length);
        out.write(frame);
        return Unpooled.wrappedBuffer(bytes.toByteArray());
    }

    @Test
    public void readsOwnSubchannelWithoutCopyingTheWholePayload() throws Exception {
        byte[] frame = new byte[] { 1, 2, 3, 4 };
        ByteBuf payload = payload("gtnchat", frame);
        // 模拟包内已经有已读字节：返回值要正确，读取位置也要恢复，供同事件上的其它处理器使用。
        ByteBuf withPrefix = Unpooled.buffer();
        withPrefix.writeByte(0xAA).writeByte(0xBB).writeBytes(payload);
        withPrefix.readerIndex(2);

        assertArrayEquals(frame, ChatNet.readProxyFrame(withPrefix, "gtnchat"));
        assertEquals(2, withPrefix.readerIndex());
    }

    @Test
    public void ignoresOtherBungeeCordSubchannels() throws Exception {
        ByteBuf payload = payload("PlayerList", new byte[] { 1 });
        assertNull(ChatNet.readProxyFrame(payload, "gtnchat"));
        assertEquals(0, payload.readerIndex());
    }

    @Test
    public void rejectsTruncatedPayloadWithoutAdvancingReader() throws Exception {
        ByteBuf full = payload("gtnchat", new byte[] { 1, 2, 3 });
        ByteBuf partial = full.slice(0, full.readableBytes() - 1);
        assertNull(ChatNet.readProxyFrame(partial, "gtnchat"));
        assertEquals(0, partial.readerIndex());
    }

    @Test
    public void onlyClientOwnedFramesNeedAConnectionSender() {
        assertTrue(ChatRelay.requiresPlayer(ChatRelay.TYPE_REPORT));
        assertTrue(ChatRelay.requiresPlayer(ChatRelay.TYPE_CLIENT_READY));
        assertFalse(ChatRelay.requiresPlayer(ChatRelay.TYPE_CHAT));
        assertFalse(ChatRelay.requiresPlayer(ChatRelay.TYPE_BROADCAST));
        byte[] clientReport = new byte[] { 'G', 'T', 'C', '1', 1, ChatRelay.TYPE_REPORT };
        byte[] relayedChat = new byte[] { 'G', 'T', 'C', '1', 1, ChatRelay.TYPE_CHAT };
        assertTrue(ChatNet.needsSender(clientReport));
        assertFalse(ChatNet.needsSender(relayedChat));
        assertFalse(ChatNet.needsSender(new byte[] { 1, 2 }));
    }
}
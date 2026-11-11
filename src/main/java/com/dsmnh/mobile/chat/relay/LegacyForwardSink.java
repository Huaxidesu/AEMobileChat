package com.dsmnh.mobile.chat.relay;

import net.minecraft.entity.player.EntityPlayerMP;

/**
 * 旧 BungeeCord Forward 子通道投递：保留 GTC 帧接收端与旧服务器互通能力。
 */
public final class LegacyForwardSink implements ChatSink {

    private final EntityPlayerMP carrier;

    public LegacyForwardSink(EntityPlayerMP carrier) {
        this.carrier = carrier;
    }

    @Override
    public String name() {
        return "bungee-forward";
    }

    @Override
    public boolean needsGtcFrame() {
        return true;
    }

    @Override
    public boolean async() {
        return false;
    }

    @Override
    public void deliver(RelayMessage message, byte[] gtcFrame) throws Exception {
        ChatRelay.writeForward(gtcFrame, carrier, ChatRelay.TYPE_CHAT);
    }
}

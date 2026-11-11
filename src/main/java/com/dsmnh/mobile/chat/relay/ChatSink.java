package com.dsmnh.mobile.chat.relay;

/**
 * 公屏消息对外投递通道。
 * gtcFrame 为旧 GTC 二进制帧，仅 BungeeCord Forward 通道使用；节点平面忽略。
 */
public interface ChatSink {

    /** 通道标识，用于日志与 /gtchat status。 */
    String name();

    /** 是否需要旧 GTC 帧；节点平面不需要，避免无谓构造与去重登记。 */
    boolean needsGtcFrame();

    /** 投递是否可移出主线程；等待后端响应的节点平面 REQ 必须移出。 */
    boolean async();

    /** 投递一条公屏消息，失败时抛异常由调用方处理。 */
    void deliver(RelayMessage message, byte[] gtcFrame) throws Exception;
}

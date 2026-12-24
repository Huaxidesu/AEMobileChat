package dev.dsmnh.horizon.chat.chat;

import java.util.concurrent.atomic.LongAdder;

/**
 * 聊天 JSON 缓存的可观测计数。
 *
 * <p>只统计 {@code S02PacketChat} 的序列化调用：生成表示第一次把组件写成 JSON，
 * 复用表示同一条广播在后续接收者上直接取了这份 JSON。
 */
public final class ChatJsonCache {

    private static final LongAdder GENERATED = new LongAdder();
    private static final LongAdder REUSED = new LongAdder();
    private static volatile int lastLength;

    private ChatJsonCache() {}

    public static void recordGenerated(String json) {
        GENERATED.increment();
        lastLength = json == null ? 0 : json.length();
    }

    public static void recordReused() {
        REUSED.increment();
    }

    public static long generated() {
        return GENERATED.sum();
    }

    public static long reused() {
        return REUSED.sum();
    }

    public static int lastLength() {
        return lastLength;
    }

    public static String summary() {
        return "聊天 JSON 缓存: 生成 " + generated() + " 次，复用 " + reused() + " 次，最近 " + lastLength + " 字符";
    }

    /** 供测试与一次性的排查使用。 */
    public static void reset() {
        GENERATED.reset();
        REUSED.reset();
        lastLength = 0;
    }
}

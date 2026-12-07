package com.dsmnh.mobile.chat.util;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import com.dsmnh.mobile.chat.HorizonChat;

/**
 * 把需要主线程执行的事情排队，由服务端 tick 统一取走。
 *
 * <p>玩家聊天事件在网络线程触发，而广播、发包、读写世界都必须在主线程。
 * 每条聊天单独投递一个任务会带来额外的调度开销，这里改成队列 + 每 tick 批量取，
 * 一次 tick 最多处理 {@link #BATCH} 条，避免大量消息涌入时占满整帧预算。
 *
 * <p>队列<b>有界</b>：每条任务可能携带几十 KB 的载荷（例如 NEI 物品数据），
 * 入队速度超过出队速度时无界队列会让堆持续增长。满了直接丢弃并节流告警，
 * 丢弃一条消息远好于把服务器拖进 OOM。
 */
public final class MainThread {

    private static final int BATCH = 256;
    /** 队列上限：按每 tick 最多 256 条算，留两个 tick 的缓冲 */
    private static final int MAX_QUEUE = 512;
    /** 丢满这么多条打一次日志，避免告警本身把日志写满 */
    private static final int DROP_WARN_EVERY = 64;

    private static final Queue<Runnable> QUEUE = new ConcurrentLinkedQueue<Runnable>();
    private static final AtomicInteger PENDING = new AtomicInteger();
    private static final AtomicInteger DROPPED = new AtomicInteger();

    /** 服务端主线程；由 {@link #bindServerThread()} 在服务端启动事件里记录 */
    private static volatile Thread serverThread;

    private MainThread() {}

    /**
     * 记录服务端主线程。
     *
     * <p>1.7.10 的 {@code MinecraftServer} 没有「当前是否在主线程」的判定方法
     * （只有 {@code startServerThread}），所以只能自己留一份线程引用。
     * 服务端启动事件本身就在主线程上执行，取当前线程即可。
     */
    public static void bindServerThread() {
        serverThread = Thread.currentThread();
    }

    /** 当前是否在服务端主线程。未绑定过时返回 false，让调用方保守地入队。 */
    public static boolean isMain() {
        Thread t = serverThread;
        return t != null && t == Thread.currentThread();
    }

    public static void submit(Runnable task) {
        if (task == null) return;
        if (PENDING.incrementAndGet() > MAX_QUEUE) {
            PENDING.decrementAndGet();
            int dropped = DROPPED.incrementAndGet();
            if (dropped % DROP_WARN_EVERY == 1) {
                HorizonChat.LOG.warn("[dsmnhchat] 主线程任务队列已满（上限 " + MAX_QUEUE
                    + "），累计丢弃 " + dropped + " 条");
            }
            return;
        }
        QUEUE.add(task);
    }

    public static void drain() {
        int n = 0;
        Runnable task;
        while (n++ < BATCH && (task = QUEUE.poll()) != null) {
            PENDING.decrementAndGet();
            try {
                task.run();
            } catch (Throwable t) {
                HorizonChat.LOG.warn("主线程任务执行失败", t);
            }
        }
    }

    /** 服务端停止时清空：遗留任务引用着玩家与载荷，留着没有意义。 */
    public static void clear() {
        QUEUE.clear();
        PENDING.set(0);
        DROPPED.set(0);
        serverThread = null;
    }
}

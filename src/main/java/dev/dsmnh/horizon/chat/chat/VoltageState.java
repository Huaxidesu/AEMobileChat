package dev.dsmnh.horizon.chat.chat;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 展示缓存允许异步读取。正常写操作由主线程发起；退出清理来自网络线程，故用并发容器。 */
final class VoltageState {

    static final int UNKNOWN = -2;
    private final Map<UUID, Integer> labels = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> baselines = new ConcurrentHashMap<>();
    private volatile long revision;

    int index(UUID id) {
        Integer value = id == null ? null : labels.get(id);
        return value == null ? UNKNOWN : value;
    }

    long revision() {
        return revision;
    }

    /** 上次成功查询的档位。查询暂时失败后仍保留，供事件驱动的向上探测使用。 */
    int baseline(UUID id) {
        Integer value = id == null ? null : baselines.get(id);
        return value == null ? UNKNOWN : value;
    }

    void display(UUID id, int index) {
        if (index == index(id)) return;
        if (index == UNKNOWN) labels.remove(id);
        else labels.put(id, index);
        revision++;
    }

    void prime(UUID id, int index) {
        baselines.remove(id);
        detect(id, index);
    }

    int detect(UUID id, int now) {
        display(id, now);
        // 查询暂时失败时隐藏标签，保留本次登录期间最后一次有效档位。
        if (now == UNKNOWN) return UNKNOWN;
        Integer before = baselines.put(id, now);
        return before != null && now > before ? now : UNKNOWN;
    }

    void clear(UUID id) {
        baselines.remove(id);
        display(id, UNKNOWN);
    }

    void clearAll() {
        baselines.clear();
        if (!labels.isEmpty()) {
            labels.clear();
            revision++;
        }
    }
}

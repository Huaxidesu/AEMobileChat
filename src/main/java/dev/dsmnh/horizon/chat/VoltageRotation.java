package dev.dsmnh.horizon.chat;

/** 每 tick 累加在线人数的 1/周期，保留余数，使稳定名单每个周期恰好轮转一遍。 */
final class VoltageRotation {

    private final int period;
    private int remainder;
    private int cursor;

    /** 兼容旧调用的 5 秒周期。 */
    VoltageRotation() {
        this(20 * 5);
    }

    VoltageRotation(int periodTicks) {
        if (periodTicks <= 0) throw new IllegalArgumentException("periodTicks must be positive");
        this.period = periodTicks;
    }

    int budget(int size) {
        if (size == 0) {
            cursor = remainder = 0;
            return 0;
        }
        remainder += size;
        int count = remainder / period;
        remainder %= period;
        return count;
    }

    int next(int size) {
        if (cursor >= size) cursor = 0;
        return cursor++;
    }

    void reset() {
        remainder = 0;
        cursor = 0;
    }
}

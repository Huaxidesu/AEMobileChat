package dev.dsmnh.horizon.chat.chat;

import java.util.OptionalInt;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;

/** 在出生点所在列按距离搜索，等距时优先向上。 */
final class LandingHeight {

    private LandingHeight() {}

    /** limit 由配置限定为 0 至 64。仅在明确关闭检查时直接使用原高度。 */
    static OptionalInt find(int spawnY, IntSupplier height, int limit, IntPredicate safe) {
        if (limit == 0) return OptionalInt.of(spawnY);
        int worldHeight = height.getAsInt();
        // 脚下和头部各占一格，越界的候选位置不得读取方块。
        for (int distance = 0; distance <= limit; distance++) {
            long above = (long) spawnY + distance;
            if (above >= 1 && above + 1 < worldHeight && safe.test((int) above)) {
                return OptionalInt.of((int) above);
            }
            long below = (long) spawnY - distance;
            if (distance > 0 && below >= 1 && below + 1 < worldHeight && safe.test((int) below)) {
                return OptionalInt.of((int) below);
            }
        }
        return OptionalInt.empty();
    }
}

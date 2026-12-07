package net.minecraftforge.common;

import net.minecraft.world.WorldServer;

/**
 * 仅 mock 用的签名桩：不持有任何世界，因此
 * {@code WorldNames.loadedProviderIndex()} 在 mock 下恒为空表。
 */
public class DimensionManager {

    public static Integer[] getIDs() {
        return new Integer[0];
    }

    public static WorldServer getWorld(int id) {
        return null;
    }
}

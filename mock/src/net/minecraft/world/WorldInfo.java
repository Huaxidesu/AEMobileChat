package net.minecraft.world;

/** 仅 mock 用的签名桩。 */
public class WorldInfo {

    private final String worldName;

    public WorldInfo(String worldName) {
        this.worldName = worldName == null ? "" : worldName;
    }

    public String getWorldName() {
        return worldName;
    }
}

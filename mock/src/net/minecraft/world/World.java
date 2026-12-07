package net.minecraft.world;

/** 仅 mock 用的签名桩。 */
public class World {

    public WorldProvider provider = new WorldProvider(0, "", "");
    private WorldInfo worldInfo = new WorldInfo("");

    public WorldInfo getWorldInfo() {
        return worldInfo;
    }

    public void setWorldInfo(WorldInfo worldInfo) {
        this.worldInfo = worldInfo;
    }
}

package net.minecraft.world;

/** 仅 mock 用的签名桩。 */
public class WorldProvider {

    public int dimensionId;
    private final String saveFolder;
    private final String dimensionName;

    public WorldProvider(int dimensionId, String saveFolder, String dimensionName) {
        this.dimensionId = dimensionId;
        this.saveFolder = saveFolder == null ? "" : saveFolder;
        this.dimensionName = dimensionName == null ? "" : dimensionName;
    }

    public String getSaveFolder() {
        return saveFolder;
    }

    public String getDimensionName() {
        return dimensionName;
    }
}

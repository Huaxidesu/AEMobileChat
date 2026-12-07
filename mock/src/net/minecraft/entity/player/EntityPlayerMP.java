package net.minecraft.entity.player;

import net.minecraft.world.World;

/** 仅 mock 用的签名桩。 */
public class EntityPlayerMP {

    public World worldObj = new World();
    private final String name;

    public EntityPlayerMP(String name) {
        this.name = name == null ? "" : name;
    }

    public String getCommandSenderName() {
        return name;
    }
}

package net.minecraft.entity.player;

import java.util.UUID;

import net.minecraft.world.World;

/** 仅 mock 用的签名桩。 */
public class EntityPlayerMP extends EntityPlayer {

    public World worldObj = new World();
    /** 真实类里该字段在 {@code Entity} 上；维度标识从这里取 */
    public int dimension;

    public EntityPlayerMP(String name, UUID uuid) {
        super(name, uuid);
    }

    public EntityPlayerMP(String name) {
        this(name, UUID.nameUUIDFromBytes(("OfflinePlayer:" + (name == null ? "" : name)).getBytes()));
    }
}

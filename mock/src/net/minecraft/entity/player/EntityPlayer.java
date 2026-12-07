package net.minecraft.entity.player;

import java.util.UUID;

/** 仅 mock 用的签名桩。 */
public class EntityPlayer {

    private final String name;
    private final UUID uuid;

    public EntityPlayer(String name, UUID uuid) {
        this.name = name == null ? "" : name;
        this.uuid = uuid;
    }

    public String getCommandSenderName() {
        return name;
    }

    public UUID getUniqueID() {
        return uuid;
    }
}

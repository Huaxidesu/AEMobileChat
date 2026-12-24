package dev.dsmnh.horizon.chat.client;

import java.io.File;

import net.minecraft.client.Minecraft;

import dev.dsmnh.horizon.chat.client.avatar.AvatarChatController;
import dev.dsmnh.horizon.chat.client.avatar.SkinRuntime;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** 客户端初始化：挂 tick 扫描成就、驱动 SkinCache 与 NecroTempus 兼容，并清理断线后的头像纹理。 */
@SideOnly(Side.CLIENT)
public final class ClientSetup {

    private ClientSetup() {}

    public static void init() {
        SkinRuntime.init(new File(Minecraft.getMinecraft().mcDataDir, "SkinCache"));
        FMLCommonHandler.instance().bus().register(new TickHandler());
    }

    @SideOnly(Side.CLIENT)
    public static final class TickHandler {

        @SubscribeEvent
        public void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.END) {
                ClientAchievements.onTick();
                SkinRuntime.tick();
            }
        }

        @SubscribeEvent
        public void onDisconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
            AvatarChatController.onDisconnect();
        }
    }
}

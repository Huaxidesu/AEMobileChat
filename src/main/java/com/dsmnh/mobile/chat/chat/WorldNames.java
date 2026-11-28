package com.dsmnh.mobile.chat.chat;

import java.io.File;

import net.minecraft.entity.player.EntityPlayerMP;

import com.dsmnh.mobile.chat.HorizonChat;
import com.dsmnh.mobile.chat.config.Config;

/**
 * 世界（维度）显示名解析。
 *
 * <p>名字存在主世界文件夹的 {@value WorldNameTable#FILE_NAME} 里（见 {@link WorldNameTable}），
 * 按下面的顺序取第一个命中的：
 * <ol>
 *   <li><b>世界名文件</b>（{@code <world>/dsmnhchat-worlds.yml} 里按维度 ID 写的名字）——服主自己起的中文名；</li>
 *   <li><b>内置维度表</b>（按 dimid，覆盖原版 + GTNH 常用维度）；</li>
 *   <li>家园世界缺省显示为 {@code 家园 #180}；</li>
 *   <li>再回退到 provider 英文名，最后是世界文件夹名。</li>
 * </ol>
 *
 * <p>这里只做 Minecraft 侧适配（从玩家取维度与世界文件夹），规则本身在 {@link WorldNameTable}，
 * 那部分不依赖 Minecraft，可以在 mock 层直接验证。
 *
 * <p>和 AEMobile 的 {@code metrics/WorldNames} 是同一套规则：两个模组各自实现一份，
 * 避免互相依赖；改规则时两边一起改。
 */
public final class WorldNames {

    private WorldNames() {}

    /**
     * 服务端启动时定位世界名文件。
     *
     * @param worldDir 主世界文件夹（{@code server.properties} 的 {@code level-name} 目录）
     */
    public static void init(File worldDir) {
        try {
            WorldNameTable.bind(worldDir == null ? null : new File(worldDir, WorldNameTable.FILE_NAME));
        } catch (Throwable t) {
            WorldNameTable.bind(null);
        }
        int migrated = migrateLegacy();
        WorldNameTable.createIfMissing();
        WorldNameTable.reload();
        if (migrated > 0) {
            HorizonChat.LOG.info("已把 config.yml 的 world-names 迁移到 " + WorldNameTable.filePath()
                + "（" + migrated + " 条），原配置节可以删除");
        }
        if (WorldNameTable.lastError != null) {
            HorizonChat.LOG.warn("世界名文件读取失败: " + WorldNameTable.lastError);
        }
        if (Config.debug) {
            HorizonChat.LOG.info("世界名: " + WorldNameTable.count() + " 条，文件 " + WorldNameTable.filePath());
        }
    }

    /** 玩家当前世界的显示名；任何一层命中就返回，不会返回 null */
    public static String of(EntityPlayerMP player) {
        if (player == null) return "";
        try {
            int dim = player.worldObj.provider.dimensionId;
            String folder = player.worldObj.provider.getSaveFolder();
            if (folder == null || folder.isEmpty()) {
                folder = player.worldObj.getWorldInfo().getWorldName();
            }
            String provider = player.worldObj.provider.getDimensionName();
            return display(folder, dim, provider);
        } catch (Throwable t) {
            return "";
        }
    }

    /** 解析显示名；任何一层命中就返回，不会返回 null */
    public static String display(String worldName, int dim, String provider) {
        return WorldNameTable.display(worldName, dim, provider);
    }

    public static boolean isPersonal(String worldName) {
        return WorldNameTable.isPersonal(worldName);
    }

    /** 文件变了才重新解析（主线程每 tick 调一次） */
    public static void reloadIfChanged() {
        WorldNameTable.reloadIfChanged();
    }

    public static int count() {
        return WorldNameTable.count();
    }

    public static String filePath() {
        return WorldNameTable.filePath();
    }

    /**
     * 旧配置 {@code world-names} 一次性搬进新文件。
     *
     * <p>Multiverse 下线后名字改由本模组保存，旧配置里的 {@code 180: 华溪岛} 这类条目
     * 若不搬走就会丢；只在文件不存在时执行，之后的改名以文件为准。
     */
    private static int migrateLegacy() {
        if (WorldNameTable.exists()) return 0;
        return WorldNameTable.importLegacy(Config.worldNames);
    }
}

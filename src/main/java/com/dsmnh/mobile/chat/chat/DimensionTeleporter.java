package com.dsmnh.mobile.chat.chat;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import com.dsmnh.mobile.chat.HorizonChat;
import com.dsmnh.mobile.chat.config.Config;

/**
 * 把一个玩家传送到指定维度的出生点。
 *
 * <p><b>只用原版与 Forge 的公共 API</b>：{@link DimensionManager#isDimensionRegistered(int)}、
 * {@link MinecraftServer#worldServerForDimension(int)}、
 * {@code ServerConfigurationManager#transferPlayerToDimension}、{@code provider.getSpawnPoint()}。
 * 这几个是任何模组都能直接调的标准入口，本类没有参考、复制或移植任何第三方模组的实现。
 *
 * <p><b>能传送到未加载的维度</b>：{@link MinecraftServer#worldServerForDimension(int)}
 * 内部先取已加载的世界，取不到才加载 —— 所以调用它就是「按需加载」，
 * 不需要自己判断维度在不在内存里。{@link Config#teleportLoadDimension} 关掉时，
 * 本类会先用 {@link DimensionManager#getWorld(int)} 判断，未加载则直接拒绝，绝不触发加载。
 *
 * <p><b>只能在主线程调用</b>：转维度会重建玩家连接并派发 {@code PlayerChangedDimensionEvent}，
 * 异步调用会破坏区块与实体的状态。命令本身就在主线程，符合要求。
 */
public final class DimensionTeleporter {

    /** 传送结果。 */
    public static final class Result {

        public final boolean ok;
        public final String message;
        public final int dim;
        public final int x, y, z;

        private Result(boolean ok, String message, int dim, int x, int y, int z) {
            this.ok = ok;
            this.message = message;
            this.dim = dim;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        static Result fail(String message, int dim) {
            return new Result(false, message, dim, 0, 0, 0);
        }

        static Result success(int dim, int x, int y, int z) {
            return new Result(true, "已传送到维度 " + dim, dim, x, y, z);
        }
    }

    private DimensionTeleporter() {}

    /**
     * 把玩家送到目标维度的出生点。
     *
     * @param player 目标玩家，必须在线
     * @param dim    维度 ID
     * @return 结果；失败时 {@link Result#message} 是给服主看的原因
     */
    public static Result teleport(EntityPlayerMP player, int dim) {
        if (player == null) return Result.fail("玩家不存在", dim);
        if (player.playerNetServerHandler == null) return Result.fail("玩家连接已断开", dim);

        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return Result.fail("服务端未就绪", dim);

        // 未注册的维度不能试：worldServerForDimension 会去 initDimension，抛而不是返回 null
        if (!DimensionManager.isDimensionRegistered(dim)) {
            return Result.fail("维度 " + dim + " 未注册（可用 /gtchat world list 查看已命名的维度）", dim);
        }

        // 关掉「按需加载」时，先确认已在内存里；否则拒绝，避免意外拉起整个世界
        if (!Config.teleportLoadDimension && DimensionManager.getWorld(dim) == null) {
            return Result.fail("维度 " + dim + " 尚未加载，且 teleport.load-dimension 为 false", dim);
        }

        WorldServer target;
        try {
            // 这一句就是「按需加载」：已加载直接返回，未加载时内部会加载
            target = server.worldServerForDimension(dim);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("[dsmnhchat] 传送失败：加载维度 " + dim + " 出错", t);
            return Result.fail("加载维度 " + dim + " 失败：" + t, dim);
        }
        if (target == null) return Result.fail("维度 " + dim + " 无法加载", dim);

        ChunkCoordinates spawn = spawnOf(target);
        int x = spawn.posX;
        int y = spawn.posY;
        int z = spawn.posZ;

        // 出生点所在区块要先在内存里，setPositionAndUpdate 才不会把玩家丢在虚空
        try {
            target.getChunkProvider().loadChunk(x >> 4, z >> 4);
        } catch (Throwable ignored) {
            // 加载失败不致命，下一步找落脚点时会在原 y 上兜底
        }

        int safeY = safeY(target, x, y, z);
        if (safeY != y) {
            if (Config.debug) {
                HorizonChat.LOG.info("[dsmnhchat] 出生点 " + y + " 不可站立，改到 " + safeY
                    + "（维度 " + dim + "，" + x + "," + z + "）");
            }
            y = safeY;
        }

        try {
            // 骑乘状态跨维度会留下残留实体，先下车
            if (player.ridingEntity != null) player.mountEntity(null);

            // 顺序不能反：先转维度，再定位。反了会把玩家按旧世界的坐标丢进新维度
            if (player.dimension != dim) {
                server.getConfigurationManager().transferPlayerToDimension(player, dim);
            }
            player.setPositionAndUpdate(x + 0.5D, y, z + 0.5D);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("[dsmnhchat] 传送玩家 " + player.getCommandSenderName()
                + " 到维度 " + dim + " 失败", t);
            return Result.fail("传送失败：" + t, dim);
        }

        HorizonChat.LOG.info("[传送] " + player.getCommandSenderName() + " → 维度 " + dim
            + " 出生点 " + x + "," + y + "," + z);
        return Result.success(dim, x, y, z);
    }

    /**
     * 维度出生点。
     *
     * <p>优先用 provider 提供的出生点：原版实现就是读 {@code worldInfo} 的 spawnX/Y/Z，
     * 而某些模组维度会覆写这个方法给出自己的入口位置（例如传送门平台）。
     * provider 抛异常时退回到 {@code worldInfo}，再退回 0,0。
     */
    private static ChunkCoordinates spawnOf(WorldServer world) {
        try {
            ChunkCoordinates c = world.provider.getSpawnPoint();
            if (c != null) return c;
        } catch (Throwable ignored) {}
        try {
            net.minecraft.world.storage.WorldInfo info = world.getWorldInfo();
            if (info != null) {
                return new ChunkCoordinates(info.getSpawnX(), info.getSpawnY(), info.getSpawnZ());
            }
        } catch (Throwable ignored) {}
        return new ChunkCoordinates(0, 0, 0);
    }

    /**
     * 找一个能站住的高度。
     *
     * <p>出生点的 y 是存档里记的值，可能因为地形变动落在方块里、也可能悬在高空。
     * 从给定 y 开始向上找「脚下是固体、脚与头两格是空气」的位置；找不到就原样返回，
     * 由原版的重力与卡位逻辑处理 —— 宁可落得难看，也不要在这里长循环拖住主线程。
     *
     * <p>搜索上限来自 {@code teleport.spawn-search}，为 0 时不做检查。
     */
    private static int safeY(WorldServer world, int x, int y, int z) {
        int limit = Config.teleportSpawnSearch;
        if (limit <= 0) return y;
        try {
            for (int i = 0; i <= limit; i++) {
                int cy = y + i;
                if (cy >= world.getHeight() - 1) break;
                boolean ground = world.getBlock(x, cy - 1, z).isNormalCube();
                boolean feetFree = world.getBlock(x, cy, z).isAir(world, x, cy, z);
                boolean headFree = world.getBlock(x, cy + 1, z).isAir(world, x, cy + 1, z);
                if (ground && feetFree && headFree) return cy;
            }
        } catch (Throwable ignored) {
            // 取方块出错（未加载的区块等）时按原值走
        }
        return y;
    }
}

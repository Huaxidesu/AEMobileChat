package dev.dsmnh.horizon.chat.chat;

import java.util.OptionalInt;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import dev.dsmnh.horizon.chat.HorizonChat;
import dev.dsmnh.horizon.chat.config.Config;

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
            HorizonChat.LOG.warn("[gtnchat] 传送失败：加载维度 " + dim + " 出错", t);
            return Result.fail("加载维度 " + dim + " 失败：" + t, dim);
        }
        if (target == null) return Result.fail("维度 " + dim + " 无法加载", dim);

        if (target.provider == null || target.provider.dimensionId != dim) {
            return Result.fail("无法确认目标维度 " + dim, dim);
        }

        // 模组维度可能使用独立入口，不能以存档中的其他出生点代替。
        ChunkCoordinates spawn;
        try {
            spawn = target.provider.getSpawnPoint();
        } catch (Throwable t) {
            HorizonChat.LOG.warn("[gtnchat] 无法读取维度 " + dim + " 的出生点", t);
            return Result.fail("读取维度 " + dim + " 的出生点失败", dim);
        }
        if (spawn == null) return Result.fail("维度 " + dim + " 未提供出生点", dim);
        int x = spawn.posX;
        int z = spawn.posZ;
        int y = spawn.posY;

        // 即使关闭安全搜索，也必须确认出生点区块已加载且不是占位区块。
        try {
            Chunk chunk = target.getChunkProvider().loadChunk(x >> 4, z >> 4);
            if (chunk == null || !chunk.isChunkLoaded || chunk.isEmpty() || !chunk.isAtLocation(x >> 4, z >> 4)) {
                return Result.fail("维度 " + dim + " 的出生点区块不可用", dim);
            }
        } catch (Throwable t) {
            HorizonChat.LOG.warn("[gtnchat] 无法加载维度 " + dim + " 的出生点区块", t);
            return Result.fail("加载维度 " + dim + " 的出生点区块失败", dim);
        }

        OptionalInt landing;
        try {
            landing = LandingHeight.find(y, target::getHeight, Config.teleportSpawnSearch,
                cy -> canStand(target, x, cy, z));
        } catch (Throwable t) {
            HorizonChat.LOG.warn("[gtnchat] 无法检查维度 " + dim + " 的出生点", t);
            return Result.fail("检查维度 " + dim + " 的出生点失败", dim);
        }
        if (!landing.isPresent()) return Result.fail("维度 " + dim + " 的出生点附近没有安全落点", dim);
        if (Config.debug && landing.getAsInt() != y) {
            HorizonChat.LOG.info("[gtnchat] 出生点 " + y + " 不可站立，改到 " + landing.getAsInt()
                + "（维度 " + dim + "，" + x + "," + z + "）");
        }
        y = landing.getAsInt();

        try {
            // 骑乘状态跨维度会留下残留实体，先下车
            if (player.ridingEntity != null) player.mountEntity(null);

            // 顺序不能反：先转维度，再定位。反了会把玩家按旧世界的坐标丢进新维度
            if (player.dimension != dim) {
                server.getConfigurationManager().transferPlayerToDimension(player, dim);
            }
            player.setPositionAndUpdate(x + 0.5D, y, z + 0.5D);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("[gtnchat] 传送玩家 " + player.getCommandSenderName()
                + " 到维度 " + dim + " 失败", t);
            return Result.fail("传送失败：" + t, dim);
        }

        HorizonChat.LOG.info("[传送] " + player.getCommandSenderName() + " → 维度 " + dim
            + " 出生点 " + x + "," + y + "," + z);
        return Result.success(dim, x, y, z);
    }

    private static boolean canStand(WorldServer world, int x, int y, int z) {
        return world.getBlock(x, y - 1, z).isNormalCube()
            && world.getBlock(x, y, z).isAir(world, x, y, z)
            && world.getBlock(x, y + 1, z).isAir(world, x, y + 1, z);
    }
}

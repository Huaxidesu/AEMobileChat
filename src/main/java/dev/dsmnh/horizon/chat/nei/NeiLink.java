package dev.dsmnh.horizon.chat.nei;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.IChatComponent;

import dev.dsmnh.horizon.chat.HorizonChat;
import dev.dsmnh.horizon.chat.bridge.MobileBridge;
import dev.dsmnh.horizon.chat.chat.ChatFormat;
import dev.dsmnh.horizon.chat.config.Config;
import dev.dsmnh.horizon.chat.relay.ChatRelay;
import dev.dsmnh.horizon.chat.util.MainThread;


/**
 * NEI 物品链接的跨服桥。
 *
 * <p>NEI 的物品链接不是聊天消息：客户端把物品数据发给服务端，服务端生成一个短标识，
 * 把数据推给本服所有客户端，再广播一条带点击动作的聊天。也就是说链接只在「生成它的那台服务器」
 * 上有效 —— 直接把文字转到其它服务器，点开只会提示找不到数据。
 *
 * <p>所以这里做两件事：拦下客户端发往 NEI 的物品数据，随聊天一起转给其它服务器；
 * 接收端把同一份数据推给自己服的客户端，再广播一条指向该数据的链接。
 *
 * <p>NEI 没有对外公开这套数据格式，全部通过反射调用；NEI 缺失或版本不匹配时整体跳过，
 * 不影响普通聊天。
 *
 * <p><b>体积守卫</b>：NEI 会把同一份 NBT 无条件广播给全部在线玩家，数据在 netty 出站编码阶段
 * 才会被写进包，超限时抛出的异常发生在别的线程，逐连接 {@code try/catch} 拦不住，结果是所有
 * 连接一起被断开。因此分享前先按 {@link #MAX_SHARE_BYTES} 的上限序列化一次，超限直接拒绝。
 */
public final class NeiLink {

    /**
     * 单次 NEI 分享允许的最大 NBT 字节数（未压缩），缺省值。
     *
     * <p>依据：历史正常分享（AE2 零件、格雷机器、巫术材料）均小于 1 KB；1.7.10 单包
     * {@code writeShort} 长度前缀的硬上限是 32767。取 8192 相当于正常分享的 8 倍余量，
     * 同时远离物理上限。实际取值来自配置 {@code nei.max-share-bytes}。
     */
    public static final int MAX_SHARE_BYTES = 8192;

    /** 配置下限：小于它的阈值会把正常分享也拒掉。 */
    public static final int MIN_SHARE_BYTES = 1024;

    /** 配置上限：必须远低于 32767，也不得超过跨服单帧上限。 */
    public static final int MAX_SHARE_BYTES_LIMIT = 16384;

    private static boolean checked;
    private static boolean available;

    private static int c2sChatItemLink = -1;
    private static int s2cCacheBookmark = -1;
    private static Constructor<?> packetCtor;
    private static Method mWriteString;
    private static Method mWriteNbt;
    private static Method mSendToPlayer;

    private NeiLink() {}

    public static boolean available() {
        check();
        return available;
    }

    /** 注入是否生效：生效时目标类上会多出本模组的方法。 */
    public static boolean hookApplied() {
        try {
            Class<?> target = Class.forName("codechicken.nei.NEIServerUtils");
            for (java.lang.reflect.Method m : target.getDeclaredMethods()) {
                if (m.getName().contains("gtnchat$")) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** 允许在模组加载完成后重新探测一次，避免初始化顺序导致误判。 */
    public static synchronized void reset() {
        checked = false;
    }

    private static synchronized void check() {
        if (checked) return;
        checked = true;
        try {
            Class<?> c2s = Class.forName("codechicken.nei.PacketIDs$C2S");
            c2sChatItemLink = c2s.getField("SEND_CHAT_ITEM_LINK").getInt(null);

            Class<?> s2c = Class.forName("codechicken.nei.PacketIDs$S2C");
            s2cCacheBookmark = s2c.getField("CACHE_BOOKMARK_DATA").getInt(null);

            Class<?> packet = Class.forName("codechicken.lib.packet.PacketCustom");
            packetCtor = packet.getConstructor(Object.class, int.class);
            mWriteString = packet.getMethod("writeString", String.class);
            mWriteNbt = packet.getMethod("writeNBTTagCompound", NBTTagCompound.class);
            mSendToPlayer = packet.getMethod("sendToPlayer", EntityPlayer.class);
            available = true;
        } catch (Throwable t) {
            available = false;
            HorizonChat.LOG.info("NEI 桥初始化失败，物品链接跨服已关闭: " + t);
        }
    }

    // ------------------------------------------------------------ 体积

    /**
     * 按上限序列化一次 NBT，超过 {@code cap} 立即中止并返回 {@code null}。
     *
     * <p>返回的是<b>未压缩</b>的 NBT 字节数（{@link CompressedStreamTools#write} 只写原始结构，
     * 加 gzip 的是 {@code writeCompressed}），与 {@code PacketBuffer} 里那段「先压缩再写长度前缀」
     * 的口径不同，但作为拒绝阈值更保守：未压缩长度是上界。
     *
     * <p>不自己遍历 NBT 估算：{@code writeUTF} 与字符串长度前缀的计数容易和真实序列化写出
     * 一个字节的差，而这里本来就只序列化一次，超限时提前放弃，开销与一次遍历相同。
     */
    public static byte[] encodeCapped(NBTTagCompound tag, int cap) {
        if (tag == null || cap <= 0) return null;
        BoundedOutput bos = new BoundedOutput(cap);
        try {
            DataOutputStream out = new DataOutputStream(bos);
            CompressedStreamTools.write(tag, out);
            out.flush();
            return bos.toByteArray();
        } catch (BoundedOutput.TooLarge tooLarge) {
            return null;
        } catch (Throwable t) {
            if (Config.debug) HorizonChat.LOG.warn("NEI 物品数据序列化失败", t);
            return null;
        }
    }

    /** 当前生效的上限；{@code 0} 表示守卫关闭。 */
    public static int shareLimit() {
        return Config.neiMaxShareBytes;
    }

    /**
     * 未压缩 NBT 的字节数，不设上限。
     *
     * <p>只给命令回显与排查用；分享路径一律走 {@link #encodeCapped}，避免为了一次判定
     * 先把整份数据完整缓冲出来。
     */
    public static int sizeOf(NBTTagCompound tag) {
        if (tag == null) return 0;
        byte[] bytes = writeNbt(tag);
        return bytes == null ? 0 : bytes.length;
    }

    /** 给命令回显用：把超限判定说清楚，不构造任何 NEI 包。 */
    public static String describeLimit() {
        int limit = Config.neiMaxShareBytes;
        if (limit <= 0) return "未启用（nei.max-share-bytes 为 0）";
        return limit + " 字节（未压缩 NBT），超限的分享会被拒绝";
    }

    /** 写到上限就抛异常中止，不分配超过 {@code cap} 的数组。 */
    private static final class BoundedOutput extends ByteArrayOutputStream {

        private final int cap;

        BoundedOutput(int cap) {
            super(Math.min(cap, 1024));
            this.cap = cap;
        }

        @Override
        public synchronized void write(int b) {
            if (count + 1 > cap) throw new TooLarge();
            super.write(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            if (count + len > cap) throw new TooLarge();
            super.write(b, off, len);
        }

        /**
         * 越界信号。
         *
         * <p>用 {@link RuntimeException} 而不是 {@link IOException}：写入路径上的
         * {@code NBTTagCompound.func_150298_a}、{@code NBTBase.write} 都声明了
         * {@code throws IOException}，非受检异常可以直接穿过，不必在每一层包装里重复声明。
         */
        private static final class TooLarge extends RuntimeException {

            private static final long serialVersionUID = 1L;
        }
    }

    // ------------------------------------------------------------ 本地分享

    /**
     * 本服玩家分享物品时调用（由 Mixin 挂在 NEI 的服务端入口上）。
     *
     * <p>由调用方先完成体积判定并给出序列化结果，这里不再重复序列化。
     */
    public static void onLocalShare(EntityPlayerMP sender, byte[] bytes) {
        if (sender == null || bytes == null) return;
        if (!Config.relayEnabled || !Config.neiEnabled) return;
        int limit = Config.neiMaxShareBytes;
        // 兜底：调用方漏判或配置刚被改成更小的值时，仍然不把超限数据送进跨服帧
        if (limit > 0 && bytes.length > limit) return;

        final String name = sender.getCommandSenderName();
        if (MainThread.isMain()) {
            ChatRelay.forwardNeiItem(name, bytes);
            return;
        }
        MainThread.submit(new Runnable() {

            @Override
            public void run() {
                ChatRelay.forwardNeiItem(name, bytes);
            }
        });
    }

    /** 兼容入口：调用方只有 NBT 时自己按当前上限序列化。 */
    public static void onLocalShare(EntityPlayerMP sender, NBTTagCompound payload) {
        if (sender == null || payload == null) return;
        if (!Config.relayEnabled || !Config.neiEnabled) return;
        int limit = Config.neiMaxShareBytes;
        byte[] bytes = encodeCapped(payload, limit > 0 ? limit : MAX_SHARE_BYTES);
        if (bytes == null) return;
        onLocalShare(sender, bytes);
    }

    /** 在接收端把物品数据推给本服客户端，并广播一条可点击的聊天。 */
    public static void reinject(String player, byte[] payload, String originDisplay) {
        if (!available() || !Config.neiEnabled) return;
        // 解析之前先判长度：异常帧不该触发大数组分配，也不该被广播给全服
        int limit = Config.neiMaxShareBytes;
        if (payload == null) return;
        if (payload.length > MAX_SHARE_BYTES_LIMIT) {
            HorizonChat.LOG.warn("[gtnchat] 跨服 NEI 数据超过上限，已丢弃: player=" + player
                + " bytes=" + payload.length + " limit=" + MAX_SHARE_BYTES_LIMIT);
            return;
        }
        if (limit > 0 && payload.length > limit) {
            HorizonChat.LOG.warn("[gtnchat] 跨服 NEI 数据超过本服上限，已丢弃: player=" + player
                + " bytes=" + payload.length + " limit=" + limit);
            return;
        }
        try {
            NBTTagCompound tag = readNbt(payload);
            if (tag == null) return;

            String id = UUID.randomUUID().toString().substring(0, 8);
            Object custom = packetCtor.newInstance("NEI", s2cCacheBookmark);
            mWriteString.invoke(custom, id);
            mWriteNbt.invoke(custom, tag);

            List<?> players = MinecraftServer.getServer().getConfigurationManager().playerEntityList;
            for (Object o : players) {
                if (!(o instanceof EntityPlayerMP)) continue;
                try {
                    mSendToPlayer.invoke(custom, o);
                } catch (Throwable ignored) {}
            }

            ChatFormat.Ctx ctx = new ChatFormat.Ctx();
            ctx.player = player;
            ctx.server = originDisplay;
            ctx.keepClick = true;
            ctx.item = itemComponent(tag, id);
            IChatComponent line = ChatFormat.render(ctx, Config.neiLayout);
            // 物品名与悬停提示由手机端从组件里还原，这里只补「谁、来自哪台服务器」
            MobileBridge.push(line, player, "", "", originDisplay, true, MobileBridge.KIND_GAME, "");
            MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("转发物品链接失败", t);
        }
    }

    private static IChatComponent itemComponent(NBTTagCompound payload, String id) {
        IChatComponent fallback = new ChatComponentText("[物品]");
        try {
            if (!payload.hasKey("item")) return fallback;
            ItemStack stack = stackFromPayload(payload.getCompoundTag("item"));
            if (stack == null) return fallback;

            ChatComponentText box = new ChatComponentText("[" + stack.getDisplayName() + "]");
            ChatStyle style = new ChatStyle();
            style.setChatClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/nei_bookmark " + id));
            style.setChatHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, tooltip(stack)));
            box.setChatStyle(style);
            return box;
        } catch (Throwable t) {
            return fallback;
        }
    }

    /**
     * 从 payload 的 {@code item} 标签还原物品。
     *
     * <p><b>不能用 {@code ItemStack.loadItemStackFromNBT}</b>：NEI 的 payload 是 StackInfo 格式
     * （{@code strId / Count / Damage / tag}），原版读的是数字 {@code id}，解析出来是 null，
     * 跨服物品链接会退化成 {@code [物品]}。优先走 NEI 自己的 {@code StackInfo.loadFromNBT}，
     * 旧格式再退回原版解析。
     */
    private static ItemStack stackFromPayload(NBTTagCompound itemTag) {
        if (itemTag == null) return null;
        try {
            Class<?> stackInfo = Class.forName("codechicken.nei.recipe.StackInfo");
            Object v = stackInfo.getMethod("loadFromNBT", NBTTagCompound.class).invoke(null, itemTag);
            if (v instanceof ItemStack) return (ItemStack) v;
        } catch (Throwable ignored) {
            // 没装 NEI 或版本不同：退回原版解析
        }
        return ItemStack.loadItemStackFromNBT(itemTag);
    }

    private static IChatComponent tooltip(ItemStack stack) {
        ChatComponentText root = new ChatComponentText("");
        try {
            List<?> lines = stack.getTooltip(null, false);
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) root.appendSibling(new ChatComponentText("\n"));
                Object o = lines.get(i);
                if (o != null) root.appendSibling(new ChatComponentText(String.valueOf(o)));
            }
        } catch (Throwable ignored) {}
        return root;
    }

    private static NBTTagCompound readNbt(byte[] data) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            return CompressedStreamTools.read(in);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 调试用：把 NBT 序列化回去，便于日志比对。不设上限，调用方自行判断用途。 */
    public static byte[] writeNbt(NBTTagCompound tag) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            CompressedStreamTools.write(tag, new DataOutputStream(bos));
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }
}

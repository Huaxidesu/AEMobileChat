package com.dsmnh.mobile.chat.relay;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.S3FPacketCustomPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Achievement;
import net.minecraft.stats.AchievementList;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;

import com.dsmnh.mobile.chat.HorizonChat;
import com.dsmnh.mobile.chat.bridge.MobileBridge;
import com.dsmnh.mobile.chat.chat.ChatFormat;
import com.dsmnh.mobile.chat.chat.ChatHeads;
import com.dsmnh.mobile.chat.chat.McText;
import com.dsmnh.mobile.chat.chat.TeamInfo;
import com.dsmnh.mobile.chat.chat.VoltageInfo;
import com.dsmnh.mobile.chat.chat.WorldNames;
import com.dsmnh.mobile.chat.config.Config;
import com.dsmnh.mobile.chat.config.Rule;
import com.dsmnh.mobile.chat.nei.NeiLink;
import com.dsmnh.mobile.chat.net.Caps;
import com.dsmnh.mobile.chat.net.ChatNet;
import com.dsmnh.mobile.chat.net.Clients;
import com.dsmnh.mobile.chat.util.MainThread;
import com.dsmnh.mobile.chat.util.Reflect;

/**
 * 跨服消息的编解码与收发。
 *
 * <p>传输走代理自带的 {@code BungeeCord} 通道的 {@code Forward} 子通道：后端把消息写给代理，
 * 代理转发给同一网络内的其它后端，接收端在自己的通道上收到。代理端不需要装任何东西。
 *
 * <p>帧里带来源标识和消息序号：来源标识用来丢弃回环到达的本服消息，序号用于后备去重。
 * 协议版本不一致的帧直接丢弃，避免两代版本共存时出现无法识别的字段。
 *
 * <p><b>接收端的着色规则</b>（区分「这条是不是本服发生的」）：
 * <ul>
 *   <li><b>玩家聊天</b>：整条灰化，见 {@link ChatFormat#grayOut}。不额外加来源前缀 ——
 *       行首的 {@code {server}} 片段本来就显示来源服名，灰化后已经能区分；</li>
 *   <li><b>系统播报</b>：统一渲染成 {@code §8[来源服] §7正文}，带来源前缀；</li>
 *   <li><b>成就</b>：用本服的成就模板渲染，不灰化（它本来就是一条中性公告）。</li>
 * </ul>
 */
public final class ChatRelay {

    public static final byte TYPE_CHAT = 1;
    public static final byte TYPE_ACHIEVEMENT = 2;
    public static final byte TYPE_NEI = 3;
    public static final byte TYPE_HELLO = 4;
    public static final byte TYPE_REPORT = 5;
    /** 手机端（AEMobile App）发的聊天：它不走 {@code ServerChatEvent}，要单独一帧 */
    public static final byte TYPE_APP = 6;
    /**
     * 客户端收到握手后的回执：证明这个玩家的客户端装了本模组。
     *
     * <p>服务端本来只知道「有人上报过成就」，那要等玩家真的拿到成就才知道。
     * 有了这条回执，AEMobile 才能判断「这台客户端能不能自己播成就」——
     * 不能的话由它自己发，否则手机端一条成就都收不到（客户端没装本模组时就是这样）。
     */
    public static final byte TYPE_CLIENT_READY = 7;
    /**
     * 通用系统播报：BanItem 没收、管理操作、高频红石、核爆、控制台与 RCON 的 {@code say}、
     * 玩家进出子服等。
     *
     * <p>这些播报分散在 Bukkit 插件（BanItem / HorizonAdminMonitor / NeverLag）与 Forge 模组
     * （EZNuclear）里，它们之间没有可用的公共接口 —— Crucible 虽是混合端，但插件与模组的
     * 类加载器隔离。因此由各来源在自己的公开播报入口调用本模组的发布方法，统一走这一帧。
     *
     * <p>载荷只有一段纯文本：接收端重新渲染成「灰色 + 来源服前缀」，不携带发送端的样式，
     * 各服的聊天风格因此各自一致。
     */
    public static final byte TYPE_BROADCAST = 8;

    private static final byte[] MAGIC = { 'G', 'T', 'C', '1' };
    /**
     * 跨服单帧上限。
     *
     * <p><b>硬上限 32767</b>：{@link #send} 用 {@code DataOutputStream.writeShort} 写长度前缀，
     * 超过 32767 写出去的是截断值（不抛异常），对端立刻解析错位 —— 比直接丢弃更难查。
     * 再扣掉 Forward / ALL / channel 三处 {@code writeUTF} 的头部开销（约 20 字节），
     * 这里取 30000，留 2.7 KB 余量。<b>不要调高。</b>
     *
     * <p>注意两层长度语义不同：外层 {@code writeShort}（16 位）限整帧，
     * {@link Out#writeBytes} 内层用 {@code writeInt}（32 位）限单个载荷。
     */
    private static final int MAX_RELAY_FRAME = 30000;
    /** NEI 载荷上限，与 {@link NeiLink#MAX_SHARE_BYTES_LIMIT} 同源，避免两处漂移。 */
    private static final int NEI_PAYLOAD_LIMIT = NeiLink.MAX_SHARE_BYTES_LIMIT;
    private static final long REPORT_INTERVAL_MS = 3000L;

    private static final Map<Long, Boolean> SEEN = new LinkedHashMap<Long, Boolean>(256, 0.75f, false) {

        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Boolean> eldest) {
            return size() > 512;
        }
    };

    private static final Map<String, Long> LAST_REPORT = new HashMap<String, Long>();

    private ChatRelay() {}

    // ------------------------------------------------------------------ 发送

    /**
     * 把一条系统播报发给其它子服。
     *
     * <p>供 Bukkit 插件与其它 Forge 模组调用：它们在各自的公开播报入口调一次，
     * 本服照常显示，其它服收到灰色副本。**必须在主线程调用**（`send` 要用玩家连接做载体）。
     *
     * <p>不做前缀白名单过滤 —— 调用方已经明确表示「这是一条要公开的播报」，
     * 在这里再按文本猜一次只会漏掉改过文案的播报。噪音控制在调用方。
     *
     * <p><b>播报固定走 BungeeCord 的自定义通道，与 {@code relay.sink} 取值无关。</b>
     * 节点平面（{@code chat.relay}）只承载玩家公屏，载荷是契约固定的四字段加队伍尾部；
     * 播报没有玩家的 UUID、也没有正文之外的语义可放，因此这里始终写一帧 {@code Forward}，
     * 不经过 {@link #selectSink}/{@link ChatSink}。这样播报同步不必改动节点平面契约。
     *
     * @param text 纯文本（可含 {@code §} 颜色码，接收端会统一去掉）
     */
    public static void forwardBroadcast(String text) {
        if (!Config.relayEnabled || !Config.broadcastEnabled) return;
        String body = ChatFormat.sanitize(text);
        if (body.isEmpty()) return;
        // MCDR 的保存/重启播报每台子服各自播一遍，跨服会变成双份刷屏。
        // 这类事件与别服无关，判定为「本机事件」时不转发（本服仍由调用方自己显示）。
        if (isLocalOnlyBroadcast(body)) {
            if (Config.debug) HorizonChat.LOG.info("跨服播报按前缀跳过（本机事件）: " + body);
            return;
        }
        if (body.length() > Config.broadcastMaxLength) {
            body = body.substring(0, Config.broadcastMaxLength);
        }
        try {
            Out out = new Out(TYPE_BROADCAST);
            out.writeUtf(body);
            send(out, null);
            if (Config.debug) HorizonChat.LOG.info("跨服播报已发出: " + body);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("跨服播报发送失败", t);
        }
    }

    /**
     * 这条播报是否属于「只在本服显示」。
     *
     * <p>匹配前先用 {@link McText#plain} 去掉颜色码：MCDR 会在文案前拼 {@code §6} / {@code §e}
     * 之类的码（{@code plugin.py} 的 {@code _deliver}），不剥掉就永远匹配不上前缀。
     *
     * <p>只按 {@code startsWith} 判前缀，不做包含匹配 —— 播报正文里可能引用这些词，
     * 用包含判断会把正常播报吞掉。前缀表为空表示不过滤。
     */
    public static boolean isLocalOnlyBroadcast(String text) {
        if (text == null || text.isEmpty()) return false;
        java.util.List<String> prefixes = Config.broadcastLocalPrefixes;
        if (prefixes == null || prefixes.isEmpty()) return false;
        String plain = McText.plain(text).trim();
        for (String prefix : prefixes) {
            if (!prefix.isEmpty() && plain.startsWith(prefix)) return true;
        }
        return false;
    }

    /**
     * 把一条玩家公屏投递到对外通道。
     *
     * <p>通道按 {@code relay.sink} 选择：{@code auto} 优先节点平面，节点未就绪时回退
     * BungeeCord 的 {@code Forward} 子通道；{@code horizon} 只走节点平面；{@code forward}
     * 只写 {@code Forward} 帧。构造与渲染在主线程完成，节点平面的 REQ 另起线程。
     *
     * <p>两条通道的载荷形态不同：节点平面是 {@code chat.relay} 的四字段加队伍尾部与跨服渲染信息
     * （见 {@link RelayMessage}），所以不需要构造二进制帧；{@code Forward} 走旧 GTC 帧，
     * 队伍、世界标识、维度、电压都只在帧尾追加，旧接收端读不到就按缺失处理。
     * 两条通道的世界、维度与电压都在主线程取好，投递线程只做网络等待。
     */
    public static void forwardChat(EntityPlayerMP sender, String message, String ruleName) {
        if (!Config.relayEnabled) return;
        final ChatSink sink = selectSink(sender);
        if (sink == null) return;
        try {
            // 队伍信息每帧只查一次（TeamInfo 自带 5 秒缓存），节点平面载荷与 GTC 帧共用
            final TeamInfo.Info team = TeamInfo.of(sender);
            RelayMessage payload = RelayMessage.publicMessage(
                sender.getUniqueID().toString(), message, Config.serverDisplay,
                team == null ? "" : team.name, team == null ? "" : team.color,
                team == null ? "" : team.source);
            // 节点平面 1.6.7 尾部三项：GTC 帧那边由 buildGtcChatFrame 各自写入，
            // 这里补在载荷上，取不到的项不进载荷（参见 HorizonNodeChatSink.withFacts）
            if (!sink.needsGtcFrame()) payload = HorizonNodeChatSink.withFacts(payload, sender);
            final RelayMessage msg = payload;
            final byte[] frame = sink.needsGtcFrame()
                ? buildGtcChatFrame(sender, message, ruleName, team) : null;
            if (sink.needsGtcFrame() && frame == null) return;
            if (sink.async()) {
                // 节点平面 REQ 等待后端响应，必须移出主线程，避免阻塞服务器 tick
                new Thread(new Runnable() {

                    @Override
                    public void run() {
                        deliver(sink, msg, frame);
                    }
                }, "dsmnhchat-relay").start();
            } else {
                deliver(sink, msg, frame);
            }
        } catch (Throwable t) {
            HorizonChat.LOG.warn("跨服聊天发送失败（通道 " + sink.name() + "）", t);
        }
    }

    private static void deliver(ChatSink sink, RelayMessage msg, byte[] frame) {
        try {
            sink.deliver(msg, frame);
            if (Config.debug) {
                HorizonChat.LOG.info("公屏对外投递完成: 通道=" + sink.name() + " 载荷=" + msg.toJson());
            }
        } catch (Throwable t) {
            HorizonChat.LOG.warn("公屏对外投递失败（通道 " + sink.name() + "）", t);
        }
    }

    /** 构造旧 GTC 公屏帧并登记本地去重，供 Forward 通道使用。 */
    private static byte[] buildGtcChatFrame(EntityPlayerMP sender, String message, String ruleName,
                                             TeamInfo.Info team) throws Exception {
        Out out = new Out(TYPE_CHAT);
        out.writeUtf(sender.getCommandSenderName());
        out.writeUtf(ChatFormat.worldName(sender));
        out.writeUtf(message);
        out.writeUtf(ruleName == null ? "" : ruleName);
        // 团队信息跟在后面：旧版本没有这三个字段，接收端按剩余字节判断
        out.writeUtf(team == null ? "" : team.name);
        out.writeUtf(team == null ? "" : team.desc);
        out.writeUtf(team == null ? "" : team.rank);
        // 队伍颜色是最后加的（1.1.0）：旧接收端读到 EOF 就按缺失处理，不会解析失败
        out.writeUtf(team == null ? "" : team.color);
        // 1.4.2 追加：世界标识、维度、电压。接收端拼名字与世界的悬停时用得到，
        // 同样只在尾部追加，旧接收端读不到就忽略。
        out.writeUtf(WorldNames.ofId(sender));
        out.writeUtf(String.valueOf(sender.worldObj.provider.dimensionId));
        out.writeUtf(VoltageInfo.label(sender.getUniqueID()));
        byte[] frame = out.toByteArray();
        if (frame.length > MAX_RELAY_FRAME) {
            HorizonChat.LOG.warn("跨服帧超过上限，已丢弃: " + frame.length);
            return null;
        }
        markSeen(out.id);
        return frame;
    }

    /**
     * 把手机端（AEMobile App）发的一条聊天发给其它服务器。
     *
     * <p>手机端的消息由 AEMobile 自己广播，**不经过 {@code ServerChatEvent}**，
     * 所以 {@link #forwardChat} 收不到它 —— 群组服里手机端说的话只有它连的那台子服能看到。
     * AEMobile 广播后会反射调用本方法补上（见 AEMobile 的 {@code net/GtnChatBridge}）。
     *
     * <p>必须在主线程调用。没有在线玩家可以当载体时不转发：代理的 {@code Forward} 通道
     * 要靠一条玩家连接才写得出去。
     */
    public static void forwardAppChat(String name, String text) {
        if (!Config.relayEnabled) return;
        if (name == null || name.isEmpty() || text == null || text.isEmpty()) return;
        try {
            Out out = new Out(TYPE_APP);
            out.writeUtf(name);
            out.writeUtf(text);
            send(out, null);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("跨服手机端聊天发送失败", t);
        }
    }

    public static void forwardAchievement(String player, String achievement) {
        if (!Config.relayEnabled || !Config.achievementEnabled) return;
        try {
            Out out = new Out(TYPE_ACHIEVEMENT);
            out.writeUtf(player);
            out.writeUtf(achievement);
            send(out, null);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("跨服成就发送失败", t);
        }
    }

    public static void forwardNeiItem(String player, byte[] payload) {
        if (!Config.relayEnabled || !Config.neiEnabled || payload == null) return;
        // 先判长度再构造帧：超限的载荷本来就会在 send 里被丢弃，
        // 提前判断可以少一次整帧缓冲与一次 GC 压力
        if (payload.length > NEI_PAYLOAD_LIMIT) {
            HorizonChat.LOG.warn("[dsmnhchat] NEI 跨服帧超限，已丢弃: player=" + player
                + " bytes=" + payload.length + " limit=" + NEI_PAYLOAD_LIMIT);
            return;
        }
        try {
            Out out = new Out(TYPE_NEI);
            out.writeUtf(player);
            out.writeBytes(payload);
            send(out, null);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("跨服物品链接发送失败", t);
        }
    }

    /**
     * 进服握手：告诉客户端服务端装了本模组、能提供哪些能力、最低接受哪个协议版本。
     *
     * <p>帧长从 6 字节变成 8 字节（1.2.0），但<b>协议号未变更</b>：旧客户端的
     * {@code ClientNet.handle} 只读前 6 个字节，多出来的两字节按不存在处理，
     * 行为和升级前一模一样。这就是「加字段不用抬版本」的典型写法 —— 只往后追加。
     */
    public static void sendHello(EntityPlayerMP player) {
        byte[] frame = new byte[] { 'G', 'T', 'C', '1', (byte) Config.relayProtocol, TYPE_HELLO,
            (byte) serverCaps(), (byte) Config.relayMinProtocol };
        ChatNet.sendToPlayer(player, frame);
    }

    /** 本服能提供的能力，见 {@link Caps}。握手帧与 {@code /gtchat status} 共用同一份口径。 */
    public static int serverCaps() {
        int caps = 0;
        if (Config.chatHeads != Config.CHAT_HEADS_OFF) caps |= Caps.S_HEADS_PAD;
        if (Config.relayEnabled) caps |= Caps.S_RELAY;
        if (Config.achievementEnabled) caps |= Caps.S_ACH;
        if (Config.neiEnabled && NeiLink.available()) caps |= Caps.S_NEI;
        if (MobileBridge.enabled()) caps |= Caps.S_APP;
        return caps;
    }

    /** 成就、物品链接、手机端消息与系统播报仍走旧 Forward 通道，不纳入 {@code chat.relay} 的范围。 */
    private static void send(Out out, EntityPlayerMP preferred) throws Exception {
        byte[] frame = out.toByteArray();
        if (frame.length > MAX_RELAY_FRAME) {
            HorizonChat.LOG.warn("跨服帧超过上限，已丢弃: type=" + out.type + " bytes=" + frame.length
                + " limit=" + MAX_RELAY_FRAME);
            return;
        }
        markSeen(out.id);
        writeForward(frame, preferred, out.type);
    }

    /** 把旧 GTC 帧写入 BungeeCord 的 Forward 子通道；接收端始终由 ChatNet 分发。 */
    static void writeForward(byte[] frame, EntityPlayerMP preferred, int type) {
        EntityPlayerMP carrier = preferred != null ? preferred : anyOnline();
        if (carrier == null) return;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(frame.length + 32);
            DataOutputStream dos = new DataOutputStream(bos);
            dos.writeUTF("Forward");
            dos.writeUTF("ALL");
            dos.writeUTF(Config.relayChannel);
            dos.writeShort(frame.length);
            dos.write(frame);
            dos.flush();

            carrier.playerNetServerHandler.sendPacket(new S3FPacketCustomPayload("BungeeCord", bos.toByteArray()));
            if (Config.debug) HorizonChat.LOG.info("跨服帧已交给代理: type=" + type + " bytes=" + frame.length);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("写入代理通道失败", t);
        }
    }

    // ------------------------------------------------------------ 对外投递通道选择

    private static volatile String activeSink = "未初始化";
    private static volatile boolean fallbackLogged;
    private static volatile boolean horizonOwnerLogged;

    /** 按 relay.sink 选择通道：auto 优先节点平面，节点未就绪时回退 Forward。 */
    private static ChatSink selectSink(EntityPlayerMP carrier) {
        String mode = Config.relaySink;
        if ("forward".equals(mode)) {
            activeSink = "bungee-forward（配置指定）";
            return new LegacyForwardSink(carrier);
        }
        HorizonNodeChatSink horizon = HorizonNodeChatSink.detect();
        if (horizon != null && horizon.available()) {
            activeSink = "horizon-node（chat.relay）";
            if (!horizonOwnerLogged) {
                horizonOwnerLogged = true;
                // 本模组会取消 ServerChatEvent，ModServer 的公屏上报因此不会触发，节点平面由本模组独占
                HorizonChat.LOG.info("公屏对外投递走节点平面（chat.relay）；"
                    + "同服 HorizonModServer 的上报在事件取消后不再触发，不会重复投递");
            }
            return horizon;
        }
        if ("horizon".equals(mode)) {
            activeSink = "horizon-node（不可用）";
            HorizonChat.LOG.warn("已指定节点平面投递，但同服节点连接未就绪，本条公屏不对外投递");
            return null;
        }
        activeSink = "bungee-forward（回退）";
        if (!fallbackLogged) {
            fallbackLogged = true;
            HorizonChat.LOG.info("未检测到可用的同服节点连接，公屏对外投递回退至 BungeeCord Forward 通道");
        }
        return new LegacyForwardSink(carrier);
    }

    /** 当前生效的对外投递通道，供 /gtchat status 显示。 */
    public static String activeSinkName() {
        return activeSink;
    }

    private static EntityPlayerMP anyOnline() {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return null;
        List<?> players = server.getConfigurationManager().playerEntityList;
        for (Object o : players) {
            if (o instanceof EntityPlayerMP) return (EntityPlayerMP) o;
        }
        return null;
    }

    // ------------------------------------------------------------------ 接收

    /** 由网络通道调用，可能在任何线程；渲染和广播一律排到主线程。 */
    public static void handle(byte[] data, EntityPlayerMP sender) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            for (byte b : MAGIC) {
                if (in.readByte() != b) return;
            }
            int protocol = in.readUnsignedByte();
            byte type = in.readByte();
            // 接受 [最低可读版本, 自己的版本] 区间，不再要求严格相等：
            // 服务端升了功能、客户端没跟着升级时，旧帧照样能读 ——
            // 因为所有后加的字段都只在尾部追加，读不到就按默认值处理（见 handleChat）。
            if (protocol < Config.relayMinProtocol || protocol > Config.relayProtocol) {
                if (Config.debug) {
                    HorizonChat.LOG.info(
                        "协议版本不在接受区间 [" + Config.relayMinProtocol + ", " + Config.relayProtocol + "]，丢弃: " + protocol);
                }
                return;
            }
            if (type == TYPE_REPORT) {
                handleReport(in, sender);
                return;
            }
            if (type == TYPE_CLIENT_READY) {
                // 1.1.2 起帧尾带能力位；1.2.0 起扩成两个字节（低字节在前）。
                // 更旧的客户端一个字节都不带，读到 EOF 就是 0。
                markClientMod(sender, protocol, readCaps(in));
                return;
            }
            if (type == TYPE_HELLO) return;

            String originId = in.readUTF();
            String originDisplay = in.readUTF();
            long id = in.readLong();

            // 回环判定只靠帧序号：代理的 Forward/ALL 会把消息也投回发送方，
            // 而本服发出的序号在 send() 里就已经登记过，这里一定命中。
            //
            // 不能用「来源 id 等于本服 id」判回环：那样两台 `server.id` 写重了的服务器
            // 会互相把对端消息当回声丢掉，表现为跨服聊天完全不通，且没有任何报错线索
            // （2026-12-02 双服实测就是这个现象，两台都写成 mgl）。
            if (alreadySeen(id)) return;
            markSeen(id);
            if (originId.equals(Config.serverId)) {
                // 能走到这里说明序号是新的，即帧不是本服发的 —— 另一台服用了相同的 id。
                warnDuplicateId(originId);
            }

            switch (type) {
                case TYPE_CHAT:
                    handleChat(in, originDisplay);
                    break;
                case TYPE_ACHIEVEMENT:
                    handleAchievement(in);
                    break;
                case TYPE_NEI:
                    handleNei(in, originDisplay);
                    break;
                case TYPE_APP:
                    handleApp(in, originDisplay);
                    break;
                case TYPE_BROADCAST:
                    handleBroadcast(in, originDisplay);
                    break;
                default:
                    break;
            }
        } catch (Throwable t) {
            if (Config.debug) HorizonChat.LOG.warn("跨服帧解析失败", t);
        }
    }

    private static void handleChat(DataInputStream in, String originDisplay) throws Exception {
        final String sender = in.readUTF();
        final String world = in.readUTF();
        final String message = in.readUTF();
        final String ruleName = in.readUTF();
        // 团队三项是后加的：旧版本发的帧到这里就结束了，读不到就按缺失处理。
        // 不用 available() 判断 —— 在 Thermos 上它不可靠，会一直返回 0。
        String t0 = "", t1 = "", t2 = "", t3 = "";
        try {
            t0 = in.readUTF();
            t1 = in.readUTF();
            t2 = in.readUTF();
            t3 = in.readUTF();
        } catch (java.io.EOFException ignored) {
        }
        final String team = t0;
        final String teamDesc = t1;
        final String teamRank = t2;
        // 队伍颜色（1.1.0）：不传的话手机端那条消息的名字会从队伍色掉回白色，
        // 和本服聊天的样子对不上 —— 跨服消息最容易看出这个不一致
        final String teamColor = t3;
        // 1.4.2 追加：世界标识、维度、电压。旧发送端没有这三段，读不到就留空。
        String w0 = "", w1 = "", w2 = "";
        try {
            w0 = in.readUTF();
            w1 = in.readUTF();
            w2 = in.readUTF();
        } catch (java.io.EOFException ignored) {
        }
        final String worldId = w0;
        final String worldDim = w1;
        final String voltage = w2;

        // 控制台留一条带来源的记录：sendChatMsg 那条只有渲染后的文本，
        // 服主查阅日志时不易确认消息来自哪台服务器
        if (Config.relayLog) {
            HorizonChat.LOG.info("[跨服] " + originDisplay + " → " + Config.serverDisplay
                + ": <" + sender + "> " + ChatFormat.sanitize(message));
        }

        MainThread.submit(new Runnable() {

            @Override
            public void run() {
                ChatFormat.Ctx ctx = new ChatFormat.Ctx();
                ctx.player = sender;
                ctx.world = world;
                // 世界标识与维度：悬停里「维度标识」之前一直是空的，就是因为没传这两个字段
                ctx.worldId = worldId;
                ctx.worldDim = worldDim;
                ctx.voltage = voltage;
                ctx.server = originDisplay;
                ctx.message = message;
                ctx.keepClick = Config.relayKeepClick;
                ctx.team = team;
                ctx.teamDesc = teamDesc;
                ctx.teamRank = teamRank;
                // 队伍颜色必须一起还原，否则跨服消息里的名字会掉回默认青色，
                // 与本服同一个人在聊天里的颜色对不上 —— 一眼就能看出「这条是从别的服来的」。
                ctx.teamColor = teamColor;
                IChatComponent line = renderRemote(ctx, ruleName);
                // 手机端据此把消息归到玩家气泡，并标注来自哪台服务器。
                // 传的是灰化后的同一个对象：手机端按对象身份认领这次广播，
                // 换了对象或原地修改都会让两侧配色对不上。
                MobileBridge.push(line, sender, world, message, originDisplay, true, MobileBridge.KIND_GAME,
                    team, teamColor);
                MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
            }
        });
    }

    private static void handleAchievement(DataInputStream in) throws Exception {
        final String player = in.readUTF();
        final String achievement = in.readUTF();
        if (!Config.achievementEnabled) return;
        MainThread.submit(new Runnable() {

            @Override
            public void run() {
                ChatFormat.Ctx ctx = new ChatFormat.Ctx();
                ctx.player = player;
                ctx.server = Config.serverDisplay;
                IChatComponent line = ChatFormat.render(ctx, Config.achievementLayout.replace("{achievement}", achievement));
                MobileBridge.push(line, player, "", achievement, Config.serverDisplay, false, MobileBridge.KIND_ACHIEVEMENT);
                MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
            }
        });
    }

    /**
     * 接收其它子服转发过来的手机端聊天。
     *
     * <p>游戏内渲染成 {@code [来源服][AEMobile][名字] 正文}，与 AEMobile 在本服的样式一致，
     * 这样服主可直接确认该条并非游戏内输入。手机端只收正文：组件里那些前缀
     * 手机端会自己拼，重复传过去会显示成「名字: [天空树][AEMobile][名字] 正文」。
     */
    private static void handleApp(DataInputStream in, String originDisplay) throws Exception {
        final String name = in.readUTF();
        final String text = in.readUTF();
        if (Config.relayLog) {
            HorizonChat.LOG.info("[跨服] " + originDisplay + " → " + Config.serverDisplay
                + ": <" + name + ">(手机) " + ChatFormat.sanitize(text));
        }
        MainThread.submit(new Runnable() {

            @Override
            public void run() {
                IChatComponent line = renderAppLine(originDisplay, name, text);
                MobileBridge.push(line, name, "", text, originDisplay, true, MobileBridge.KIND_APP, "");
                MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
            }
        });
    }

    /** 手机端消息在其它服务器上的显示样式，颜色与 AEMobile 本服广播保持一致 */
    private static IChatComponent renderAppLine(String originDisplay, String name, String text) {
        ChatComponentText head = new ChatComponentText("[" + originDisplay + "]");
        head.getChatStyle().setColor(EnumChatFormatting.GOLD);

        ChatComponentText tag = new ChatComponentText("[AEMobile]");
        tag.getChatStyle().setColor(EnumChatFormatting.GRAY);
        head.appendSibling(tag);

        ChatComponentText who = new ChatComponentText("[" + name + "] ");
        who.getChatStyle().setColor(EnumChatFormatting.AQUA);
        head.appendSibling(who);

        ChatComponentText body = new ChatComponentText(ChatFormat.sanitize(text));
        body.getChatStyle().setColor(EnumChatFormatting.WHITE);
        head.appendSibling(body);
        return head;
    }

    /**
     * 接收其它子服转发过来的系统播报。
     *
     * <p>渲染成「深灰来源服前缀 + 灰色正文」：整条灰化是为了让玩家一眼分清
     * 这是别服发生的事，与本服播报区分开。正文里的颜色码一律清掉 ——
     * 保留发送端的配色会让远端消息看起来像本服的，反而更难分辨。
     */
    private static void handleBroadcast(DataInputStream in, String originDisplay) throws Exception {
        final String text = in.readUTF();
        if (Config.relayLog) {
            HorizonChat.LOG.info("[跨服播报] " + originDisplay + " → " + Config.serverDisplay + ": " + text);
        }
        MainThread.submit(new Runnable() {

            @Override
            public void run() {
                MinecraftServer.getServer().getConfigurationManager().sendChatMsg(renderBroadcast(originDisplay, text));
            }
        });
    }

    /**
     * 远端播报的显示样式：{@code §8[来源服] §7正文}。
     *
     * <p>来源服用深灰、正文用浅灰，两者都不带发送端的任何颜色码，
     * 因此不管原播报是金色警告还是红色警报，到了别服都统一成灰的。
     */
    private static IChatComponent renderBroadcast(String originDisplay, String text) {
        ChatComponentText head = new ChatComponentText("[" + originDisplay + "] ");
        head.getChatStyle().setColor(EnumChatFormatting.DARK_GRAY);

        ChatComponentText body = new ChatComponentText(stripColors(text));
        body.getChatStyle().setColor(EnumChatFormatting.GRAY);
        head.appendSibling(body);
        return head;
    }

    /** 去掉 {@code §x} 颜色码，只留可见文本。 */
    private static String stripColors(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00a7' && i + 1 < s.length()) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static void handleNei(DataInputStream in, String originDisplay) throws Exception {
        final String player = in.readUTF();
        // 先校验再分配：异常帧的 int 长度可以让下一行的 new 直接吃掉整个堆
        final int len = in.readInt();
        if (len < 0 || len > NEI_PAYLOAD_LIMIT) {
            HorizonChat.LOG.warn("[dsmnhchat] 跨服 NEI 帧长度异常，已丢弃: player=" + player
                + " bytes=" + len + " limit=" + NEI_PAYLOAD_LIMIT);
            return;
        }
        final byte[] payload = new byte[len];
        in.readFully(payload);
        if (!Config.neiEnabled) return;
        MainThread.submit(new Runnable() {

            @Override
            public void run() {
                NeiLink.reinject(player, payload, originDisplay);
            }
        });
    }

    /** 客户端上报的成就。发送者以连接为准，帧里不带名字，避免伪造。 */
    private static void handleReport(DataInputStream in, EntityPlayerMP sender) throws Exception {
        final String statId = in.readUTF();
        String localized = in.readUTF();
        if (sender == null || !Config.achievementEnabled) return;

        String key = sender.getCommandSenderName();
        long now = System.currentTimeMillis();
        Long last = LAST_REPORT.get(key);
        if (last != null && now - last < REPORT_INTERVAL_MS) return;
        LAST_REPORT.put(key, now);

        final String name = localized != null && !localized.isEmpty() ? localized : resolveAchievement(statId);
        if (name == null || name.isEmpty()) return;
        final String player = key;

        MainThread.submit(new Runnable() {

            @Override
            public void run() {
                ChatFormat.Ctx ctx = new ChatFormat.Ctx();
                ctx.player = player;
                ctx.server = Config.serverDisplay;
                IChatComponent line = ChatFormat.render(ctx, Config.achievementLayout.replace("{achievement}", name));
                MobileBridge.push(line, player, "", name, Config.serverDisplay, false, MobileBridge.KIND_ACHIEVEMENT);
                MinecraftServer.getServer().getConfigurationManager().sendChatMsg(line);
                forwardAchievement(player, name);
            }
        });
    }

    private static String resolveAchievement(String statId) {
        if (statId == null) return "";
        for (Object o : AchievementList.achievementList) {
            if (!(o instanceof Achievement)) continue;
            Achievement a = (Achievement) o;
            if (statId.equals(a.statId)) {
                String name = Reflect.statName(a);
                if (!name.isEmpty()) return name;
                break;
            }
        }
        return statId.replaceFirst("^achievement\\.", "");
    }

    // ------------------------------------------------------------ 客户端是否装了本模组

    /** 收到客户端回执：记下「这个玩家的客户端装了本模组」，以及它的版本和能力。 */
    private static void markClientMod(EntityPlayerMP sender, int protocol, int caps) {
        if (sender == null) return;
        String name = sender.getCommandSenderName();
        Clients.put(name, protocol, caps);
        // 客户端同时上报「名字前是否绘制头像」，服务端据此决定聊天要不要给名字留边
        ChatHeads.report(name, caps);
        if (Config.debug) {
            HorizonChat.LOG.info("客户端回执：" + name + " 协议 " + protocol + "（本服 " + Config.relayProtocol
                + "），能力 " + Caps.describeClient(caps));
        }
    }

    /** 读最多两个字节的能力位，缺失的按 0 补（旧客户端只发过一个，更旧的没发过）。 */
    private static int readCaps(DataInputStream in) {
        int caps;
        try {
            caps = in.readUnsignedByte();
        } catch (java.io.IOException old) {
            return 0;
        }
        try {
            caps |= in.readUnsignedByte() << 8;
        } catch (java.io.IOException old) {
        }
        return caps;
    }

    /** 玩家退出时清除，避免同名重进（离线模式换人）时沿用上一个玩家的状态 */
    public static void clearClientMod(String player) {
        Clients.remove(player);
    }

    /**
     * 这个玩家的客户端是否安装本模组（成就公告靠客户端上报，只有装了才播得出来）。
     *
     * <p>给 AEMobile 反射调用，决定本地成就由谁发：
     * <ul>
     *   <li>{@code 1} —— 客户端装了，本模组会播，手机端让路；</li>
     *   <li>{@code 0} —— 客户端没装（或没有回执），手机端自己发；</li>
     *   <li>{@code -1} —— 未知：旧版本本模组没有回执机制，保持「让路」的旧行为。</li>
     * </ul>
     */
    public static int clientModPresent(String player) {
        if (player == null || player.isEmpty()) return -1;
        return Clients.present(player) ? 1 : 0;
    }

    private static Rule rule(String name) {
        for (Rule r : Config.rules) {
            if (r.name.equals(name)) return r;
        }
        return Config.rules.isEmpty() ? null : Config.rules.get(Config.rules.size() - 1);
    }

    // ------------------------------------------------------------------ 调试

    /**
     * 跨服玩家聊天的接收端渲染：按发送端的规则渲好，再按开关整条灰化。
     *
     * <p>生产路径（{@link #handleChat}）与测试路径（{@link #renderRemoteDebug}）
     * 都只走这一个入口 —— 早先测试单独手渲过一次，结果接收端的着色改动在测试里看不见，
     * 这正是「灰化」长期以为已实现、实际却没生效的原因。渲染决策只能有一处。
     */
    private static IChatComponent renderRemote(ChatFormat.Ctx ctx, String ruleName) {
        IChatComponent line = ChatFormat.render(ctx, rule(ruleName));
        // 必须压在渲染之后：发送端的规则写的是金色括号、队伍色名字、管理员红名，
        // 只覆盖行首那一小段没有用，后面的颜色码会把整行重新上色。
        // 开关只作用在接收端，本服聊天走 HorizonChat 的渲染路径，不受影响。
        if (Config.relayGrayRemote) line = ChatFormat.grayOut(line);
        // 真正下发的对象是否已变灰，只有把组件序列化出来才算证据 ——
        // 灰化是在渲染之后追加的一步，写错位置（例如只灰化了返回给测试的副本）
        // 会让「测试通过、玩家看到的还是彩色」同时成立。仅在 debug 打开时输出。
        if (Config.debug) HorizonChat.LOG.info("[跨服] 下发组件: " + com.dsmnh.mobile.chat.util.Reflect.toJson(line));
        return line;
    }

    /**
     * 接收端渲染桥：把节点平面（{@code chat.relay} → {@code chat} 流）收到的一条公屏消息
     * 渲染成与本模组 {@code Forward} 通道完全相同的样式。
     *
     * <p>存在的理由：生产链路的远端消息由同服的 HorizonModServer 显示，它拿不到
     * {@link ChatFormat.Ctx}，只能拼一条固定前缀的纯文本，于是远端消息既不走 {@code style.yml}、
     * 也不会整条灰化、悬停里也没有世界与维度与电压。本方法把渲染收敛回本模组，
     * 经反射调用（{@code compat/ChatCompat}），渲染决策仍然只有 {@link #renderRemote} 一处。
     *
     * <p><b>线程</b>：只依赖入参与配置，不读世界与玩家对象、不发包、不投递，
     * 因此可以在调用方线程直接执行；需要 {@link MainThread} 的广播由调用方负责。
     *
     * @param senderName 发送者显示名；为空时无法套用样式表（名字是行内的主体），返回 {@code null}
     * @param text       正文
     * @param srv        来源子服显示名
     * @param world      世界显示名
     * @param worldId    世界标识（存档目录名一类）；节点平面不携带该键时传空串，悬停里少一行
     * @param worldDim   维度标识
     * @param voltage    电压档位文本
     * @param team       队伍名
     * @param teamColor  队伍颜色码字符
     * @param teamSource 队伍来源；只随签名对齐保留，样式渲染目前不区分来源
     * @param ruleName   发送端的规则名；节点平面不携带该键，传空串时按配置里的最后一条规则渲染
     *                   （与 {@code Forward} 收到未知规则名时的行为一致）
     * @return 渲染并灰化后的整行组件；调用方回退旧样式时使用 {@code null}
     */
    public static IChatComponent renderNodeMessage(String senderName, String text, String srv,
        String world, String worldId, String worldDim, String voltage,
        String team, String teamColor, String teamSource, String ruleName) {
        if (senderName == null || senderName.isEmpty()) return null;
        try {
            ChatFormat.Ctx ctx = new ChatFormat.Ctx();
            ctx.player = senderName;
            ctx.world = world == null ? "" : world;
            ctx.worldId = worldId == null ? "" : worldId;
            ctx.worldDim = worldDim == null ? "" : worldDim;
            ctx.voltage = voltage == null ? "" : voltage;
            ctx.server = srv == null ? "" : srv;
            ctx.message = ChatFormat.sanitize(text);
            ctx.keepClick = Config.relayKeepClick;
            ctx.team = team == null ? "" : team;
            ctx.teamColor = teamColor == null || teamColor.isEmpty() ? TeamInfo.DEFAULT_COLOR : teamColor;
            return renderRemote(ctx, ruleName == null ? "" : ruleName);
        } catch (Throwable t) {
            // 渲染失败不能让远端消息消失：调用方据此回退到固定前缀的纯文本
            if (Config.debug) HorizonChat.LOG.warn("[跨服] 节点渲染桥失败，调用方回退旧样式", t);
            return null;
        }
    }

    /**
     * 测试用：按<b>接收端真实路径</b>渲染一条跨服玩家聊天，只返回组件、不广播。
     *
     * <p>存在的理由同 {@link #renderRemote}：{@code /gtchat test relay} 早先另建了一个 ctx
     * 手工渲染，与真实接收路径不是同一条代码 —— 接收端漏掉的改动在测试里永远看不见。
     */
    public static IChatComponent renderRemoteDebug(String originDisplay, String sender, String world,
        String worldId, String worldDim, String message, String ruleName) {
        ChatFormat.Ctx ctx = new ChatFormat.Ctx();
        ctx.player = sender;
        ctx.world = world;
        ctx.worldId = worldId;
        ctx.worldDim = worldDim;
        ctx.server = originDisplay;
        ctx.message = ChatFormat.sanitize(message);
        ctx.keepClick = Config.relayKeepClick;
        return renderRemote(ctx, ruleName);
    }

    /** 构造一条「来自其它服务器」的聊天，用来在没有第二个服务器时验证接收链路。 */
    public static void debugInject(String originId, String originDisplay, String sender, String message) {
        try {
            Out out = new Out(TYPE_CHAT, originId, originDisplay);
            out.writeUtf(sender);
            out.writeUtf("测试世界");
            out.writeUtf(message);
            out.writeUtf("default");
            // 带上假的团队信息，方便验证「队伍名 → 悬停 → 手机端标签」整条链路
            out.writeUtf("测试队伍");
            out.writeUtf("这是一支测试队伍");
            out.writeUtf("队长");
            handle(out.toByteArray(), null);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("注入测试消息失败", t);
        }
    }

    /**
     * 测试用：伪造一条「其它子服的手机端消息」，走完整的接收路径
     * （渲染 → 交给手机端 → 广播）。本机只有一台后端，无法真实运行两台来验证
     * {@link #handleApp} 的渲染与来源标签。
     */
    public static void debugInjectApp(String originId, String originDisplay, String name, String text) {
        try {
            Out out = new Out(TYPE_APP, originId, originDisplay);
            out.writeUtf(name);
            out.writeUtf(text);
            handle(out.toByteArray(), null);
        } catch (Throwable t) {
            HorizonChat.LOG.warn("注入手机端测试消息失败", t);
        }
    }

    // ------------------------------------------------------------------ 去重
    private static synchronized boolean alreadySeen(long id) {
        return SEEN.containsKey(id);
    }

    private static synchronized void markSeen(long id) {
        SEEN.put(id, Boolean.TRUE);
    }

    /** 同一份 id 冲突每轮只提示一次，避免每条消息刷一条日志。 */
    private static final java.util.Set<String> WARNED_DUPLICATE_ID = new java.util.HashSet<String>();

    /**
     * 另一台服务器的 {@code server.id} 与本服相同。
     *
     * <p>跨服本身仍然工作（回环判定已改为按序号），但去重表是按序号记的，
     * id 相同会让 {@code /gtchat status} 的来源标注互相混淆，也让排查变难。
     * 这里只提示一次，不阻断消息。
     */
    private static synchronized void warnDuplicateId(String id) {
        if (!WARNED_DUPLICATE_ID.add(id)) return;
        HorizonChat.LOG.warn("[dsmnhchat] 收到 server.id 与本服相同的跨服消息（来源 id=" + id
            + "）：跨服仍可工作，但两台服应配置不同的 relay.server.id");
    }

    // ------------------------------------------------------------------ 帧

    /** 帧写入器：固定帧头 + 自增序号，序号同时用于去重。 */
    private static final class Out {

        final byte type;
        final long id;
        private final ByteArrayOutputStream bos;
        private final DataOutputStream out;

        Out(byte type) throws Exception {
            this(type, Config.serverId, Config.serverDisplay);
        }

        Out(byte type, String originId, String originDisplay) throws Exception {
            this.type = type;
            this.id = System.nanoTime() ^ (long) (Math.random() * 0x7fffffffL);
            this.bos = new ByteArrayOutputStream(128);
            this.out = new DataOutputStream(bos);
            out.write(MAGIC);
            out.writeByte(Config.relayProtocol);
            out.writeByte(type);
            out.writeUTF(originId);
            out.writeUTF(originDisplay);
            out.writeLong(id);
        }

        void writeUtf(String s) throws Exception {
            out.writeUTF(s == null ? "" : s);
        }

        void writeBytes(byte[] b) throws Exception {
            out.writeInt(b.length);
            out.write(b);
        }

        byte[] toByteArray() throws Exception {
            out.flush();
            return bos.toByteArray();
        }
    }
}

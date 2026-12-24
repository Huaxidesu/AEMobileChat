package dev.dsmnh.horizon.chat.mixins;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.lib.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * 按实际安装的模组决定加载哪些 Mixin。
 *
 * <p>NEI 的跨服物品链接：它的数据走 NEI 自己的网络通道，既没有对外接口也没有事件，
 * 只能在其服务端入口处取一份数据；没装 NEI 时这里不注入它，模组照常启动。
 * 另有两处始终可用的注入：{@code S02PacketChat} 的 JSON 缓存与 {@code NetHandlerPlayServer}
 * 的 {@code @} 玩家名补全，它们都属于原版类，与 NEI 无关。
 *
 * <p><b>不要在这里 {@code Class.forName} 目标类。</b>配置插件运行在 Mixin 应用之前，
 * 提前加载 {@code NEIServerUtils} 会让它躲过注入，Mixin 随后报
 * {@code MixinTargetAlreadyLoadedException}，整个服务器起不来。
 * 因此这里只读 jar 里的字节与常量池字符串，不触发任何类加载。
 */
public class Plugin implements IMixinConfigPlugin {

    /** 目标类的条目名 */
    private static final String TARGET_ENTRY = "codechicken/nei/NEIServerUtils.class";
    /** 需要确认存在的方法名；出现在常量池里即视为签名可用 */
    private static final String TARGET_METHOD = "sendChatItemLink";
    /** NecroTempus 的自定义 Tab 渲染器；两模组同时加载时接管其头像槽位。 */
    private static final String NECRO_TAB_ENTRY =
        "io/github/cruciblemc/necrotempus/modules/features/playertab/client/render/PlayerTabGui.class";

    /**
     * 用自己的 logger，不引用 {@link dev.dsmnh.horizon.chat.HorizonChat}：
     * Mixin 配置插件早于模组构造执行，引用主类会连带触发模组类初始化。
     */
    private static final Logger LOG = LogManager.getLogger("HorizonChat");

    private static Boolean neiPresent;
    private static Boolean targetOk;
    private static Boolean necroTabPresent;

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith(".MixinS02PacketChat")) return true;
        if (mixinClassName.endsWith(".MixinNetHandlerPlayServer")) return true;
        if (mixinClassName.endsWith(".MixinC01PacketChatMessage")) return true;
        if (mixinClassName.endsWith(".MixinGuiNewChat")) return true;
        if (mixinClassName.endsWith(".MixinNecroPlayerTabGui")) return necroTabInstalled();
        return targetReady();
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        List<String> mixins = new ArrayList<String>();
        // 原版 1.7.10 的类与 NEI 无关，始终可用；注入点要求签名匹配，构建时由 refmap 确认。
        mixins.add("MixinS02PacketChat");
        mixins.add("MixinNetHandlerPlayServer");
        // 仅服务端放宽 C01 聊天包上限到 256；客户端由 Hodgepodge 自行处理，避免重复改写。
        if (cpw.mods.fml.relauncher.FMLLaunchHandler.side().isServer()) mixins.add("MixinC01PacketChatMessage");
        if (necroTabInstalled()) mixins.add("MixinNecroPlayerTabGui");
        if (!neiInstalled()) return mixins;
        // 注入点声明了 require = 1：签名对不上时 Mixin 会在应用期直接抛错，整个服务器起不来。
        // 所以先自己确认目标方法在类文件里存在，不存在就整体不注入 —— 结果同样是
        // 「物品链接守卫没生效」，但至少服务器能起来，日志里也写清了原因。
        if (!targetReady()) {
            LOG.error("[gtnchat] NEI 的物品链接入口签名与预期不符（" + TARGET_METHOD + "），"
                + "物品链接的跨服转发与超限拦截都不会生效。请核对 NEI 版本。");
            return mixins;
        }
        mixins.add("MixinNeiServerUtils");
        return mixins;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    /** 目标方法与 NEI 是否都可解析；结果只算一次。 */
    private static synchronized boolean targetReady() {
        if (targetOk == null) {
            targetOk = Boolean.valueOf(neiInstalled() && entryContains(TARGET_ENTRY, TARGET_METHOD));
        }
        return targetOk.booleanValue();
    }

    /** 扫 mods 目录，看有没有哪个 jar 带着 NEI 的服务端工具类。 */
    private static synchronized boolean neiInstalled() {
        if (neiPresent != null) return neiPresent.booleanValue();
        boolean found = false;
        for (File jar : jars()) {
            if (entryContains(jar, TARGET_ENTRY, null)) {
                found = true;
                break;
            }
        }
        neiPresent = Boolean.valueOf(found);
        return found;
    }

    /** 只看 jar 条目，不在 Mixin 应用前加载 NecroTempus 的类。 */
    private static synchronized boolean necroTabInstalled() {
        if (necroTabPresent != null) return necroTabPresent.booleanValue();
        boolean found = false;
        for (File jar : jars()) {
            if (entryContains(jar, NECRO_TAB_ENTRY, null)) {
                found = true;
                break;
            }
        }
        necroTabPresent = Boolean.valueOf(found);
        return found;
    }

    private static File[] jars() {
        List<File> out = new ArrayList<File>();
        addJars(out, new File("mods"));
        // HeadlessMC 等命令行启动器的当前目录未必是 .minecraft，按实际游戏目录补扫。
        try {
            Class<?> launch = Class.forName("net.minecraft.launchwrapper.Launch");
            Object home = launch.getField("minecraftHome").get(null);
            if (home instanceof File) addJars(out, new File((File) home, "mods"));
        } catch (Throwable ignored) {}
        String classpath = System.getProperty("java.class.path", "");
        for (String entry : classpath.split(File.pathSeparator)) {
            if (entry == null || entry.isEmpty()) continue;
            File file = new File(entry);
            if (file.isFile() && file.getName().toLowerCase().endsWith(".jar") && !out.contains(file)) {
                out.add(file);
            }
        }
        return out.toArray(new File[out.size()]);
    }

    private static void addJars(List<File> out, File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] all = dir.listFiles();
        if (all == null) return;
        for (File f : all) {
            if (f.isFile() && f.getName().toLowerCase().endsWith(".jar") && !out.contains(f)) out.add(f);
        }
    }

    private static boolean entryContains(String entry, String needle) {
        for (File jar : jars()) {
            if (entryContains(jar, entry, needle)) return true;
        }
        return false;
    }

    /**
     * 判断 jar 里有没有该条目；给了 {@code needle} 时再确认条目内容里出现过该字符串。
     *
     * <p>类文件的常量池以 UTF-8 明文保存方法名，所以直接在字节里搜索即可；
     * 这里只用来决定「注入是否值得尝试」，宁可放过也不错杀。
     */
    private static boolean entryContains(File jar, String entry, String needle) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(jar);
            ZipEntry e = zip.getEntry(entry);
            if (e == null) return false;
            if (needle == null) return true;
            byte[] need = needle.getBytes("UTF-8");
            byte[] data = readAll(zip.getInputStream(e));
            return indexOf(data, need) >= 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException ignored) {}
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        try {
            byte[] buf = new byte[8192];
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(16384);
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {}
        }
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        if (needle.length == 0 || haystack.length < needle.length) return -1;
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /** 给 {@code /gtchat status} 一类的外部查询用：注入目标是否可用。 */
    public static boolean targetPresent() {
        return targetReady();
    }
}

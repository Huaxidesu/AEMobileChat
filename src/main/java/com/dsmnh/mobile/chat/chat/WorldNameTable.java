package com.dsmnh.mobile.chat.chat;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import com.dsmnh.mobile.chat.config.Yaml;

/**
 * 世界显示名表。
 *
 * <p>名字存在主世界文件夹下的 {@value #FILE_NAME}，随存档一起走：换服务端目录、复制存档都不用重新配。
 * 键是维度 ID，值是聊天行里显示的名字。文件由 {@code /gtchat world} 命令维护，也可以手工编辑。
 *
 * <p>没写进表里的世界按内置维度表显示（主世界、下界、末地等），家园世界显示为「家园 #编号」。
 * 这张表取代了原先读取 Multiverse {@code worlds.yml} 的 alias —— 那个插件下线后，
 * 服主起的中文名只能由本模组自己保存。
 *
 * <p>线程：{@link #reloadIfChanged()} 在主线程每 tick 调一次（只 stat mtime），
 * {@link #display} 只读内存，网络线程渲染聊天时可以直接用。表整体替换而不是原地修改，
 * 避免读到「清空了一半」的中间状态。
 */
public final class WorldNameTable {

    /** 文件名：放在主世界文件夹（{@code server.properties} 的 {@code level-name}）下 */
    public static final String FILE_NAME = "dsmnhchat-worlds.yml";

    private static final String SECTION = "worlds";
    /** PERSONAL_DIM_<n>：GTNH personalspace 的个人花园世界 */
    private static final String PERSONAL_PREFIX = "PERSONAL_DIM";
    /** 名字长度上限：聊天行里放得下，也避免有人在存档里写一整段话 */
    private static final int MAX_NAME = 32;

    /** 按 dimid 的内置中文名 */
    private static final Map<Integer, String> BY_DIM = new HashMap<Integer, String>();

    static {
        BY_DIM.put(-1, "下界");
        BY_DIM.put(0, "主世界");
        BY_DIM.put(1, "末地");
        BY_DIM.put(7, "暮色森林");
        BY_DIM.put(-100, "深空");
        BY_DIM.put(-112, "深渊");
    }

    /** 维度 ID → 名字；整体替换，见类注释的线程说明 */
    private static volatile Map<Integer, String> names = Collections.<Integer, String>emptyMap();

    private static File file;
    private static long mtime = -1L;

    /** 最近一次读写失败的原因，供命令回显 */
    public static String lastError;

    private WorldNameTable() {}

    // ---------------------------------------------------------------- 绑定与加载

    /** 服务端启动时绑定文件位置；{@code target} 为 null 表示没定位到世界文件夹。 */
    public static synchronized void bind(File target) {
        file = target;
        mtime = -1L;
        names = Collections.<Integer, String>emptyMap();
        lastError = null;
    }

    public static String filePath() {
        File f = file;
        return f == null ? "(未定位到世界文件夹)" : f.getAbsolutePath();
    }

    public static boolean exists() {
        File f = file;
        return f != null && f.isFile();
    }

    /** 强制重读；文件不存在时清空内存表。 */
    public static synchronized void reload() {
        lastError = null;
        File f = file;
        if (f == null) return;
        if (!f.isFile()) {
            names = Collections.<Integer, String>emptyMap();
            mtime = -1L;
            return;
        }
        try {
            names = Collections.unmodifiableMap(parse(f));
            mtime = f.lastModified();
        } catch (Throwable t) {
            // 记下 mtime 避免解析失败后每 tick 重试同一个坏文件
            lastError = String.valueOf(t);
            mtime = f.lastModified();
        }
    }

    /** 文件变了才重新解析（每 tick stat 一次，成本可忽略） */
    public static void reloadIfChanged() {
        File f = file;
        if (f == null) return;
        long m = f.isFile() ? f.lastModified() : -1L;
        if (m == mtime) return;
        reload();
    }

    // ---------------------------------------------------------------- 查询

    public static int count() {
        return names.size();
    }

    /** 该维度的命名，没有命名时返回 null */
    public static String nameOf(int dim) {
        return names.get(dim);
    }

    /** 按维度升序的快照，供列表命令使用 */
    public static Map<Integer, String> snapshot() {
        return new TreeMap<Integer, String>(names);
    }

    /** 解析显示名；任何一层命中就返回，不会返回 null */
    public static String display(String worldName, int dim, String provider) {
        String raw = worldName == null ? "" : worldName;

        String named = names.get(dim);
        if (named != null && !named.isEmpty()) return named;

        String byDim = BY_DIM.get(dim);
        if (byDim != null) return byDim;

        if (isPersonal(raw)) {
            int cut = raw.lastIndexOf('_');
            String num = cut >= 0 && cut + 1 < raw.length() ? raw.substring(cut + 1) : "";
            return num.isEmpty() ? "家园世界" : "家园 #" + num;
        }

        if (provider != null && !provider.isEmpty() && !provider.equals(raw)) return provider;
        return raw.isEmpty() ? ("DIM" + dim) : raw;
    }

    public static boolean isPersonal(String worldName) {
        return worldName != null && worldName.startsWith(PERSONAL_PREFIX);
    }

    // ---------------------------------------------------------------- 写入

    /** 给维度命名；同名覆盖。返回是否写入成功。 */
    public static synchronized boolean setName(int dim, String name) {
        String clean = sanitize(name);
        if (clean.isEmpty()) {
            lastError = "名字为空";
            return false;
        }
        Map<Integer, String> next = new TreeMap<Integer, String>(names);
        next.put(dim, clean);
        if (!write(next)) return false;
        names = Collections.unmodifiableMap(next);
        lastError = null;
        return true;
    }

    /** 删除维度的命名；没有命名时返回 false。 */
    public static synchronized boolean removeName(int dim) {
        Map<Integer, String> next = new TreeMap<Integer, String>(names);
        if (next.remove(dim) == null) {
            lastError = "维度 " + dim + " 没有命名";
            return false;
        }
        if (!write(next)) return false;
        names = Collections.unmodifiableMap(next);
        lastError = null;
        return true;
    }

    /** 文件还不存在时写一份空表，让服主能直接找到位置；已存在则不动。 */
    public static synchronized boolean createIfMissing() {
        File f = file;
        if (f == null || f.isFile()) return false;
        return write(new TreeMap<Integer, String>());
    }

    /**
     * 把旧配置 {@code config.yml} 里的 {@code world-names} 搬进新文件。
     *
     * <p>只在文件不存在时执行一次：文件已经存在说明服主已经用命令维护过，
     * 再用旧配置覆盖会丢掉改名结果。
     *
     * @return 迁移的条数
     */
    public static synchronized int importLegacy(Map<Integer, String> legacy) {
        File f = file;
        if (f == null || f.isFile() || legacy == null || legacy.isEmpty()) return 0;
        Map<Integer, String> next = new TreeMap<Integer, String>();
        for (Map.Entry<Integer, String> e : legacy.entrySet()) {
            String clean = sanitize(e.getValue());
            if (e.getKey() != null && !clean.isEmpty()) next.put(e.getKey(), clean);
        }
        if (next.isEmpty()) return 0;
        if (!write(next)) return 0;
        names = Collections.unmodifiableMap(next);
        return next.size();
    }

    /**
     * 整表重写。条目按维度升序，注释由本方法重新生成 ——
     * 手工加的条目会保留（它们先被解析进表里），手工加的注释不会。
     */
    private static boolean write(Map<Integer, String> map) {
        File f = file;
        if (f == null) {
            lastError = "未定位到世界文件夹";
            return false;
        }
        try {
            File parent = f.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                lastError = "无法创建目录: " + parent.getAbsolutePath();
                return false;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("# 世界显示名。本文件随存档保存在主世界文件夹里，换服务端目录时不用重新配。\n");
            sb.append("#\n");
            sb.append("# 键是维度 ID（负数表示下界这类特殊维度），值是聊天里显示的名字。\n");
            sb.append("# 没写在这里的世界按内置维度表显示，家园世界显示为「家园 #编号」。\n");
            sb.append("# 在游戏里用 /gtchat world set 命名；命令会按维度排序重写本文件，\n");
            sb.append("# 手工添加的条目会保留，手工添加的注释不会。\n");
            sb.append(SECTION).append(":\n");
            for (Map.Entry<Integer, String> e : map.entrySet()) {
                sb.append("  '").append(e.getKey()).append("': ").append(quote(e.getValue())).append('\n');
            }
            // 先写临时文件再替换：每 tick 都在 stat 这个文件，直接覆盖会让读取方看到半份内容
            File tmp = new File(parent, f.getName() + ".tmp");
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            try {
                w.write(sb.toString());
            } finally {
                w.close();
            }
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            mtime = f.lastModified();
            return true;
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            return false;
        }
    }

    // ---------------------------------------------------------------- 解析

    private static Map<Integer, String> parse(File f) throws Exception {
        Map<Integer, String> out = new LinkedHashMap<Integer, String>();
        Object section = Yaml.parse(read(f)).get(SECTION);
        if (!(section instanceof Map)) return out;
        for (Map.Entry<?, ?> e : ((Map<?, ?>) section).entrySet()) {
            Integer dim = toDim(e.getKey() == null ? null : String.valueOf(e.getKey()));
            if (dim == null) continue;
            String name = sanitize(String.valueOf(e.getValue()));
            if (!name.isEmpty()) out.put(dim, name);
        }
        return out;
    }

    private static String read(File f) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
        try {
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) > 0) sb.append(buf, 0, n);
        } finally {
            reader.close();
        }
        return sb.toString();
    }

    /** 维度写法：{@code 180}、{@code #180}、{@code '180'} 都接受；不是整数返回 null */
    public static Integer toDim(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.startsWith("#")) s = s.substring(1).trim();
        if (s.isEmpty()) return null;
        try {
            return Integer.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 名字要进聊天行：去掉颜色码与控制字符，压掉首尾空白，超长截断 */
    public static String sanitize(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u00a7' || c == '&' || c < 0x20 || c == 0x7f) continue;
            sb.append(c);
        }
        String s = sb.toString().trim();
        if (s.length() > MAX_NAME) s = s.substring(0, MAX_NAME).trim();
        return s;
    }

    private static String quote(String s) {
        return "'" + s.replace("'", "''") + "'";
    }
}

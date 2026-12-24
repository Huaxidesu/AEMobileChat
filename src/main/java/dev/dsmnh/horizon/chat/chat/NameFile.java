package dev.dsmnh.horizon.chat.chat;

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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import dev.dsmnh.horizon.chat.config.Yaml;

/**
 * 一份「整数键 → 名字」的 YAML 文件，放在主世界文件夹里随存档走。
 *
 * <p>世界名与家园名各用一份（{@link WorldNames#FILE_NAME} / {@link WorldNames#HOME_FILE_NAME}），
 * 两份文件的格式、解析、写回与热重载逻辑相同，因此收在这一个类里，避免写两遍。
 *
 * <p>线程：{@link #reloadIfChanged()} 由主线程每 100 tick 调用一次，
 * {@link #nameOf} 只读内存，网络线程渲染聊天时可以直接用。表整体替换而不是原地修改，
 * 避免读到「清空了一半」的中间状态。
 */
final class NameFile {

    /** 名字长度上限：聊天行里放得下，也避免有人在存档里写一整段话 */
    private static final int MAX_NAME = 32;

    private final String fileName;
    private final String header;
    private final String section;

    /** 键 → 名字；整体替换，见类注释的线程说明 */
    private volatile Map<Integer, String> names = Collections.<Integer, String>emptyMap();

    private File file;
    private long mtime = -1L;

    /** 最近一次读写失败的原因，供命令回显 */
    String lastError;

    NameFile(String fileName, String header, String section) {
        this.fileName = fileName;
        this.header = header;
        this.section = section;
    }

    // ---------------------------------------------------------------- 绑定与加载

    /** 绑定到某个目录下的文件名；{@code dir} 为 null 表示没定位到世界文件夹。 */
    synchronized void bind(File dir) {
        file = dir == null ? null : new File(dir, fileName);
        mtime = -1L;
        names = Collections.<Integer, String>emptyMap();
        lastError = null;
    }

    String filePath() {
        File f = file;
        return f == null ? "(未定位到世界文件夹)" : f.getAbsolutePath();
    }

    boolean exists() {
        File f = file;
        return f != null && f.isFile();
    }

    /** 强制重读；文件不存在时清空内存表。 */
    synchronized void reload() {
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

    /** 轮询间隔内可能有人工编辑。写命令必须基于磁盘最新内容合并，读取失败时禁止覆盖。 */
    private boolean refreshBeforeWrite() {
        reload();
        return lastError == null;
    }

    /** 文件时间戳变化或文件删除时更新内存表。 */
    void reloadIfChanged() {
        File f = file;
        if (f == null) return;
        long m = f.isFile() ? f.lastModified() : -1L;
        if (m == mtime) return;
        reload();
    }

    // ---------------------------------------------------------------- 查询

    int count() {
        return names.size();
    }

    String nameOf(int key) {
        return names.get(key);
    }

    /** 按键升序的快照，供列表命令使用 */
    Map<Integer, String> snapshot() {
        return new TreeMap<Integer, String>(names);
    }

    // ---------------------------------------------------------------- 写入

    /** 命名；同名覆盖。返回是否写入成功。 */
    synchronized boolean setName(int key, String name) {
        String clean = sanitize(name);
        if (clean.isEmpty()) {
            lastError = "名字为空";
            return false;
        }
        if (!refreshBeforeWrite()) return false;
        Map<Integer, String> next = new TreeMap<Integer, String>(names);
        next.put(key, clean);
        if (!write(next)) return false;
        names = Collections.unmodifiableMap(next);
        lastError = null;
        return true;
    }

    /** 删除命名；没有命名时返回 false。 */
    synchronized boolean removeName(int key) {
        if (!refreshBeforeWrite()) return false;
        Map<Integer, String> next = new TreeMap<Integer, String>(names);
        if (next.remove(key) == null) {
            lastError = key + " 没有命名";
            return false;
        }
        if (!write(next)) return false;
        names = Collections.unmodifiableMap(next);
        lastError = null;
        return true;
    }

    /** 文件还不存在时写一份空表，让服主能直接找到位置；已存在则不动。 */
    synchronized boolean createIfMissing() {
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
    synchronized int importLegacy(Map<Integer, String> legacy) {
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
     * 整表重写。条目按键升序，注释由本方法重新生成 ——
     * 手工加的条目会保留（它们先被解析进表里），手工加的注释不会。
     */
    private boolean write(Map<Integer, String> map) {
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
            sb.append(header);
            sb.append(section).append(":\n");
            for (Map.Entry<Integer, String> e : map.entrySet()) {
                sb.append("  '").append(e.getKey()).append("': ").append(quote(e.getValue())).append('\n');
            }
            // 先写临时文件再替换，避免读取方看到不完整的内容。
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

    private Map<Integer, String> parse(File f) throws Exception {
        Map<Integer, String> out = new LinkedHashMap<Integer, String>();
        Object node = Yaml.parse(read(f)).get(section);
        if (!(node instanceof Map)) return out;
        for (Map.Entry<?, ?> e : ((Map<?, ?>) node).entrySet()) {
            Integer key = toInt(e.getKey() == null ? null : String.valueOf(e.getKey()));
            if (key == null) continue;
            String name = sanitize(String.valueOf(e.getValue()));
            if (!name.isEmpty()) out.put(key, name);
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

    /** 写法：{@code 180}、{@code #180}、{@code '180'} 都接受；不是整数返回 null */
    static Integer toInt(String text) {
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

    /**
     * 名字要进聊天行：保留颜色码（{@code &} / {@code §} 加一个码字），去掉其余控制字符，
     * 压掉首尾空白，按可见长度截断。
     *
     * <p>名字的来源是命令参数或服主手工编辑的存档文件，不是玩家发言，因此不像玩家消息那样
     * 剥掉颜色码 —— 服主写「&c红色名字」就是要在聊天行里看到红色。长度按去掉颜色码后的
     * 可见字符算，避免写满颜色码把名字撑到几百字节。
     */
    static String sanitize(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        StringBuilder sb = new StringBuilder(s.length());
        int visible = 0;
        for (int i = 0; i < s.length() && visible < MAX_NAME; i++) {
            char c = s.charAt(i);
            if ((c == '\u00a7' || c == '&') && i + 1 < s.length() && McText.isCode(s.charAt(i + 1))) {
                // 统一存成 & 形式：文件是 utf-8 文本，服主手改时 & 比 § 好写好认
                sb.append('&').append(Character.toLowerCase(s.charAt(i + 1)));
                i++;
                continue;
            }
            if (c < 0x20 || c == 0x7f) continue;
            sb.append(c);
            visible++;
        }
        // 末尾孤立的颜色码没有文字可着色，去掉，免得悬停框里留下一段空着色
        int end = sb.length();
        while (end >= 2 && McText.isCode(sb.charAt(end - 1))
                && (sb.charAt(end - 2) == '&' || sb.charAt(end - 2) == '\u00a7')) {
            end -= 2;
        }
        if (end < sb.length()) sb.setLength(end);
        return visible == 0 ? "" : sb.toString();
    }

    private static String quote(String s) {
        return "'" + s.replace("'", "''") + "'";
    }
}

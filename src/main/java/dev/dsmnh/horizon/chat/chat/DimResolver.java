package dev.dsmnh.horizon.chat.chat;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 把用户输入的「维度名」解析成维度 ID。
 *
 * <p><b>为什么单独成类</b>：解析规则本身是纯逻辑（字符串比对 + 几张只读表），
 * 与实际传送分开后可以脱开 Minecraft 跑单测 —— 维度名写错是这类命令最常见的失败原因，
 * 让它在测试里能覆盖，比在服务端上试错便宜得多。
 *
 * <p><b>支持四种写法</b>（全部忽略 {@code §}/{@code &} 颜色码、忽略大小写）：
 * <ol>
 *   <li>数字 ID：{@code 1}、{@code -1}、{@code 180}；</li>
 *   <li>{@code dimN} 形式：{@code dim1}、{@code DIM1}、{@code dim-1}；</li>
 *   <li>{@code world}（主世界目录名，等价于 0）；</li>
 *   <li>名字：服主用 {@code /gtchat world set} 起的名字、家园名、内置中文名
 *       （{@code 末地}、{@code 下界}、{@code 外域} 等）。</li>
 * </ol>
 *
 * <p><b>不加载任何世界</b>：名字反查只在「已加载维度」与「配置表」上做。
 * 未加载的维度仍可用 ID 或 {@code dimN} 指定，传送时再按需加载 ——
 * 这样解析一个名字不会把整张世界表拉进内存。
 *
 * <p>线程：只读内存表，任何线程可调用。
 */
public final class DimResolver {

    /** 解析结果。失败时 {@link #error} 非空，{@link #dim} 无意义。 */
    public static final class Result {

        public final int dim;
        public final String error;
        /** 命中的方式，用于回显与排查：id / dim / world / world-name / home / builtin / provider */
        public final String matchedBy;

        private Result(int dim, String error, String matchedBy) {
            this.dim = dim;
            this.error = error;
            this.matchedBy = matchedBy;
        }

        public boolean ok() {
            return error == null;
        }

        @Override
        public String toString() {
            return ok() ? ("dim=" + dim + " (" + matchedBy + ")") : ("error=" + error);
        }
    }

    private DimResolver() {}

    /**
     * 解析维度名。
     *
     * @param input 用户输入，可带颜色码
     * @return 永不为 null；失败时 {@code error} 说明原因
     */
    public static Result resolve(String input) {
        String raw = McText.plain(input == null ? "" : input).trim();
        if (raw.isEmpty()) return new Result(0, "维度名为空", null);

        String key = raw.toLowerCase(Locale.ROOT);

        // 1) 纯数字（含负数）
        Integer asNumber = parseInt(key);
        if (asNumber != null) return new Result(asNumber.intValue(), null, "id");

        // 2) dimN / dim-N
        if (key.startsWith("dim")) {
            Integer n = parseInt(key.substring(3));
            if (n != null) return new Result(n.intValue(), null, "dim");
        }

        // 3) world → 主世界
        if ("world".equals(key)) return new Result(0, null, "world");

        // 4) 世界名表（服主自定义的名字优先于内置名）
        Integer byWorld = lookupIn(WorldNames.worlds(), key);
        if (byWorld != null) return new Result(byWorld.intValue(), null, "world-name");

        // 5) 家园名表：键是家园编号，家园世界的维度 ID 就是该编号
        Integer byHome = lookupIn(WorldNames.homes(), key);
        if (byHome != null) return new Result(byHome.intValue(), null, "home");

        // 6) 内置维度名（下界 / 主世界 / 末地 / 暮色森林 / 深空 / 深渊）
        Integer byBuiltin = lookupIn(WorldNames.builtinByDim(), key);
        if (byBuiltin != null) return new Result(byBuiltin.intValue(), null, "builtin");

        // 7) provider 名 → 中文名（外域、镜像世界…），只在已加载维度上匹配
        Integer byProvider = matchProvider(key);
        if (byProvider != null) return new Result(byProvider.intValue(), null, "provider");

        return new Result(0, "找不到维度：" + raw, null);
    }

    /**
     * 用 provider 名反查维度：先看 provider 英文名是否直接等于输入，
     * 再看内置 provider→中文表把输入对上后，找哪个已加载维度的名字是它。
     */
    private static Integer matchProvider(String key) {
        Map<String, Integer> loaded = WorldNames.loadedProviderIndex();
        Integer direct = loaded.get(key);
        if (direct != null) return direct;

        Map<String, String> byProvider = WorldNames.builtinByProvider();
        String chinese = byProvider.get(key);
        if (chinese == null) return null;
        String target = chinese.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, Integer> e : loaded.entrySet()) {
            String display = WorldNames.display("", e.getValue().intValue(), e.getKey());
            if (display != null && display.toLowerCase(Locale.ROOT).equals(target)) return e.getValue();
        }
        return null;
    }

    /** 在「名字 → ID」表里按忽略大小写的名字找；找不到返回 null。 */
    private static Integer lookupIn(Map<Integer, String> table, String key) {
        if (table == null || table.isEmpty()) return null;
        for (Map.Entry<Integer, String> e : table.entrySet()) {
            if (e.getKey() == null) continue;
            String name = McText.plain(e.getValue() == null ? "" : e.getValue()).trim();
            if (!name.isEmpty() && name.toLowerCase(Locale.ROOT).equals(key)) return e.getKey();
        }
        return null;
    }

    /** 只接受十进制整数（可带负号），不接受小数点、空白与正号。 */
    private static Integer parseInt(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.isEmpty()) return null;
        int from = s.charAt(0) == '-' ? 1 : 0;
        if (from >= s.length()) return null;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return null;
        }
        try {
            return Integer.valueOf(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Tab 补全候选：内置维度名 + 服主命名的世界 + 家园名 + 常见 dimN。
     *
     * <p>只列「有名字的」那些；数字 ID 太多，不逐条列。
     */
    public static List<String> candidates() {
        Set<String> out = new LinkedHashSet<String>();
        for (String name : WorldNames.builtinByDim().values()) {
            if (name != null && !name.isEmpty()) out.add(name);
        }
        for (String name : WorldNames.worlds().values()) {
            String plain = McText.plain(name == null ? "" : name).trim();
            if (!plain.isEmpty()) out.add(plain);
        }
        for (String name : WorldNames.homes().values()) {
            String plain = McText.plain(name == null ? "" : name).trim();
            if (!plain.isEmpty()) out.add(plain);
        }
        return new ArrayList<String>(out);
    }
}

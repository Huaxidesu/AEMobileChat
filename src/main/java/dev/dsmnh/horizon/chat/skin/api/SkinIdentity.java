package dev.dsmnh.horizon.chat.skin.api;

import java.util.Locale;
import java.util.UUID;

/** 皮肤查询使用的玩家身份，至少包含 UUID 或玩家名之一。 */
public final class SkinIdentity {

    public final UUID uuid;
    public final String name;

    private SkinIdentity(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
    }

    public static SkinIdentity of(UUID uuid, String name) {
        String cleanName = name == null ? null : name.trim();
        if (cleanName != null && cleanName.isEmpty()) cleanName = null;
        if (uuid == null && cleanName == null) {
            throw new IllegalArgumentException("uuid and name cannot both be empty");
        }
        return new SkinIdentity(uuid, cleanName);
    }

    public SkinIdentity withUuid(UUID value) {
        if (value == null) return this;
        if (value.equals(uuid)) return this;
        return new SkinIdentity(value, name);
    }

    /** 用于缓存键与比较的小写名字；没有名字时返回 null。 */
    public String normalizedName() {
        return name == null ? null : name.toLowerCase(Locale.ROOT);
    }

    public String normalizedUuid() {
        return uuid == null ? null : uuid.toString().replace("-", "").toLowerCase(Locale.ROOT);
    }

    /** 规范化缓存键：有名字时按名字，否则按 UUID。 */
    public String cacheKey() {
        String normalized = normalizedName();
        if (normalized != null) return "name:" + normalized;
        return "uuid:" + normalizedUuid();
    }

    @Override
    public String toString() {
        return "SkinIdentity{uuid=" + normalizedUuid() + ", name=" + name + "}";
    }
}

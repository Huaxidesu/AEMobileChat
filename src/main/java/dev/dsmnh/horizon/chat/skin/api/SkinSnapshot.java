package dev.dsmnh.horizon.chat.skin.api;

/** 不可变的解析结果快照。 */
public final class SkinSnapshot {

    public final SkinResultState state;
    public final ResolvedSkin skin;
    public final String sourceId;
    public final boolean stale;
    public final boolean fromCache;
    public final long fetchedAtMillis;
    public final long expiresAtMillis;

    public SkinSnapshot(SkinResultState state, ResolvedSkin skin, String sourceId, boolean stale,
        boolean fromCache, long fetchedAtMillis, long expiresAtMillis) {
        if (state == null) throw new IllegalArgumentException("state cannot be null");
        if (state == SkinResultState.FOUND && skin == null) {
            throw new IllegalArgumentException("FOUND snapshot requires skin");
        }
        this.state = state;
        this.skin = skin;
        this.sourceId = sourceId;
        this.stale = stale;
        this.fromCache = fromCache;
        this.fetchedAtMillis = fetchedAtMillis;
        this.expiresAtMillis = expiresAtMillis;
    }

    public static SkinSnapshot found(ResolvedSkin skin, String sourceId, boolean stale, boolean fromCache,
        long fetchedAtMillis, long expiresAtMillis) {
        return new SkinSnapshot(SkinResultState.FOUND, skin, sourceId, stale, fromCache, fetchedAtMillis,
            expiresAtMillis);
    }

    public static SkinSnapshot missing(String sourceId, boolean fromCache, long fetchedAtMillis,
        long expiresAtMillis) {
        return new SkinSnapshot(SkinResultState.MISSING, null, sourceId, false, fromCache, fetchedAtMillis,
            expiresAtMillis);
    }

    public static SkinSnapshot unavailable(long fetchedAtMillis) {
        return new SkinSnapshot(SkinResultState.UNAVAILABLE, null, null, false, false, fetchedAtMillis, 0L);
    }
}

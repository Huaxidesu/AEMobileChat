package dev.dsmnh.horizon.chat.skin.api;

/** 单个来源的一次查询请求。 */
public final class SourceRequest {

    public final SkinIdentity identity;
    public final LookupMode mode;

    public SourceRequest(SkinIdentity identity, LookupMode mode) {
        if (identity == null || mode == null) throw new IllegalArgumentException("identity and mode are required");
        this.identity = identity;
        this.mode = mode;
    }
}

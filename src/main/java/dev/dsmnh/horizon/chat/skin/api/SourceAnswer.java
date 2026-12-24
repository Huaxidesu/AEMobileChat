package dev.dsmnh.horizon.chat.skin.api;

/** 来源返回的标准化答案。 */
public final class SourceAnswer {

    public final SourceState state;
    public final SkinDescriptor skin;
    public final String discoveredUuid;
    public final long retryAfterMillis;

    public SourceAnswer(SourceState state, SkinDescriptor skin, String discoveredUuid, long retryAfterMillis) {
        if (state == null) throw new IllegalArgumentException("state cannot be null");
        this.state = state;
        this.skin = skin;
        this.discoveredUuid = discoveredUuid;
        this.retryAfterMillis = retryAfterMillis;
    }

    public static SourceAnswer found(SkinDescriptor skin, String discoveredUuid) {
        return new SourceAnswer(SourceState.FOUND, skin, discoveredUuid, 0L);
    }

    public static SourceAnswer notFound() {
        return new SourceAnswer(SourceState.NOT_FOUND, null, null, 0L);
    }

    public static SourceAnswer unsupported() {
        return new SourceAnswer(SourceState.UNSUPPORTED, null, null, 0L);
    }

    public static SourceAnswer transientError(long retryAfterMillis) {
        return new SourceAnswer(SourceState.TRANSIENT, null, null, retryAfterMillis);
    }
}

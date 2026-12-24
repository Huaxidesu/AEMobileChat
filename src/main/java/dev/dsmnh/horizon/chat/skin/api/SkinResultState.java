package dev.dsmnh.horizon.chat.skin.api;

/** 皮肤解析结果状态。 */
public enum SkinResultState {
    /** 已取得可用皮肤。 */
    FOUND,
    /** 所有已启用来源明确表示没有结果。 */
    MISSING,
    /** 暂时不可用，例如超时、限流或来源异常。 */
    UNAVAILABLE
}

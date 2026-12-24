package dev.dsmnh.horizon.chat.skin.api;

/** 一个来源解析出的完整材质集合；聊天头像只使用 skin。 */
public final class ResolvedSkin {

    public final SkinTexture skin;
    public final SkinTexture cape;
    public final SkinTexture elytra;

    public ResolvedSkin(SkinTexture skin, SkinTexture cape, SkinTexture elytra) {
        if (skin == null) throw new IllegalArgumentException("skin cannot be null");
        this.skin = skin;
        this.cape = cape;
        this.elytra = elytra;
    }
}

package dev.dsmnh.horizon.chat.skin.api;

/** 来源返回的原始材质 URL 描述，尚未下载图片。 */
public final class SkinDescriptor {

    public final String skinUrl;
    public final String capeUrl;
    public final String elytraUrl;
    public final SkinModel model;

    public SkinDescriptor(String skinUrl, String capeUrl, String elytraUrl, SkinModel model) {
        this.skinUrl = skinUrl;
        this.capeUrl = capeUrl;
        this.elytraUrl = elytraUrl;
        this.model = model == null ? SkinModel.DEFAULT : model;
    }
}

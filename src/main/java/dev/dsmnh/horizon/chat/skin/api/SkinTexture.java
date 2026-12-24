package dev.dsmnh.horizon.chat.skin.api;

/** 已解析材质的描述；图片字节通过 {@link SkinProvider#readTexture(String)} 读取。 */
public final class SkinTexture {

    public final String url;
    public final String contentHash;
    public final SkinModel model;

    public SkinTexture(String url, String contentHash, SkinModel model) {
        this.url = url;
        this.contentHash = contentHash;
        this.model = model == null ? SkinModel.DEFAULT : model;
    }
}

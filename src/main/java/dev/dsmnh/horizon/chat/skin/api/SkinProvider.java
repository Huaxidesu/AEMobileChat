package dev.dsmnh.horizon.chat.skin.api;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

/** 完整皮肤解析与缓存接口，可由后续皮肤模组整体替换。 */
public interface SkinProvider extends AutoCloseable {

    String id();

    /** 只读内存中的当前快照，不发起网络请求，不阻塞主线程；没有快照时返回 null。 */
    SkinSnapshot peek(SkinIdentity identity);

    /** 异步解析；返回的 future 可在工作线程完成。 */
    CompletableFuture<SkinSnapshot> resolve(SkinIdentity identity);

    /** 使某个身份的结果失效。 */
    void invalidate(SkinIdentity identity);

    /** 读取已缓存的 PNG 字节；不存在时抛出 IOException。 */
    byte[] readTexture(String contentHash) throws IOException;

    @Override
    void close();
}

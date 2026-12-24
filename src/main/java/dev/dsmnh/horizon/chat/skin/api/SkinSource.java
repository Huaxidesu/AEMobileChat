package dev.dsmnh.horizon.chat.skin.api;

import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** 可插拔的皮肤来源。来源只负责查询与返回标准化描述，不直接读写缓存。 */
public interface SkinSource {

    String id();

    /** 来源支持的查询方式。 */
    Set<LookupMode> modes();

    /** 异步执行一次查询；返回的 future 可在工作线程完成。 */
    CompletableFuture<SourceAnswer> query(SourceRequest request);
}

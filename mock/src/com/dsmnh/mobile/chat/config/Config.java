package com.dsmnh.mobile.chat.config;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 仅 mock 用的签名桩，替代真实配置类：真实类还依赖 {@code ChatFormat} 与 Minecraft 类型。
 * 这里只保留世界名文件迁移所需的旧配置节 {@code world-names}。
 */
public final class Config {

    /** 旧配置节 {@code world-names}；mock 里直接写这张表来验证一次性迁移。 */
    public static final Map<Integer, String> worldNames = new LinkedHashMap<Integer, String>();

    private Config() {}
}

package com.dsmnh.mobile.chat;

/**
 * 仅 mock 用的签名桩，替代真实主类：真实主类的 {@code LOG} 是 log4j 的 {@code Logger}，
 * 而 mock 类路径上没有 log4j。这里只保证被测类引用的 {@code LOG.info}/{@code LOG.warn} 可解析。
 */
public final class HorizonChat {

    public static final Log LOG = new Log();

    private HorizonChat() {}

    /** 只打印，不做任何分级与格式化。 */
    public static final class Log {

        public void info(String message) {
            System.out.println("    [INFO] " + message);
        }

        public void warn(String message) {
            System.out.println("    [WARN] " + message);
        }

        public void warn(String message, Throwable t) {
            System.out.println("    [WARN] " + message + " :: " + t);
        }
    }
}

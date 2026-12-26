package com.beibei.kgmusic.net;

/**
 * 历史遗留：仅保留统一业务/网络异常类型 KgException。
 * 原 hoilai 远程代理 HTTP 客户端已整体移除，所有音源均本地直连。
 */
public final class KgClient {

    private KgClient() {
    }

    public static final class KgException extends Exception {
        /** true=网络层问题（可友好提示），false=业务错误 */
        public final boolean network;

        public KgException(String msg, boolean network) {
            super(msg);
            this.network = network;
        }
    }
}

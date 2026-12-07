package com.echocyan.qimu.user.api;

/** 仅供本地显式初始化调用，无公开 HTTP 入口。 */
public interface AdministratorBootstrapApi {
    long initialize(String username, String password);
}

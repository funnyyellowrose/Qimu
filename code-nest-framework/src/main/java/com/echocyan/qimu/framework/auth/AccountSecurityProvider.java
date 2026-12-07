package com.echocyan.qimu.framework.auth;

import java.util.List;

/** 用户模块实现安全数据端口，基础设施不依赖任何业务模块。 */
public interface AccountSecurityProvider {
    State find(long userId);

    List<String> roles(long userId);

    List<String> permissions(long userId);

    record State(boolean active, long authVersion) {
    }
}

package com.echocyan.qimu.framework.auth;

import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Service 层从主库验证操作者状态和许可。 */
@Component
@RequiredArgsConstructor
public class PermissionGuard {
    private final AccountSecurityProvider security;

    public void require(long operatorId, String permission) {
        var state = security.find(operatorId);
        if (state == null || !state.active() || !security.permissions(operatorId).contains(permission)) {
            throw new BizException(CommonErrorCode.FORBIDDEN);
        }
    }
}

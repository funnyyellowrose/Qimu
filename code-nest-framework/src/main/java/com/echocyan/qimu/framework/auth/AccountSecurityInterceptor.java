package com.echocyan.qimu.framework.auth;

import cn.dev33.satoken.context.SaHolder;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/** 公开接口的可选身份也必须检查持久状态，失效身份按匿名处理。 */
@RequiredArgsConstructor
final class AccountSecurityInterceptor implements HandlerInterceptor {

    private final AccountSecurityProvider provider;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        Object loginId = StpUtil.getLoginIdDefaultNull();
        if (loginId == null) {
            return true;
        }
        long userId = Long.parseLong(loginId.toString());
        SaSession tokenSession = StpUtil.getStpLogic().getTokenSession(false);
        AccountSecurityProvider.State state = provider.find(userId);
        if (state != null && state.active() && AccountSessions.isCurrent(tokenSession, state.authVersion())) {
            SaHolder.getStorage().set(AuthContext.TRUSTED_USER_ID, userId);
        }
        return true;
    }
}

package com.echocyan.qimu.framework.auth;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;

/** 会话仅对外提供随机设备标识；状态版本由主库兜底，Redis 撤销为提交后尽力操作。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountSessions {

    static final String VERSION = "issued_auth_version";
    static final String SESSION_ID = "device_session_id";
    private static final String REVOKED = "revoked";

    private final AccountSecurityProvider provider;

    static boolean isCurrent(SaSession session, long version) {
        return session != null && session.get(VERSION) instanceof Number issued
                && issued.longValue() == version && session.get(SESSION_ID) instanceof String
                && !Boolean.TRUE.equals(session.get(REVOKED));
    }

    public List<Device> list(long userId) {
        AccountSecurityProvider.State state = provider.find(userId);
        if (state == null || !state.active()) {
            throw new BizException(CommonErrorCode.UNAUTHORIZED);
        }
        String currentToken = StpUtil.getTokenValue();
        return StpUtil.getTokenValueListByLoginId(userId).stream().filter(token -> {
            Object owner = StpUtil.getLoginIdByToken(token);
            return owner != null && owner.toString().equals(String.valueOf(userId));
        }).map(token -> {
            SaSession session = StpUtil.getStpLogic().getTokenSessionByToken(token, false);
            if (!isCurrent(session, state.authVersion())) {
                return null;
            }
            return new Device((String) session.get(SESSION_ID), Instant.ofEpochMilli(session.getCreateTime()),
                    StpUtil.getTokenTimeout(token), token.equals(currentToken));
        }).filter(java.util.Objects::nonNull).toList();
    }

    public void revoke(long userId, String sessionId) {
        for (String token : StpUtil.getTokenValueListByLoginId(userId)) {
            SaSession session = StpUtil.getStpLogic().getTokenSessionByToken(token, false);
            if (session != null && sessionId.equals(session.get(SESSION_ID))) {
                session.set(REVOKED, true);
                StpUtil.logoutByTokenValue(token);
                return;
            }
        }
        throw new BizException(CommonErrorCode.NOT_FOUND);
    }

    public void revokeAll(long userId) {
        StpUtil.logout(userId);
    }

    public void revokeAllAfterCommit(long userId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("撤销全部会话必须在持久版本更新事务中安排");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    revokeAll(userId);
                } catch (RuntimeException e) {
                    log.warn("账号版本已持久更新，会话撤销需重试: userId={}", userId);
                }
            }
        });
    }

    public record Device(String id, Instant createdAt, long expiresInSeconds, boolean current) {
    }
}

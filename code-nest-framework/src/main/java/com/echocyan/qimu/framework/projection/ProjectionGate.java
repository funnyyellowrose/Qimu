package com.echocyan.qimu.framework.projection;

import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronization;
import java.util.List;
import java.util.UUID;

/** 所有事实写入与投影 worker 持共享行锁到事务结束；维护独占锁构成跨实例排空屏障。 */
@Component
@DependsOnDatabaseInitialization
@RequiredArgsConstructor
public class ProjectionGate implements SmartInitializingSingleton, org.springframework.context.SmartLifecycle {
    private final JdbcTemplate jdbc;
    private List<ProjectionRecoveryCheck> recoveryChecks = List.of();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRecoveryChecks(List<ProjectionRecoveryCheck> checks) {
        this.recoveryChecks = List.copyOf(checks);
    }
    private String instanceId = UUID.randomUUID().toString();
    private volatile boolean running;
    public record State(String state, String phase, long epoch, long recoveryId, boolean initialized) { }

    public String instanceId() { return instanceId; }

    @Override public void afterSingletonsInstantiated() { register(); }

    public void register() {
        jdbc.update("INSERT IGNORE INTO projection_instance(instance_id) VALUES (?)", instanceId);
        heartbeat();
        running=true;
    }

    @Override public boolean isRunning() { return running; }
    @Override public void start() {
        if (!running) { instanceId=UUID.randomUUID().toString(); register(); }
    }
    @Override public void stop() { close(); }

    public State state() { return read(TransactionSynchronizationManager.isActualTransactionActive() ? "FOR SHARE" : ""); }

    private State read(String lock) {
        return jdbc.queryForObject("SELECT * FROM projection_control WHERE id=1 " + lock,
                (rs, n) -> new State(rs.getString("state"), rs.getString("phase"), rs.getLong("epoch"),
                        rs.getLong("recovery_id"), rs.getBoolean("initialized")));
    }

    public long enter() {
        requireTransaction();
        // 同一事务已持控制行共享锁，无须为每个指标重复查询；同步器随 REQUIRES_NEW 挂起和恢复。
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof Admission admission && admission.owner == this && admission.valid) {
                return admission.epoch;
            }
        }
        // 外层仅锁控制行；子查询保持非锁定读取，避免业务事务阻塞实例心跳。
        long epoch = jdbc.queryForObject("SELECT c.state,c.epoch,"
                        + "(SELECT active FROM projection_instance WHERE instance_id=?) AS instance_active "
                        + "FROM projection_control c WHERE c.id=1 FOR SHARE",
                (rs, n) -> {
                    if (!"RUNNING".equals(rs.getString("state")) || !rs.getBoolean("instance_active")) {
                        throw new BizException(CommonErrorCode.MAINTENANCE);
                    }
                    return rs.getLong("epoch");
                }, instanceId);
        TransactionSynchronizationManager.registerSynchronization(new Admission(this, epoch));
        return epoch;
    }

    private static final class Admission implements TransactionSynchronization {
        private final ProjectionGate owner;
        private final long epoch;
        private boolean valid = true;
        private Admission(ProjectionGate owner, long epoch) { this.owner = owner; this.epoch = epoch; }
    }

    public long begin() {
        requireTransaction();
        for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof Admission admission && admission.owner == this) admission.valid = false;
        }
        State current = read("FOR UPDATE");
        if (!"RUNNING".equals(current.state())) return current.recoveryId();
        recoveryChecks.forEach(ProjectionRecoveryCheck::checkBeforeRebuild);
        long recoveryId = current.recoveryId() + 1;
        jdbc.update("UPDATE projection_control SET state='RECOVERING',phase='DRAINING',recovery_id=?,"
                + "started_at=NOW(3),updated_at=NOW(3) WHERE id=1", recoveryId);
        return recoveryId;
    }

    public State lockRecovery() {
        requireTransaction();
        State current = read("FOR UPDATE");
        if (!"RECOVERING".equals(current.state())) throw new BizException(CommonErrorCode.CONFLICT);
        if (!unacknowledged(current.recoveryId()).isEmpty()) throw new BizException(CommonErrorCode.CONFLICT);
        return current;
    }

    public List<String> unacknowledged(long recoveryId) {
        return jdbc.queryForList("SELECT instance_id FROM projection_instance WHERE active=TRUE "
                + "AND acknowledged<>? ORDER BY instance_id", String.class, recoveryId);
    }

    @Scheduled(fixedDelayString="${counter.heartbeat-ms:1000}")
    public void heartbeat() {
        State current = state();
        jdbc.update("UPDATE projection_instance SET heartbeat_at=NOW(3),acknowledged=? WHERE instance_id=? AND active=TRUE",
                "RECOVERING".equals(current.state()) ? current.recoveryId() : -1, instanceId);
    }

    @PreDestroy public void close() {
        jdbc.update("UPDATE projection_instance SET active=FALSE WHERE instance_id=?", instanceId);
        running=false;
    }

    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("投影边界必须参与业务事务");
        }
    }
}

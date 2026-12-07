package com.echocyan.qimu.framework.mq;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import com.echocyan.qimu.common.result.PageResult;
import com.echocyan.qimu.common.util.DateTimes;
import com.echocyan.qimu.framework.auth.PermissionGuard;
import com.echocyan.qimu.framework.audit.AuditLogService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;

/** 操作接口不返回消息正文；重放只重新调度原记录，不生成新消息 ID。 */
@Service
public class OutboxOperations extends ServiceImpl<MqOutboxMapper, MqOutbox> {
    private final PermissionGuard guard;
    private final AuditLogService audit;

    public OutboxOperations(PermissionGuard guard, AuditLogService audit, MeterRegistry registry) {
        this.guard = guard;
        this.audit = audit;
        registry.gauge("mq.outbox.failed", this, self -> self.lambdaQuery()
                .eq(MqOutbox::getStatus, OutboxStatus.FAILED).count());
    }

    public record Summary(Long id, String routingKey, String eventType, OutboxStatus status,
                          int retryCount, LocalDateTime createdAt, LocalDateTime nextRetryAt) { }

    public PageResult<Summary> list(long operatorId, OutboxStatus status, long page, long size) {
        guard.require(operatorId, "ops:replay");
        var result = lambdaQuery().eq(status != null, MqOutbox::getStatus, status)
                .orderByDesc(MqOutbox::getId).page(new Page<>(page, size));
        return new PageResult<>(result.getRecords().stream().map(row -> new Summary(row.getId(), row.getRoutingKey(),
                row.getEventType(), row.getStatus(), row.getRetryCount(), row.getCreatedAt(), row.getNextRetryAt()))
                .toList(), result.getTotal(), page, size);
    }

    @Transactional
    public void replay(long operatorId, long id) {
        guard.require(operatorId, "ops:replay");
        MqOutbox row = lambdaQuery().eq(MqOutbox::getId, id).last("FOR UPDATE").one();
        if (row == null) throw new BizException(CommonErrorCode.NOT_FOUND);
        if (row.getStatus() != OutboxStatus.FAILED || row.getCreatedAt().isBefore(DateTimes.now().minusHours(12))) {
            throw new BizException(CommonErrorCode.CONFLICT);
        }
        row.setStatus(OutboxStatus.PENDING);
        row.setRetryCount(0);
        row.setNextRetryAt(DateTimes.now());
        updateById(row);
        audit.record(operatorId, "OUTBOX_REPLAY", "MQ_OUTBOX", String.valueOf(id));
    }
}

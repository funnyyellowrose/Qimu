package com.echocyan.qimu.framework.audit;

import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 审计必须参与调用方事务，写入失败不允许业务单独提交。 */
@Service
public class AuditLogService extends ServiceImpl<AuditLogMapper, AuditLog> {

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(long operatorId, String action, String targetType, String targetId) {
        AuditLog log = new AuditLog();
        log.setOperatorId(operatorId);
        log.setAction(action);
        log.setTargetType(targetType);
        log.setTargetId(targetId);
        save(log);
    }
}

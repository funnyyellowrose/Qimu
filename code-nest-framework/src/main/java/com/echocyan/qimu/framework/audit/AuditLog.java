package com.echocyan.qimu.framework.audit;

import com.echocyan.qimu.framework.mybatis.AuditableEntity;
import lombok.Getter;
import lombok.Setter;

/** 审计只存操作与目标标识，不存请求体和凭证。 */
@Getter
@Setter
public class AuditLog extends AuditableEntity {
    private Long id;
    private Long operatorId;
    private String action;
    private String targetType;
    private String targetId;
}

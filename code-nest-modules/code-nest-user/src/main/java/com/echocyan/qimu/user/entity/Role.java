package com.echocyan.qimu.user.entity;

import com.echocyan.qimu.framework.mybatis.AuditableEntity;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class Role extends AuditableEntity {
    private Long id;
    private String code;
    private String name;
}

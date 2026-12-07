package com.echocyan.qimu.user.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.echocyan.qimu.framework.mybatis.AuditableEntity;
import lombok.Getter;
import lombok.Setter;

/**
 * 用户持久化实体。
 * <p>
 * 映射数据库 {@code user} 表，继承 {@link AuditableEntity} 具备创建与更新时间审计字段。
 */
@Getter
@Setter
@TableName("`user`")
public class User extends AuditableEntity {

    /**
     * 用户 ID（雪花算法生成主键）。
     */
    private Long id;

    /**
     * 登录用户名（唯一索引约束，注册后不可修改）。
     */
    private String username;

    /**
     * 密码 BCrypt 哈希值。
     */
    private String passwordHash;

    /**
     * 用户昵称。
     */
    private String nickname;

    /**
     * 头像图片 URL 地址。
     */
    private String avatarUrl;
    private Long avatarMediaId;

    /**
     * 个人简介。
     */
    private String bio;

    /** 主库安全状态，不由用户资料更新入口写入。 */
    private String status;

    /** 修改密码和封禁时递增，旧 token 不能随解封复活。 */
    private Long authVersion;
    private String email;
    private Boolean emailVerified;
}


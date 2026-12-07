ALTER TABLE `user`
    ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE 或 BANNED',
    ADD COLUMN auth_version BIGINT NOT NULL DEFAULT 0 COMMENT '凭证失效版本';

CREATE TABLE role
(
    id BIGINT NOT NULL PRIMARY KEY,
    code VARCHAR(48) NOT NULL,
    name VARCHAR(64) NOT NULL,
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    UNIQUE KEY uk_role_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE permission
(
    id BIGINT NOT NULL PRIMARY KEY,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(64) NOT NULL,
    created_at DATETIME(3) NOT NULL,
    updated_at DATETIME(3) NOT NULL,
    UNIQUE KEY uk_permission_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE user_role
(
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (user_id, role_id),
    KEY idx_user_role_role (role_id, user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE role_permission
(
    role_id BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (role_id, permission_id),
    KEY idx_role_permission_permission (permission_id, role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE security_guard
(
    id INT NOT NULL PRIMARY KEY,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='管理权限变更串行边界，保护最后一名有效管理员';

INSERT INTO security_guard (id) VALUES (1);
INSERT INTO role (id, code, name, created_at, updated_at) VALUES
    (1, 'USER', '普通用户', NOW(3), NOW(3)),
    (2, 'MODERATOR', '运营审核员', NOW(3), NOW(3)),
    (3, 'ADMIN', '管理员', NOW(3), NOW(3));
INSERT INTO permission (id, code, name, created_at, updated_at) VALUES
    (1, 'role:assign', '分配用户角色', NOW(3), NOW(3)),
    (2, 'role:manage', '管理角色权限', NOW(3), NOW(3)),
    (3, 'permission:read', '查看权限目录', NOW(3), NOW(3)),
    (4, 'user:read', '查看账号列表', NOW(3), NOW(3)),
    (5, 'user:ban', '封禁与解封账号', NOW(3), NOW(3)),
    (6, 'audit:read', '查看管理审计', NOW(3), NOW(3)),
    (7, 'article:moderate', '治理文章和评论', NOW(3), NOW(3)),
    (8, 'report:handle', '处理举报', NOW(3), NOW(3)),
    (9, 'taxonomy:manage', '管理分类标签', NOW(3), NOW(3)),
    (10, 'ops:replay', '受控任务和消息操作', NOW(3), NOW(3));
INSERT INTO role_permission (role_id, permission_id) SELECT 3, id FROM permission;
INSERT INTO role_permission (role_id, permission_id) VALUES (2, 7), (2, 8);
INSERT INTO user_role (user_id, role_id) SELECT id, 1 FROM `user`;

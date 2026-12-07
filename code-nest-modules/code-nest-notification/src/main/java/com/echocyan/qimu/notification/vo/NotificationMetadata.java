package com.echocyan.qimu.notification.vo;
import com.echocyan.qimu.notification.entity.NotificationType;
import java.time.LocalDateTime;

/** 列表不携带作者或关联内容，不能提前下载正文。 */
public record NotificationMetadata(Long id, NotificationType type, boolean read, LocalDateTime createdAt) { }

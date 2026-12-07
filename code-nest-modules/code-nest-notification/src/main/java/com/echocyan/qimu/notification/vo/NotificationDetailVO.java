package com.echocyan.qimu.notification.vo;

/** 详情成功返回后签发短期阅读凭证，仅确认这条通知。 */
public record NotificationDetailVO(NotificationVO notification, String articleContent, String receipt) { }

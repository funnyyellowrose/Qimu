package com.echocyan.qimu.social.vo;

import java.time.LocalDateTime;

/** 版本属于当前关注记录，取关后不保留有效提醒资格。 */
public record SubscriptionVO(boolean following, boolean notifyEnabled, LocalDateTime enabledSince, Integer version) { }

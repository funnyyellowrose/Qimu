package com.echocyan.qimu.article.api.event;

import com.echocyan.qimu.framework.mq.DomainEvent;

/**
 * 文章发布领域事件。
 * <p>
 * 每轮草稿发布触发，路由键为 {@code article.published}；重复发布或后续编辑不触发。
 * 订阅提醒只允许 initialPublication() 为 true 的事件。
 *
 * @param articleId 本轮发布的文章 ID
 * @param authorId  文章作者用户 ID
 */
@DomainEvent("article.published")
public record ArticlePublishedEvent(long articleId, long authorId, Long publishRevision) {
    public ArticlePublishedEvent {
        if (publishRevision==null) publishRevision=1L;
    }
    public ArticlePublishedEvent(long articleId, long authorId) {
        this(articleId, authorId, 1L);
    }

    public boolean initialPublication() {
        return publishRevision == 1;
    }
}

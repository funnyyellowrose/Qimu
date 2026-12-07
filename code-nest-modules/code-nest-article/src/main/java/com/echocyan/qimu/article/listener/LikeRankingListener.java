package com.echocyan.qimu.article.listener;

import com.echocyan.qimu.article.api.event.*;
import com.echocyan.qimu.article.service.ArticleRankingEligibility;
import com.echocyan.qimu.counter.api.CounterRankingApi;
import com.echocyan.qimu.framework.mq.EventQueues;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.rabbit.annotation.*;
import org.springframework.context.annotation.Bean;
import org.springframework.stereotype.Component;

/** 事件只作为唤醒，重查当前版本，资格更新自身幂等且允许安全重试。 */
@Component
@RabbitListener(queues=LikeRankingListener.QUEUE)
@RequiredArgsConstructor
public class LikeRankingListener {
    static final String QUEUE="article.like-ranking";
    private final ArticleRankingEligibility eligibility;
    private final CounterRankingApi ranking;
    @Bean static Declarables likeRankingQueue(){return EventQueues.declare(QUEUE,LikeRankingListener.class);}
    @RabbitHandler public void published(ArticlePublishedEvent e){refresh(e.articleId());}
    @RabbitHandler public void updated(ArticleUpdatedEvent e){refresh(e.articleId());}
    @RabbitHandler public void deleted(ArticleDeletedEvent e){refresh(e.articleId());}
    private void refresh(long id){var state=eligibility.current(id);if(state!=null)ranking.setEligibility(id,state.eligible(),state.version());}
}

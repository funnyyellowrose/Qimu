package com.echocyan.qimu.social.service;

import com.echocyan.qimu.article.api.*;
import com.echocyan.qimu.common.result.*;
import com.echocyan.qimu.counter.api.*;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import java.util.*;

/** 有界推拉 Feed；普通作者推活跃箱，大 V/未知等级读取时拉，历史显式查主库。 */
@Component
public class FeedStore implements SmartInitializingSingleton,CounterProjectionObserver {
    private final FeedBoxes boxes;
    private final BigAuthors big;
    private final FollowerGraph graph;
    private final ArticleApi articles;
    private final MeterRegistry metrics;
    private final long pushBudget;
    @Autowired
    public FeedStore(StringRedisTemplate redis,FollowerGraph graph,ArticleApi articles,MeterRegistry metrics,
                     @Value("${feed.big-author-threshold}") long threshold) {
        this(redis,graph,articles,metrics,"feed:v2",threshold);
    }
    public FeedStore(StringRedisTemplate redis,FollowerGraph graph,ArticleApi articles,MeterRegistry metrics,String prefix,long threshold) {
        boxes=new FeedBoxes(redis,prefix,metrics);big=new BigAuthors(redis,graph,prefix,threshold);
        this.graph=graph;this.articles=articles;this.metrics=metrics;pushBudget=threshold;
    }
    public void addArticle(long id,long author) {
        Optional<ArticleState> state=articles.findPublished(id);
        if(state.isEmpty()){boxes.removeFromOutbox(author,id);return;}
        boxes.addToOutbox(state.get());
        if(big.isBig(author))return;
        long after=0,scanned=0;
        while(scanned<pushBudget) {
            int limit=(int)Math.min(1000,pushBudget-scanned);
            var fans=graph.listFollowerIds(author,after==0?null:after,limit);
            metrics.counter("feed.fanout.pages").increment();
            if(fans.isEmpty())break;
            metrics.counter("feed.fanout.recipients").increment(boxes.pushToInboxes(fans,state.get()));
            scanned+=fans.size();after=fans.getLast();
            if(fans.size()<limit)return;
        }
        // 等级投影可能滞后；超出有界推送预算后提升为保守拉模式，避免扫描百万关系。
        big.forcePull(author);
        metrics.counter("feed.fanout.budget-exhausted").increment();
    }
    public void removeArticle(long id,long author){boxes.removeFromOutbox(author,id);}
    public void follow(long user,long author){boxes.mergeOutboxIntoInbox(user,author);}
    /** 取关由读取门禁立即过滤；保留缓存候选直到过期，防止晚到旧事件擦除重新关注后的内容。 */
    public void unfollow(long user,long author){ }
    public void followersChanged(long author,long count,long epoch,long version){big.update(author,count,epoch,version);}
    @Override public void changed(CounterMetric metric,long id,long value,long epoch,long version) {
        if(metric==CounterMetric.USER_FOLLOWER)followersChanged(id,value,epoch,version);
    }
    public TimelinePage<ArticleItem> read(long user,String cursor,int size) {
        return metrics.timer("feed.read").record(() -> {
            var before=TimelineCursor.decode(cursor);
            var snapshot=metrics.timer("feed.phase.followings").record(() -> graph.followedAuthors(user));
            List<Long> authors=snapshot.authors();
            if(authors.isEmpty())return TimelinePage.empty();
            var selection=metrics.timer("feed.phase.modes").record(() -> big.among(authors));
            var pulled=selection.pulled();
            metrics.timer("feed.phase.inbox").record(() -> {
                boxes.renewOrRebuildInbox(user,authors.stream().filter(id -> !pulled.contains(id)).toList(),snapshot.version());
                selection.warming().forEach(author -> boxes.mergeOutboxIntoInbox(user,author));
            });
            // 首页全局前 N 条只可能来自各箱前 N 条；游标页保留全量有界候选以精确切分同时间 ID。
            int perBox=before==null?size+1:FeedBoxes.INBOX_CAP;
            var rows=metrics.timer("feed.phase.candidates").record(() -> boxes.readEntries(user,pulled,perBox))
                    .stream().filter(row -> before==null || row.compareTo(before)<0).limit(size+1L).toList();
            boolean more=rows.size()>size;var page=rows.stream().limit(size).toList();
            var followed=Set.copyOf(authors);
            var items=metrics.timer("feed.phase.hydrate").record(() -> articles.listPublishedItems(page.stream().map(TimelineCursor::id).toList())).stream()
                    .filter(item -> item.author()!=null && followed.contains(item.author().id())).toList();
            return new TimelinePage<>(items,page.isEmpty()?null:page.getLast().encode(),more);
        });
    }
    public TimelinePage<ArticleItem> history(long user,String cursor,int size) {
        var page=articles.history(graph.listAllFollowedAuthorIds(user),cursor,size);
        return new TimelinePage<>(articles.listPublishedItems(page.list().stream().map(ArticleState::id).toList()),page.nextCursor(),page.hasMore());
    }
    @Override public void afterSingletonsInstantiated() {
        big.rebuildIfAbsent();
        if(boxes.outboxesReady())return;
        Long after=null;
        while(true) {
            var page=articles.listPublishedStates(after,1000);
            if(page==null || page.isEmpty())break;
            boxes.addToOutboxes(page);after=page.getLast().id();
        }
        boxes.markOutboxesReady();
    }
}

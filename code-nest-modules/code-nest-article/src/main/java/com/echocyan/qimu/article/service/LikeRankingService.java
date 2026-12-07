package com.echocyan.qimu.article.service;

import com.echocyan.qimu.article.api.*;
import com.echocyan.qimu.counter.api.CounterRankingApi;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 最多读取 500 候选补足可见 Top100；同次分数覆盖展示项点赞数。 */
@Service
@RequiredArgsConstructor
public class LikeRankingService {
    private final CounterRankingApi ranking;
    private final ArticleApi articles;
    public record Item(Long articleId,long score,ArticleItem article) { }
    public record Board(List<Item> list,long updatedAt,boolean degraded) { }
    public Board top(int size) {
        var snapshot = ranking.top(size);
        var board = visibleBoard(snapshot, size);
        if (board.list().size() == size || snapshot.entries().size() < size) {
            return board;
        }
        // 可见性过滤造成缺额时重新取完整候选，返回项和时间戳全部取自新的快照。
        return visibleBoard(ranking.top(500), size);
    }

    private Board visibleBoard(CounterRankingApi.Snapshot snapshot, int size) {
        var visible=articles.listPublishedItems(snapshot.entries().stream().map(CounterRankingApi.Entry::articleId).toList())
                .stream().collect(Collectors.toMap(ArticleItem::id,Function.identity()));
        List<Item> items=new ArrayList<>();
        for(var entry:snapshot.entries()) {
            var a=visible.get(entry.articleId());if(a==null)continue;
            var counts=new ArticleCounts(entry.score(),a.counts().favoriteCount(),a.counts().commentCount(),a.counts().viewCount());
            items.add(new Item(a.id(),entry.score(),new ArticleItem(a.id(),a.title(),a.summary(),a.coverUrl(),a.category(),
                    a.status(),a.publishedAt(),a.author(),counts)));
            if(items.size()==size)break;
        }
        return new Board(items,snapshot.updatedAt(),snapshot.degraded());
    }
}

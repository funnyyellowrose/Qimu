package com.echocyan.qimu.social.service;

import com.echocyan.qimu.common.exception.BizException;
import com.echocyan.qimu.common.exception.CommonErrorCode;
import com.echocyan.qimu.social.mapper.FollowMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.util.List;

/** 用主库版本验证本地关系缓存；不接受外层事务的旧快照或未提交关系。 */
@Component
public class FollowGraphReader {
    private record Key(long reader,long version) { }
    private static class GraphChanged extends RuntimeException { }
    private final FollowMapper mapper;
    private final Counter loads;
    private final Cache<Key,List<Long>> cache=Caffeine.newBuilder().maximumWeight(131072)
            .weigher((Key key,List<Long> authors) -> 32+authors.size())
            .expireAfterWrite(Duration.ofMinutes(5)).build();

    public FollowGraphReader(FollowMapper mapper,MeterRegistry metrics) {
        this.mapper=mapper;loads=metrics.counter("feed.followings.loads");
    }

    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public FollowerGraph.FollowingSnapshot snapshot(long reader) {
        for(int attempt=0;attempt<3;attempt++) {
            long version=version(reader);
            var key=new Key(reader,version);
            try {
                List<Long> authors=cache.get(key,ignored -> {
                    loads.increment();
                    List<Long> loaded=List.copyOf(mapper.followedAuthorIds(reader));
                    // 加载期间关系可能已提交变更；旧列表不能挂到新版本，反之亦然。
                    if(version(reader)!=version)throw new GraphChanged();
                    return loaded;
                });
                return new FollowerGraph.FollowingSnapshot(version,authors);
            } catch(GraphChanged changed) {cache.invalidate(key);}
        }
        throw new BizException(CommonErrorCode.CONFLICT);
    }

    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    public long currentVersion(long reader) {return version(reader);}

    private long version(long reader) {
        Long value=mapper.followingVersion(reader);
        return value==null?0:value;
    }
}

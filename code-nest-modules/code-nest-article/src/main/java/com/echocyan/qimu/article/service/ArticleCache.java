package com.echocyan.qimu.article.service;

import com.echocyan.qimu.article.api.ArticleBrief;
import com.echocyan.qimu.article.api.CategoryBrief;
import com.echocyan.qimu.article.entity.Article;
import com.echocyan.qimu.article.vo.TagVO;
import com.echocyan.qimu.framework.cache.BloomFilter;
import com.echocyan.qimu.framework.cache.RedisLoadingCache;
import com.echocyan.qimu.framework.cache.TwoLevelCache;
import com.echocyan.qimu.framework.cache.TwoLevelCaches;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 文章缓存管理组件，维护 Redis 详情与两级摘要缓存。
 */
@Component
public class ArticleCache {

    private final BloomFilter bloomFilter;
    private final RedisLoadingCache<Detail> details;
    private final TwoLevelCache<ArticleBrief> briefs;
    private final TwoLevelCache<CategoryBrief> categories;

    ArticleCache(TwoLevelCaches caches) {
        this.bloomFilter = caches.bloomFilter("article");
        this.details = caches.createLoadingCache("article:detail", Detail.class, bloomFilter);
        this.briefs = caches.createTwoLevel("article:brief", ArticleBrief.class, null);
        this.categories = caches.createTwoLevel("article:category:brief", CategoryBrief.class, null);
    }

    /** 分类名称采用既有双层缓存及跨实例失效，不缓存启用状态。 */
    public Map<Long, CategoryBrief> getCategoryBriefs(Collection<Long> ids,
                                                    Function<Collection<Long>, Map<Long, CategoryBrief>> loader) {
        return categories.getAll(ids, loader);
    }

    /** 分类更新提交后淘汰名称，包括暂时无文章引用时的合法重命名。 */
    public void evictCategory(long id) {
        categories.evict(id);
    }

    /**
     * 读取文章详情缓存。
     *
     * @param id     文章 ID
     * @param loader 缓存未命中时的回源加载函数
     * @return 文章详情缓存项；未命中且加载为空时返回 {@code null}
     */
    public Detail getDetail(long id, Function<Long, Detail> loader) {
        return details.get(id, loader);
    }

    /**
     * 批量读取文章摘要缓存。
     *
     * @param ids    文章 ID 集合
     * @param loader 缺失键的回源加载函数
     * @return 文章 ID 与摘要投影的映射
     */
    public Map<Long, ArticleBrief> getBriefs(Collection<Long> ids,
                                             Function<Collection<Long>, Map<Long, ArticleBrief>> loader) {
        return briefs.getAll(ids, loader);
    }

    /**
     * 将文章 ID 添加至布隆过滤器。
     *
     * @param id 文章 ID
     */
    public void added(long id) {
        bloomFilter.add(id);
    }

    /**
     * 淘汰指定文章的详情与摘要缓存。
     *
     * @param id 文章 ID
     */
    public void evict(long id) {
        details.evict(id);
        briefs.evict(id);
    }

    public void evictBrief(long id) {
        briefs.evict(id);
    }

    /**
     * 当布隆过滤器不存在时执行全量重建。
     *
     * @param idsAfter 游标分页拉取文章 ID 的回调函数
     */
    public void rebuildBloomFilterIfAbsent(Function<Long, List<Long>> idsAfter) {
        bloomFilter.rebuildIfAbsent(idsAfter);
    }

    /**
     * 文章详情缓存结构。
     *
     * @param article  文章实体
     * @param content  Markdown 正文
     * @param category 所属分类
     * @param tags     关联标签列表
     */
    public record Detail(Article article, String content, CategoryBrief category, List<TagVO> tags) {
    }
}

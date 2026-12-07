package com.echocyan.qimu.article.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.echocyan.qimu.article.entity.Article;
import com.echocyan.qimu.counter.api.IdCount;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Collection;

/**
 * 文章 Mapper 接口。
 */
@Mapper
public interface ArticleMapper extends BaseMapper<Article> {

    /** 缓存门禁只传输主键；状态按字节比较，保持原 Java 精确匹配规则。 */
    @Select("""
            <script>
            SELECT id FROM article
            WHERE status=1 AND CAST(moderation_status AS BINARY)=CAST('VISIBLE' AS BINARY) AND deleted=0 AND id IN
            <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>
            </script>
            """)
    List<Long> selectVisibleIds(@Param("ids") Collection<Long> ids);

    /**
     * 批量统计各作者已发布的有效文章数。
     *
     * @param afterId 作者 ID 游标
     * @param limit   单批记录数
     * @return 统计结果列表
     */
    @Select("""
            SELECT author_id, COUNT(*) FROM article
            WHERE author_id > #{afterId} AND status = 1 AND deleted = 0 AND moderation_status='VISIBLE'
            GROUP BY author_id ORDER BY author_id LIMIT #{limit}
            """)
    List<IdCount> countPublishedByAuthor(long afterId, int limit);

    /**
     * 根据主键查询文章实体（包含已删除记录）。
     *
     * @param id 文章 ID
     * @return 文章实体；若不存在则返回 {@code null}
     */
    @Select("SELECT * FROM article WHERE id = #{id}")
    Article selectByIdIncludingDeleted(long id);

    /**
     * 游标查询指定时间后更新的文章（包含已删除记录），按 ID 升序。
     *
     * @param since   更新时间起始下限
     * @param afterId 文章 ID 游标
     * @param limit   单批记录数
     * @return 变更文章列表
     */
    @Select("""
            SELECT * FROM article
            WHERE updated_at >= #{since} AND id > #{afterId}
            ORDER BY id LIMIT #{limit}
            """)
    List<Article> selectUpdatedSinceIncludingDeleted(LocalDateTime since, long afterId, int limit);
}

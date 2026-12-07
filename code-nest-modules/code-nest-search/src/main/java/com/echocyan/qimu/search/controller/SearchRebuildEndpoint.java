package com.echocyan.qimu.search.controller;

import com.echocyan.qimu.search.service.ArticleIndex;
import com.echocyan.qimu.search.service.ArticleIndex.RebuildResult;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * 搜索索引全量重建管理端点。
 * <p>
 * 旧 Actuator 写入口返回 410；使用带权限和审计的管理 REST API。
 */
@Component
@Endpoint(id = "search-rebuild")
@RequiredArgsConstructor
class SearchRebuildEndpoint {

    private final ArticleIndex articleIndex;

    /**
     * 拒绝旧版无账号上下文的调用。
     *
     * @return 410 Gone
     */
    @WriteOperation
    public WebEndpointResponse<RebuildResult> rebuild() {
        return new WebEndpointResponse<>(HttpStatus.GONE.value());
    }
}

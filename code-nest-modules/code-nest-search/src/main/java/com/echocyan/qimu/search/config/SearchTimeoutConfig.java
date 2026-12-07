package com.echocyan.qimu.search.config;

import org.springframework.boot.elasticsearch.autoconfigure.Rest5ClientBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.apache.hc.core5.util.Timeout;
import java.time.Duration;

/** Rest5 的响应等待另设边界，避免仅设置 socket 超时仍长期占用请求。 */
@Configuration(proxyBeanMethods=false)
public class SearchTimeoutConfig {
    @Bean Rest5ClientBuilderCustomizer searchTimeouts(@Value("${search.response-timeout:3s}") Duration response) {
        return new Rest5ClientBuilderCustomizer() {
            @Override public void customize(co.elastic.clients.transport.rest5_client.low_level.Rest5ClientBuilder builder) { }
            @Override public void customize(org.apache.hc.client5.http.config.RequestConfig.Builder builder) {
                builder.setResponseTimeout(Timeout.ofMilliseconds(response.toMillis()));
                builder.setConnectionRequestTimeout(Timeout.ofSeconds(2));
            }
        };
    }
}

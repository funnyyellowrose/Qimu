package com.echocyan.qimu.framework.observability;

import com.echocyan.qimu.framework.projection.ProjectionGate;
import org.springframework.boot.health.contributor.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Redis 可连接并不代表已重建精确计数；维护时必须从就绪流量移除。 */
@Component("projectionHealthIndicator")
public class ProjectionHealthIndicator implements HealthIndicator {
    private final ProjectionGate gate;
    private final StringRedisTemplate redis;
    public ProjectionHealthIndicator(ProjectionGate gate,StringRedisTemplate redis){this.gate=gate;this.redis=redis;}
    @Override public Health health(){
        try {
            var state=gate.state();
            boolean available="RUNNING".equals(state.state()) && state.initialized()
                    && "ready".equals(redis.opsForValue().get("counter:ready:"+state.epoch()));
            return available?Health.up().build():Health.outOfService().build();
        } catch(RuntimeException failure){return Health.down().build();}
    }
}

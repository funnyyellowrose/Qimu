package com.echocyan.qimu.framework.observability;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.concurrent.atomic.AtomicReference;

/** 定时快照避免抓取线程无限等待数据库，采样时间另有指标避免把旧值当作健康。 */
@Component
public class OperationsMetrics {
    private final JdbcTemplate jdbc;
    private final HealthEndpoint health;
    private final AtomicReference<Double> ready=new AtomicReference<>(0d);
    private final AtomicReference<Double> pending=new AtomicReference<>(0d);
    private final AtomicReference<Double> failed=new AtomicReference<>(0d);
    private final AtomicReference<Double> oldest=new AtomicReference<>(0d);
    private final AtomicReference<Double> sampled=new AtomicReference<>(0d);
    public OperationsMetrics(JdbcTemplate jdbc,HealthEndpoint health,MeterRegistry meters){
        this.jdbc=jdbc;this.health=health;
        meters.gauge("operations.readiness",ready,AtomicReference::get);
        meters.gauge("outbox.pending",pending,AtomicReference::get);
        meters.gauge("outbox.failed",failed,AtomicReference::get);
        meters.gauge("outbox.oldest.seconds",oldest,AtomicReference::get);
        meters.gauge("operations.sample.timestamp",sampled,AtomicReference::get);
    }
    @Scheduled(fixedDelayString="${operations.sample-ms:5000}",initialDelay=5000)
    public void sample(){
        try {
            var state=health.healthForPath("readiness");
            ready.set(state!=null && "UP".equals(state.getStatus().getCode())?1d:0d);
            pending.set(jdbc.queryForObject("SELECT COUNT(*) FROM mq_outbox WHERE status=0",Double.class));
            failed.set(jdbc.queryForObject("SELECT COUNT(*) FROM mq_outbox WHERE status=2",Double.class));
            oldest.set(jdbc.queryForObject("SELECT COALESCE(MAX(TIMESTAMPDIFF(SECOND,created_at,NOW())),0) FROM mq_outbox WHERE status=0",Double.class));
            sampled.set(System.currentTimeMillis()/1000d);
        } catch(RuntimeException failure){ready.set(0d);}
    }
}

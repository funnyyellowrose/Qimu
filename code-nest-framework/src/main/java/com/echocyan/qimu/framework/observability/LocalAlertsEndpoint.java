package com.echocyan.qimu.framework.observability;

import org.springframework.boot.actuate.endpoint.annotation.*;
import org.springframework.boot.actuate.endpoint.web.annotation.RestControllerEndpoint;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.*;

/** 本地演练接收路径；只保存有界的告警名称和状态，不接入外部消息平台。 */
@Component
@RestControllerEndpoint(id="localalerts")
@ConditionalOnProperty(name="operations.local-alert-receiver-enabled",havingValue="true")
public class LocalAlertsEndpoint {
    private final Deque<Received> history=new ArrayDeque<>();
    public record Received(Instant receivedAt,String name,String status) { }
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public synchronized void receive(@RequestBody Map<String,Object> payload){
        Object labels=payload.get("groupLabels");
        Object name=labels instanceof Map<?,?> map?map.get("alertname"):null;
        String status=String.valueOf(payload.get("status"));
        if(!(name instanceof String text) || !text.matches("[A-Za-z0-9_]{1,80}") || !Set.of("firing","resolved").contains(status))
            throw new IllegalArgumentException("Invalid alert group");
        history.addLast(new Received(Instant.now(),text,status));
        while(history.size()>200)history.removeFirst();
    }
    @GetMapping public synchronized List<Received> received(){return List.copyOf(history);}
}

package com.echocyan.qimu.framework.observability;

import org.slf4j.MDC;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** 仅接收固定长度十六进制标识，避免外部输入污染日志；作用域结束恢复线程上下文。 */
public final class TraceContext implements AutoCloseable {
    private final String previous=MDC.get("traceId");
    private TraceContext(String id){MDC.put("traceId",id);}
    public static String normalize(String candidate){
        return candidate!=null && candidate.matches("[a-f0-9]{32}")?candidate:UUID.randomUUID().toString().replace("-","");
    }
    public static String current(){return normalize(MDC.get("traceId"));}
    public static TraceContext open(String id){return new TraceContext(normalize(id));}
    public static String legacy(String messageId){
        return UUID.nameUUIDFromBytes(("legacy:"+messageId).getBytes(StandardCharsets.UTF_8)).toString().replace("-","");
    }
    @Override public void close(){if(previous==null)MDC.remove("traceId");else MDC.put("traceId",previous);}
}

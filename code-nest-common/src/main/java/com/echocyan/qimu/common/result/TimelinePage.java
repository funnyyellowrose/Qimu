package com.echocyan.qimu.common.result;
import java.util.List;

/** 时间复合游标分页；末页仍保留游标，可用于显式请求更早历史。 */
public record TimelinePage<T>(List<T> list,String nextCursor,boolean hasMore) {
    public static <T> TimelinePage<T> empty(){return new TimelinePage<>(List.of(),null,false);}
}

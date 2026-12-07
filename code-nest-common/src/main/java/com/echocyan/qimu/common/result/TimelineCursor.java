package com.echocyan.qimu.common.result;
import com.echocyan.qimu.common.exception.*;
import com.echocyan.qimu.common.util.DateTimes;
import java.time.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** score 仅用微秒时间，雪花 ID 只参与精确同分比较。 */
public record TimelineCursor(long micros,long id) implements Comparable<TimelineCursor> {
    public static TimelineCursor of(LocalDateTime time,long id) {
        Instant instant=time.atZone(DateTimes.ZONE).toInstant();
        return new TimelineCursor(instant.getEpochSecond()*1_000_000L+instant.getNano()/1000,id);
    }
    public LocalDateTime time(){return LocalDateTime.ofInstant(Instant.ofEpochSecond(micros/1_000_000,(micros%1_000_000)*1000),DateTimes.ZONE);}
    public String encode(){return Base64.getUrlEncoder().withoutPadding().encodeToString((micros+":"+id).getBytes(StandardCharsets.US_ASCII));}
    public static TimelineCursor decode(String value) {
        if(value==null)return null;
        try {
            if(value.length()>100)throw new IllegalArgumentException();
            String[] parts=new String(Base64.getUrlDecoder().decode(value),StandardCharsets.US_ASCII).split(":",-1);
            if(parts.length!=2)throw new IllegalArgumentException();
            var cursor=new TimelineCursor(Long.parseLong(parts[0]),Long.parseLong(parts[1]));
            if(cursor.micros()<0 || cursor.micros()>9_007_199_254_740_991L || cursor.id()<1)throw new IllegalArgumentException();
            return cursor;
        }catch(RuntimeException e){throw new BizException(CommonErrorCode.BAD_REQUEST);}
    }
    @Override public int compareTo(TimelineCursor other){int byTime=Long.compare(micros,other.micros);return byTime==0?Long.compare(id,other.id):byTime;}
}

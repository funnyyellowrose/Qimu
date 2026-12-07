package com.echocyan.qimu.interaction.likes;

import com.rabbitmq.client.Channel;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.amqp.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static java.nio.charset.StandardCharsets.UTF_8;

@Slf4j
@Component
public class LikeTransport {
    static final String QUEUE="like.v2.persist";
    private static final RedisScript<List> READ=RedisScript.of(new ClassPathResource("likes/relay.lua"),List.class);
    private static final RedisScript<Long> WATER=RedisScript.of("""
        local old=redis.call('GET',KEYS[1])
        if not old then return 0 end
        local function parts(id)
            local i=string.find(id,'-')
            return tonumber(string.sub(id,1,i-1)),tonumber(string.sub(id,i+1))
        end
        local a,b=parts(old)
        local c,d=parts(ARGV[1])
        if c>a or (c==a and d>b) then redis.call('SET',KEYS[1],ARGV[1]) end
        return 1
        """,Long.class);
    private static final RedisScript<Long> TRIM = RedisScript.of("""
        local boundary=redis.call('GET',KEYS[2])
        if not boundary or boundary=='0-0' then return 0 end
        local function earlier(a,b)
            local am,as=string.match(a,'^(%d+)%-(%d+)$')
            local bm,bs=string.match(b,'^(%d+)%-(%d+)$')
            if tonumber(am)<tonumber(bm) or (am==bm and tonumber(as)<tonumber(bs)) then return a end
            return b
        end
        local limit=earlier(boundary,ARGV[1])
        local pending=redis.call('XPENDING',KEYS[1],'relay')
        if pending[1]>0 then limit=earlier(limit,pending[2]) end
        return redis.call('XTRIM',KEYS[1],'MINID',limit)
        """,Long.class);

    @Scheduled(fixedDelayString="${likes.v2.retention-scan-ms:3600000}")
    public void expireCommitted() {
        long cutoff=System.currentTimeMillis()-java.time.Duration.ofDays(7).toMillis();
        for(int bucket=0;bucket<LikeInbox.BUCKETS;bucket++) {
            String prefix=LikeInbox.prefix(bucket);
            redis.execute(TRIM,List.of(prefix+"events",prefix+"persisted"),cutoff+"-0");
            db.update("""
                    DELETE FROM like_command_receipt WHERE bucket=? AND stream_ms<? AND
                    (stream_ms,stream_seq)<(SELECT stream_ms,stream_seq FROM like_stream_progress WHERE bucket=?)
                    ORDER BY stream_ms,stream_seq LIMIT 1000
                    """,bucket,cutoff,bucket);
        }
    }

    private final StringRedisTemplate redis;
    private final RabbitTemplate rabbit;
    private final JdbcTemplate db;
    private final LikeWriter writer;
    @org.springframework.beans.factory.annotation.Value("${likes.v2.claim-idle-ms:30000}")
    private long claimIdleMs;
    private final String worker=UUID.randomUUID().toString();
    private final String[] cursors=new String[LikeInbox.BUCKETS];

    public LikeTransport(StringRedisTemplate redis,RabbitTemplate rabbit,JdbcTemplate db,LikeWriter writer) {
        this.redis=redis;this.rabbit=rabbit;this.db=db;this.writer=writer;
        Arrays.fill(cursors,"0-0");
    }

    @Bean
    static Declarables likeDeliveryQueues() {
        var exchange = new DirectExchange("like.v2", true, false);
        var queue = QueueBuilder.durable(QUEUE).quorum().deadLetterExchange("").deadLetterRoutingKey(QUEUE+".dlq").build();
        return new Declarables(exchange,queue,BindingBuilder.bind(queue).to(exchange).with(QUEUE),
                QueueBuilder.durable(QUEUE+".dlq").build());
    }
    @Bean
    static SimpleRabbitListenerContainerFactory likeDeliveryFactory(ConnectionFactory connection,
            SimpleRabbitListenerContainerFactoryConfigurer configurer) {
        var f=new SimpleRabbitListenerContainerFactory();
        configurer.configure(f,connection);
        f.setAdviceChain();
        f.setConsumerBatchEnabled(true); f.setBatchListener(true); f.setBatchSize(16);
        f.setBatchReceiveTimeout(10L); f.setReceiveTimeout(10L);
        return f;
    }

    @Scheduled(fixedDelayString="${likes.v2.relay-ms:100}",initialDelayString="${likes.v2.relay-start-ms:0}")
    public void relay() {
        for(int b=0;b<LikeInbox.BUCKETS;b++) {
            String p=LikeInbox.prefix(b);
            if(!Boolean.TRUE.equals(redis.hasKey(p+"events"))) continue;
            try {
                var entries=redis.execute(READ,List.of(p+"events"),"relay",worker,Long.toString(claimIdleMs),cursors[b],"64");
                cursors[b]=entries.getFirst().toString();
                var confirms=new LinkedHashMap<String,CorrelationData>();
                for(var raw:entries.subList(1,entries.size())) {
                    var c=LikeCommand.decode(b,raw.toString());
                    var confirm=new CorrelationData(UUID.randomUUID().toString());
                    var message=MessageBuilder.withBody((b+"|"+raw).getBytes(UTF_8))
                            .setDeliveryMode(MessageDeliveryMode.PERSISTENT).setMessageId(b+":"+c.id()).build();
                    rabbit.send("like.v2",QUEUE,message,confirm);
                    confirms.put(c.id(),confirm);
                }
                for(var e:confirms.entrySet()) {
                    var cd=e.getValue();
                    if(cd.getFuture().get(5,TimeUnit.SECONDS).ack() && cd.getReturned()==null)
                        redis.opsForStream().acknowledge(p+"events","relay",e.getKey());
                }
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt(); return;
            } catch(Exception failure) { log.warn("Like relay bucket {}: {}",b,failure.toString()); }
        }
    }

    @Scheduled(fixedDelayString="${likes.v2.watermark-ms:500}")
    public void syncWatermarks() {
        db.query("SELECT bucket,stream_ms,stream_seq FROM like_stream_progress",rs->{
            String p=LikeInbox.prefix(rs.getInt(1));
            redis.execute(WATER,List.of(p+"persisted"),rs.getLong(2)+"-"+rs.getLong(3));
        });
    }

    static LikeCommand decode(Message m) {
        String raw=new String(m.getBody(),StandardCharsets.UTF_8);
        int divider=raw.indexOf('|');
        if(divider<1) throw new IllegalArgumentException("Missing like partition");
        return LikeCommand.decode(Integer.parseInt(raw.substring(0,divider)),raw.substring(divider+1));
    }

    @RabbitListener(queues=QUEUE,containerFactory="likeDeliveryFactory",ackMode="MANUAL",
            autoStartup="${likes.v2.persist-enabled:true}")
    public void receive(List<Message> batch,Channel channel) throws java.io.IOException {
        try {
            writer.persist(batch.stream().map(LikeTransport::decode).toList());
        } catch(RuntimeException failure) {
            for(var m:batch) {
                long tag=m.getMessageProperties().getDeliveryTag();
                try { writer.persist(List.of(decode(m))); }
                catch(IllegalArgumentException | org.springframework.dao.DataIntegrityViolationException invalid) {
                    log.error("Invalid like event {}", m.getMessageProperties().getMessageId(), invalid);
                    channel.basicReject(tag,false); continue;
                }
                catch(RuntimeException transientFailure) { channel.basicNack(tag,false,true); continue; }
                channel.basicAck(tag,false);
            }
            return;
        }
        channel.basicAck(batch.getLast().getMessageProperties().getDeliveryTag(),true);
    }
}

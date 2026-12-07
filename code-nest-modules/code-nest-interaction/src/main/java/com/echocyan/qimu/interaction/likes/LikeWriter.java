package com.echocyan.qimu.interaction.likes;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.echocyan.qimu.counter.api.CounterApi;
import com.echocyan.qimu.framework.mq.DomainEventPublisher;
import com.echocyan.qimu.framework.projection.ProjectionGate;
import com.echocyan.qimu.interaction.api.event.LikeCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
@RequiredArgsConstructor
public class LikeWriter {
    private final JdbcTemplate db;
    private final ProjectionGate gate;
    private final DomainEventPublisher events;
    private final CounterApi counters;

    @Transactional
    public void persist(List<LikeCommand> batch) {
        gate.enter();
        var ordered=batch.stream().sorted(Comparator.comparingInt(LikeCommand::bucket)
                .thenComparingLong(LikeCommand::article).thenComparingLong(LikeCommand::user)).toList();
        var fresh = newCommands(ordered);
        if (!fresh.isEmpty()) {
            insertReceipts(fresh);
            for (var command : fresh) apply(command);
        }
        ordered.stream().map(LikeCommand::bucket).distinct().forEach(this::advance);
    }

    private record EventId(int bucket, LikeCommand.Position position) {}

    /** 整批核对回执与连续水位。并发写入冲突仍由唯一索引裁决，失败的批次按既有流程重试。 */
    private List<LikeCommand> newCommands(List<LikeCommand> ordered) {
        var pending = new LinkedHashMap<EventId, LikeCommand>();
        var args = new ArrayList<Object>();
        for (var command : ordered) {
            var pos = LikeCommand.Position.parse(command.id());
            var prev = LikeCommand.Position.parse(command.previous());
            if (pos.millis() < prev.millis() || (pos.millis() == prev.millis() && pos.sequence() <= prev.sequence()))
                throw new IllegalArgumentException("Stream predecessor must precede its event");
            var prior = pending.putIfAbsent(new EventId(command.bucket(), pos), command);
            if (prior == null) {
                Collections.addAll(args, command.bucket(), pos.millis(), pos.sequence());
            } else if (!prior.request().equals(command.request())) {
                throw new IllegalStateException("Stream ID collision");
            }
        }
        if (pending.isEmpty()) return List.of();
        String rows = String.join(",", Collections.nCopies(pending.size(), "ROW(?,?,?)"));
        db.query("""
                SELECT i.bucket,i.ms,i.seq,r.request_id
                FROM (VALUES %s) AS i(bucket,ms,seq)
                LEFT JOIN like_command_receipt r ON (r.bucket,r.stream_ms,r.stream_seq)=(i.bucket,i.ms,i.seq)
                LEFT JOIN like_stream_progress p ON p.bucket=i.bucket
                WHERE r.request_id IS NOT NULL OR (p.stream_ms,p.stream_seq)>=(i.ms,i.seq)
                """.formatted(rows), rs -> {
            var key = new EventId(rs.getInt(1), new LikeCommand.Position(rs.getLong(2), rs.getLong(3)));
            var command = pending.remove(key);
            String saved = rs.getString(4);
            if (saved != null && !saved.equals(command.request())) throw new IllegalStateException("Stream ID collision");
        }, args.toArray());
        return List.copyOf(pending.values());
    }

    private void insertReceipts(List<LikeCommand> commands) {
        var args = new ArrayList<Object>();
        for (var c : commands) {
            var pos = LikeCommand.Position.parse(c.id());
            var prev = LikeCommand.Position.parse(c.previous());
            Collections.addAll(args, c.bucket(), pos.millis(), pos.sequence(), prev.millis(), prev.sequence(),
                    c.generation(), c.article(), c.user(), c.request(), c.desired(), c.delta());
        }
        String rows = String.join(",", Collections.nCopies(commands.size(), "(?,?,?,?,?,?,?,?,?,?,?)"));
        db.update("""
                INSERT INTO like_command_receipt(bucket,stream_ms,stream_seq,prev_ms,prev_seq,generation,
                    article_id,user_id,request_id,desired,delta) VALUES
                """ + rows, args.toArray());
    }

    private void apply(LikeCommand c) {
        var pos=LikeCommand.Position.parse(c.id());
        if(c.bucket()!=LikeInbox.bucket(c.user(),c.article()) ||
                (c.delta()!=0 && c.delta()!=(c.desired()?1:-1))) throw new IllegalArgumentException("Invalid like event");
        db.update("""
            INSERT INTO like_relation_version(user_id,article_id,generation,stream_ms,stream_seq) VALUES(?,?,0,0,0)
            ON DUPLICATE KEY UPDATE user_id=user_id
            """,c.user(),c.article());
        int changed=db.update("""
            UPDATE like_relation_version SET generation=?,stream_ms=?,stream_seq=? WHERE user_id=? AND article_id=?
            AND (generation,stream_ms,stream_seq)<(?,?,?)
            """,c.generation(),pos.millis(),pos.sequence(),c.user(),c.article(),c.generation(),pos.millis(),pos.sequence());
        if(changed>0) {
            if(c.desired()) db.update("""
                INSERT INTO article_like(id,user_id,article_id,author_id,created_at,updated_at) VALUES(?,?,?,?,NOW(),NOW())
                ON DUPLICATE KEY UPDATE author_id=VALUES(author_id)
                """,IdWorker.getId(),c.user(),c.article(),c.author());
            else db.update("DELETE FROM article_like WHERE user_id=? AND article_id=?",c.user(),c.article());
        }
        if(c.delta()!=0) {
            long counterId=counters.recordLikeTransition(c.article(), c.author(), c.delta());
            track(c.article(),counterId,"counter.update");
            if(c.delta()>0) {
                long noticeId=events.publishWithId(new LikeCreatedEvent(c.article(),c.user(),c.author(),true));
                track(c.article(),noticeId,"notification.create");
            }
        }
    }

    private void track(long article,long message,String consumer) {
        db.update("INSERT INTO projection_delivery_pending(message_id,consumer,article_id) VALUES(?,?,?)",
                message,consumer,article);
    }

    private void advance(int bucket) {
        db.update("INSERT INTO like_stream_progress(bucket) VALUES(?) ON DUPLICATE KEY UPDATE bucket=bucket",bucket);
        var p=db.queryForObject("SELECT stream_ms,stream_seq FROM like_stream_progress WHERE bucket=? FOR UPDATE",
                (r,n)->new LikeCommand.Position(r.getLong(1),r.getLong(2)),bucket);
        while(true) {
            var next=db.query("SELECT stream_ms,stream_seq FROM like_command_receipt WHERE bucket=? AND prev_ms=? AND prev_seq=? FOR SHARE",
                    (r,n)->new LikeCommand.Position(r.getLong(1),r.getLong(2)),bucket,p.millis(),p.sequence());
            if(next.isEmpty()) break;
            p=next.getFirst();
        }
        db.update("UPDATE like_stream_progress SET stream_ms=?,stream_seq=? WHERE bucket=?",p.millis(),p.sequence(),bucket);
    }
}

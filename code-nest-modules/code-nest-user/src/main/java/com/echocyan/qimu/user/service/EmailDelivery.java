package com.echocyan.qimu.user.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 持行锁发送一个有超时的 SMTP 请求；崩溃后可重发，链接的消费仍只成功一次。 */
@Service
@RequiredArgsConstructor
public class EmailDelivery {
    private final JdbcTemplate jdbc;
    private final MailCipher cipher;
    private final JsonMapper json;
    private final ObjectProvider<JavaMailSender> sender;
    private final TransactionTemplate transactions;
    @Value("${email.enabled:false}") private boolean enabled;
    @Value("${email.from:no-reply@code-nest.local}") private String from;
    public record Content(String to,String subject,String text) {
        @Override public String toString(){return "EmailContent[REDACTED]";}
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void enqueue(long user,Content content) {
        jdbc.update("INSERT INTO email_delivery(id,user_id,payload_cipher) VALUES (?,?,?)",IdWorker.getId(),user,cipher.encrypt(json.writeValueAsString(content)));
    }
    @Scheduled(fixedDelayString="${email.scan-ms:1000}")
    public void dispatch() {
        if(!enabled)return;
        transactions.executeWithoutResult(status -> {
            var rows=jdbc.queryForList("SELECT id,payload_cipher,attempts FROM email_delivery WHERE status IN ('PENDING','RETRY_WAIT') AND next_attempt_at<=NOW(6) ORDER BY id LIMIT 1 FOR UPDATE SKIP LOCKED");
            if(rows.isEmpty())return;
            var row=rows.getFirst();long id=((Number)row.get("id")).longValue();int attempts=((Number)row.get("attempts")).intValue()+1;
            try {
                var content=json.readValue(cipher.decrypt((String)row.get("payload_cipher")),Content.class);
                var message=new SimpleMailMessage();message.setFrom(from);message.setTo(content.to());message.setSubject(content.subject());message.setText(content.text());
                var transport=sender.getIfAvailable();if(transport==null)throw new IllegalStateException("SMTP 未配置");
                transport.send(message);
                jdbc.update("UPDATE email_delivery SET status='SENT',attempts=?,sent_at=NOW(6),error_type=NULL WHERE id=?",attempts,id);
            } catch(RuntimeException failure) {
                jdbc.update("UPDATE email_delivery SET status=?,attempts=?,next_attempt_at=TIMESTAMPADD(SECOND,?,NOW(6)),error_type=? WHERE id=?",attempts>=3?"FAILED":"RETRY_WAIT",attempts,Math.min(60,1L<<attempts),failure.getClass().getSimpleName(),id);
            }
        });
    }
}

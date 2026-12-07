package com.echocyan.qimu.user.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.echocyan.qimu.common.exception.*;
import com.echocyan.qimu.framework.audit.AuditLogService;
import com.echocyan.qimu.framework.auth.AccountSessions;
import com.echocyan.qimu.framework.ratelimit.RateLimitedException;
import com.echocyan.qimu.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class EmailSecurityService {
    private final JdbcTemplate jdbc;
    private final UserService users;
    private final EmailDelivery mail;
    private final MailCipher cipher;
    private final AuditLogService audit;
    private final AccountSessions sessions;
    private final SecureRandom random=new SecureRandom();
    private final BCryptPasswordEncoder passwords=new BCryptPasswordEncoder();
    @Value("${email.public-base-url:http://localhost:8080}") private String baseUrl;
    public record Address(String email,boolean verified) { }
    private record Challenge(long id,String purpose,String target,boolean consumed,LocalDateTime expires,long authVersion) { }
    public Address address(long user) {
        return jdbc.queryForObject("SELECT email,email_verified FROM `user` WHERE id=?",(r,n) -> new Address(r.getString("email"),r.getBoolean("email_verified")),user);
    }
    @Transactional public void requestVerification(long actor,String address,String password) {
        cipher.requireEnabled();User user=users.lockAccount(actor);
        if(!"ACTIVE".equals(user.getStatus()) || !passwords.matches(password,user.getPasswordHash()))throw new BizException(CommonErrorCode.UNAUTHORIZED);
        if(!cooldown("VERIFY:"+actor))throw new RateLimitedException(60);
        challenge(user,"VERIFY",normalize(address));
    }
    @Transactional public void requestReset(String email) {
        cipher.requireEnabled();String address=normalize(email);
        if(!cooldown("RESET:"+hash(address)))return;
        var matches=users.lambdaQuery().eq(User::getEmail,address).eq(User::getEmailVerified,true).eq(User::getStatus,"ACTIVE").list();
        if(!matches.isEmpty()) {
            User user=users.lockAccount(matches.getFirst().getId());
            if("ACTIVE".equals(user.getStatus()) && Boolean.TRUE.equals(user.getEmailVerified()) && address.equals(user.getEmail()))challenge(user,"RESET",address);
        }
    }
    private boolean cooldown(String key) {
        jdbc.update("INSERT IGNORE INTO email_request_guard(guard_key,requested_at) VALUES (?,'1970-01-01 00:00:00')",key);
        LocalDateTime previous=jdbc.queryForObject("SELECT requested_at FROM email_request_guard WHERE guard_key=? FOR UPDATE",LocalDateTime.class,key);
        LocalDateTime now=com.echocyan.qimu.common.util.DateTimes.now();
        if(previous.isAfter(now.minusSeconds(60)))return false;
        jdbc.update("UPDATE email_request_guard SET requested_at=NOW(6) WHERE guard_key=?",key);return true;
    }
    private void challenge(User user,String purpose,String address) {
        byte[] bytes=new byte[32];random.nextBytes(bytes);String token=HexFormat.of().formatHex(bytes);
        jdbc.update("UPDATE email_challenge SET consumed=TRUE WHERE user_id=? AND purpose=? AND consumed=FALSE",user.getId(),purpose);
        jdbc.update("INSERT INTO email_challenge(id,user_id,purpose,target_email,auth_version,token_hash,expires_at) VALUES (?,?,?,?,?,?,TIMESTAMPADD(MINUTE,15,NOW(6)))",IdWorker.getId(),user.getId(),purpose,address,user.getAuthVersion(),hash(token));
        String path="VERIFY".equals(purpose)?"/api/v1/auth/email/verification":"/api/v1/auth/password/reset-form";
        mail.enqueue(user.getId(),new EmailDelivery.Content(address,"VERIFY".equals(purpose)?"Code Nest 邮箱验证":"Code Nest 密码重置",baseUrl+path+"?token="+token));
    }
    @Transactional public void confirm(String token,String purpose,String newPassword) {
        cipher.requireEnabled();String digest=hash(token);
        var candidates=jdbc.queryForList("SELECT user_id FROM email_challenge WHERE token_hash=?",Long.class,digest);
        if(candidates.isEmpty())throw new BizException(CommonErrorCode.BAD_REQUEST,"凭证无效或已过期");
        User user=users.lockAccount(candidates.getFirst());
        var rows=jdbc.query("SELECT * FROM email_challenge WHERE token_hash=? FOR UPDATE",(r,n) -> new Challenge(r.getLong("id"),r.getString("purpose"),r.getString("target_email"),r.getBoolean("consumed"),r.getTimestamp("expires_at").toLocalDateTime(),r.getLong("auth_version")),digest);
        var row=rows.getFirst();
        if(!"ACTIVE".equals(user.getStatus()) || !purpose.equals(row.purpose()) || row.consumed()
                || !row.expires().isAfter(com.echocyan.qimu.common.util.DateTimes.now())
                || user.getAuthVersion()!=row.authVersion())throw new BizException(CommonErrorCode.BAD_REQUEST,"凭证无效或已过期");
        String target=row.target();
        if("VERIFY".equals(purpose)) {
            try {users.lambdaUpdate().eq(User::getId,user.getId()).set(User::getEmail,target).set(User::getEmailVerified,true).update(new User());}
            catch(DuplicateKeyException duplicate){throw new BizException(CommonErrorCode.CONFLICT,"邮箱已绑定");}
            audit.record(user.getId(),"EMAIL_VERIFIED","USER",String.valueOf(user.getId()));
        } else {
            if(!Boolean.TRUE.equals(user.getEmailVerified()) || !target.equals(user.getEmail()))throw new BizException(CommonErrorCode.BAD_REQUEST);
            users.lambdaUpdate().eq(User::getId,user.getId()).set(User::getPasswordHash,passwords.encode(newPassword))
                    .set(User::getAuthVersion,Math.addExact(user.getAuthVersion(),1L)).update(new User());
            audit.record(user.getId(),"PASSWORD_RESET","USER",String.valueOf(user.getId()));
            sessions.revokeAllAfterCommit(user.getId());
        }
        jdbc.update("UPDATE email_challenge SET consumed=TRUE WHERE id=?",row.id());
    }
    private static String normalize(String email){return email.strip().toLowerCase(Locale.ROOT);}
    private static String hash(String value) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}

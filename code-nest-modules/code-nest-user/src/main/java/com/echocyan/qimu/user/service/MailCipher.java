package com.echocyan.qimu.user.service;

import com.echocyan.qimu.common.exception.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/** 邮件正文含一次性链接，持久队列使用独立 256 位密钥加密，不保存明文。 */
@Component
public class MailCipher {
    private final byte[] key;
    private final SecureRandom random=new SecureRandom();
    public MailCipher(@Value("${email.enabled:false}") boolean enabled,@Value("${email.encryption-key:}") String encoded) {
        key=enabled?Base64.getDecoder().decode(encoded):null;
        if(enabled && key.length!=32)throw new IllegalStateException("email.encryption-key 必须是 Base64 编码的 32 字节密钥");
    }
    public void requireEnabled(){if(key==null)throw new BizException(CommonErrorCode.DEPENDENCY_UNAVAILABLE);}
    public String encrypt(String plain) {
        requireEnabled();byte[] nonce=new byte[12];random.nextBytes(nonce);
        try {
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));
            byte[] bytes=cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length+bytes.length).put(nonce).put(bytes).array());
        } catch(java.security.GeneralSecurityException failure){throw new IllegalStateException("邮件加密失败");}
    }
    public String decrypt(String encoded) {
        requireEnabled();
        try {
            byte[] bytes=Base64.getDecoder().decode(encoded);var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,bytes,0,12));
            return new String(cipher.doFinal(bytes,12,bytes.length-12),StandardCharsets.UTF_8);
        } catch(Exception failure){throw new IllegalStateException("邮件解密失败");}
    }
}

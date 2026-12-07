package com.echocyan.qimu.media.service;

import com.echocyan.qimu.common.exception.*;
import io.minio.*;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.ByteArrayInputStream;
import java.util.concurrent.TimeUnit;

/** 私有 S3 兼容桶；服务端生成 key，不接受远程 URL 抓取或删除指令。 */
@Component
@lombok.extern.slf4j.Slf4j
public class ImageStorage {
    private final MinioClient client;
    private final String bucket;
    private volatile boolean ready;
    public ImageStorage(@Value("${media.enabled:false}") boolean enabled,@Value("${media.endpoint:http://127.0.0.1:9000}") String endpoint,
                        @Value("${media.access-key:}") String access,@Value("${media.secret-key:}") String secret,@Value("${media.bucket:code-nest-images}") String bucket) {
        this.bucket=bucket;
        client=enabled?MinioClient.builder().endpoint(endpoint).credentials(access,secret).httpClient(new OkHttpClient.Builder()
                .connectTimeout(2,TimeUnit.SECONDS).readTimeout(3,TimeUnit.SECONDS).writeTimeout(3,TimeUnit.SECONDS).callTimeout(5,TimeUnit.SECONDS).build()).build():null;
    }
    public void requireEnabled(){if(client==null)throw new BizException(CommonErrorCode.DEPENDENCY_UNAVAILABLE);}
    private synchronized void initialize() throws Exception {
        if(ready)return;
        if(!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
            try {client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());}
            catch(io.minio.errors.ErrorResponseException e){if(!"BucketAlreadyOwnedByYou".equals(e.errorResponse().code()))throw e;}
        }
        ready=true;
    }
    public void put(String key,byte[] bytes) {
        requireEnabled();
        try {initialize();client.putObject(PutObjectArgs.builder().bucket(bucket).object(key).contentType("image/png").stream(new ByteArrayInputStream(bytes),bytes.length,-1).build());}
        catch(Exception failure){log.warn("S3 put failed: type={}, code={}",failure.getClass().getSimpleName(),failure instanceof io.minio.errors.ErrorResponseException e?e.errorResponse().code():"IO");throw new BizException(CommonErrorCode.DEPENDENCY_UNAVAILABLE);}
    }
    public byte[] read(String key) {
        requireEnabled();
        try(var stream=client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build())) {
            byte[] bytes=stream.readNBytes(20*1024*1024+1);
            if(bytes.length>20*1024*1024)throw new IllegalStateException("对象超出受控长度");return bytes;
        } catch(Exception failure){throw new BizException(CommonErrorCode.DEPENDENCY_UNAVAILABLE);}
    }
}

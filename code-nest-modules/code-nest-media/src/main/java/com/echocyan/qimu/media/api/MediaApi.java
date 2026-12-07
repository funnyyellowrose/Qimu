package com.echocyan.qimu.media.api;

/** 在调用方事务内校验资源归属、用途与就绪状态，返回受控公开地址。 */
public interface MediaApi {
    String resolve(long owner,Long mediaId,String purpose);
}

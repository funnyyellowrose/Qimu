package com.echocyan.qimu.media.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.echocyan.qimu.common.exception.*;
import com.echocyan.qimu.media.api.MediaApi;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ImageMediaService implements MediaApi {
    private final JdbcTemplate jdbc;
    private final ImageStorage storage;
    public record Media(Long id,String purpose,int width,int height,long bytes,String url) { }
    private record Image(byte[] bytes,int width,int height) { }
    public Media upload(long owner,String purpose,MultipartFile file) {
        if(!Set.of("AVATAR","COVER").contains(purpose))throw new BizException(CommonErrorCode.BAD_REQUEST);
        storage.requireEnabled();
        Image image=sanitize(file);long id=IdWorker.getId();String key=UUID.randomUUID()+".png";
        String hash;
        try {hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(image.bytes()));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        // 先记录上传意图；进程退出或上传后落库失败仍可据此核对孤儿对象，不自动删除。
        jdbc.update("INSERT INTO media_object(id,owner_id,purpose,object_key,state,width,height,byte_size,sha256) VALUES (?,?,?,?,'UPLOADING',?,?,?,?)",id,owner,purpose,key,image.width(),image.height(),image.bytes().length,hash);
        try {
            storage.put(key,image.bytes());
            jdbc.update("UPDATE media_object SET state='READY' WHERE id=?",id);
        } catch(RuntimeException failure) {
            try {jdbc.update("UPDATE media_object SET state='FAILED' WHERE id=? AND state='UPLOADING'",id);}catch(RuntimeException databaseFailure){failure.addSuppressed(databaseFailure);}
            throw failure;
        }
        return new Media(id,purpose,image.width(),image.height(),image.bytes().length,url(id));
    }
    @Override @Transactional(propagation=Propagation.MANDATORY)
    public String resolve(long owner,Long id,String purpose) {
        if(id==null)return null;
        var rows=jdbc.queryForList("SELECT purpose,state FROM media_object WHERE id=? AND owner_id=? FOR SHARE",id,owner);
        if(rows.isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);
        var row=rows.getFirst();
        if(!purpose.equals(row.get("purpose")))throw new BizException(CommonErrorCode.BAD_REQUEST,"图片用途不符");
        if(!"READY".equals(row.get("state")))throw new BizException(CommonErrorCode.CONFLICT);return url(id);
    }
    public Media metadata(long id) {
        var rows=jdbc.query("SELECT * FROM media_object WHERE id=? AND state='READY'",(r,n) -> new Media(r.getLong("id"),r.getString("purpose"),r.getInt("width"),r.getInt("height"),r.getLong("byte_size"),url(id)),id);
        if(rows.isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);return rows.getFirst();
    }
    public byte[] content(long id) {
        var keys=jdbc.queryForList("SELECT object_key FROM media_object WHERE id=? AND state='READY'",String.class,id);
        if(keys.isEmpty())throw new BizException(CommonErrorCode.NOT_FOUND);return storage.read(keys.getFirst());
    }
    private static String url(long id){return "/api/v1/media/"+id+"/content";}
    private Image sanitize(MultipartFile file) {
        if(file.getSize()>5*1024*1024)throw new BizException(CommonErrorCode.PAYLOAD_TOO_LARGE);
        try(var input=file.getInputStream()) {
            byte[] bytes=input.readNBytes(5*1024*1024+1);
            if(bytes.length>5*1024*1024)throw new BizException(CommonErrorCode.PAYLOAD_TOO_LARGE);
            try(var stream=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers=ImageIO.getImageReaders(stream);
                if(!readers.hasNext())throw new BizException(CommonErrorCode.BAD_REQUEST,"图片格式不支持");
                var reader=readers.next();
                try {
                    reader.setInput(stream,true,true);String format=reader.getFormatName().toLowerCase(Locale.ROOT);
                    String declared=file.getContentType();
                    if(!Set.of("png","jpeg").contains(format) || !("image/"+format).equals(declared))throw new BizException(CommonErrorCode.BAD_REQUEST,"图片类型不符");
                    int width=reader.getWidth(0),height=reader.getHeight(0);
                    if(width<1 || height<1 || width>4096 || height>4096 || (long)width*height>4_000_000)throw new BizException(CommonErrorCode.BAD_REQUEST,"图片像素超限");
                    var image=reader.read(0);var output=new ByteArrayOutputStream();
                    if(!ImageIO.write(image,"png",output))throw new IOException("图片编码失败");
                    if(output.size()>20*1024*1024)throw new BizException(CommonErrorCode.PAYLOAD_TOO_LARGE);
                    return new Image(output.toByteArray(),width,height);
                } finally {reader.dispose();}
            }
        } catch(IOException error){throw new BizException(CommonErrorCode.BAD_REQUEST,"图片解码失败");}
    }
}

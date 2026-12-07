package com.echocyan.qimu.media.controller;
import cn.dev33.satoken.annotation.SaIgnore;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.framework.ratelimit.RateLimit;
import com.echocyan.qimu.media.service.ImageMediaService;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
public class ImageMediaController {
    private final ImageMediaService images;
    @PostMapping(value="/media/images",consumes=MediaType.MULTIPART_FORM_DATA_VALUE) @RateLimit("image-upload-per-minute")
    public Result<ImageMediaService.Media> upload(@RequestParam String purpose,@RequestPart MultipartFile file) {return Result.ok(images.upload(AuthContext.currentUserId(),purpose,file));}
    @SaIgnore @GetMapping("/media/{id}") public Result<ImageMediaService.Media> metadata(@PathVariable @Positive long id) {return Result.ok(images.metadata(id));}
    @SaIgnore @GetMapping(value="/media/{id}/content",produces=MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> content(@PathVariable @Positive long id) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).header("X-Content-Type-Options","nosniff").header("Cache-Control","public,max-age=86400,immutable").body(images.content(id));
    }
}

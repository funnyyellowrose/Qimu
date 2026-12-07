package com.echocyan.qimu.notification.controller;

import com.echocyan.qimu.common.result.*;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.notification.service.NotificationService;
import com.echocyan.qimu.notification.vo.*;
import com.echocyan.qimu.notification.dto.ReadConfirmation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import java.util.List;
import java.util.Map;

/** 入口只给有无未读，列表只给元数据，阅读后确认确切 ID。 */
@RestController
@RequestMapping("/notifications")
@RequiredArgsConstructor
public class NotificationController {
    private final NotificationService notifications;
    public record Confirmations(@NotEmpty @Size(max=100) List<@Valid ReadConfirmation> items) { }
    public record Receipt(@NotBlank String receipt) { }

    @GetMapping public Result<CursorResult<NotificationMetadata>> list(@RequestParam(required=false) Long cursor,
            @RequestParam(defaultValue="20") @Min(1) @Max(50) int size) {
        return Result.ok(notifications.listMine(AuthContext.currentUserId(),cursor,size));
    }
    @GetMapping("/badge") public Result<Map<String,Boolean>> badge() {
        return Result.ok(Map.of("hasUnread",notifications.hasUnread(AuthContext.currentUserId())));
    }
    @GetMapping("/{id}") public Result<NotificationDetailVO> detail(@PathVariable long id) {
        return Result.ok(notifications.detail(AuthContext.currentUserId(),id));
    }
    @PostMapping("/read-confirmations") public Result<Void> confirm(@Valid @RequestBody Confirmations request) {
        notifications.confirm(AuthContext.currentUserId(),request.items());return Result.ok();
    }
    @PutMapping("/{id}/read") public Result<Void> read(@PathVariable long id,@Valid @RequestBody Receipt request) {
        notifications.confirm(AuthContext.currentUserId(),List.of(new ReadConfirmation(id,request.receipt())));return Result.ok();
    }
    @GetMapping("/unread-count") public ResponseEntity<Result<Void>> retiredCount() {
        return ResponseEntity.status(410).body(new Result<>(90410,"请使用通知入口状态接口",null));
    }
    @PutMapping("/read-all") public ResponseEntity<Result<Void>> retiredReadAll() {
        return ResponseEntity.status(410).body(new Result<>(90410,"请确认实际读取过的通知",null));
    }
}

package com.echocyan.qimu.interaction.v2;

import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.framework.ratelimit.RateLimit;
import com.echocyan.qimu.interaction.likes.LikeInbox;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/articles/{id}/like")
@RequiredArgsConstructor
public class LikeV2Controller {
    private final LikeInbox inbox;
    private final com.echocyan.qimu.interaction.likes.LikeMigration migration;
    private final com.echocyan.qimu.interaction.likes.LikeRoutes routes;

    private ResponseEntity<Result<LikeInbox.Receipt>> accept(long id, boolean liked, String key) {
        long user = AuthContext.currentUserId();
        LikeInbox.remaining(key);
        var route = routes.lookup(id);
        if (route == null || route.mode().equals("LEGACY")) migration.activate(id);
        return ResponseEntity.accepted().body(Result.ok(inbox.accept(user,id,liked,key)));
    }

    @PutMapping @RateLimit("like-favorite-per-minute")
    public ResponseEntity<Result<LikeInbox.Receipt>> like(@PathVariable long id,
            @RequestHeader(value="Idempotency-Key", required=false) String key) {
        return accept(id,true,key);
    }
    @DeleteMapping @RateLimit("like-favorite-per-minute")
    public ResponseEntity<Result<LikeInbox.Receipt>> unlike(@PathVariable long id,
            @RequestHeader(value="Idempotency-Key", required=false) String key) {
        return accept(id,false,key);
    }
    @GetMapping
    public Result<Boolean> state(@PathVariable long id) {
        return Result.ok(inbox.liked(AuthContext.currentUserId(),id));
    }
    @GetMapping("/operations/{key}")
    public Result<LikeInbox.Receipt> receipt(@PathVariable long id,@PathVariable String key) {
        return Result.ok(inbox.receipt(AuthContext.currentUserId(),id,key));
    }

    @ExceptionHandler(org.springframework.dao.DataAccessResourceFailureException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    public Result<Void> unavailable() {
        return Result.fail(com.echocyan.qimu.common.exception.CommonErrorCode.DEPENDENCY_UNAVAILABLE,"Retry with the same request key");
    }
}

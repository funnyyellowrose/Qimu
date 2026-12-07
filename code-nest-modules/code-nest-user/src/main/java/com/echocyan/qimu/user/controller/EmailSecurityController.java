package com.echocyan.qimu.user.controller;

import cn.dev33.satoken.annotation.SaIgnore;
import com.echocyan.qimu.common.result.Result;
import com.echocyan.qimu.framework.auth.AuthContext;
import com.echocyan.qimu.framework.ratelimit.RateLimit;
import com.echocyan.qimu.user.service.EmailSecurityService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class EmailSecurityController {
    private final EmailSecurityService emails;
    public record VerificationRequest(@NotNull @Email @Size(max=254) @Pattern(regexp="^[\\x21-\\x7E]+$") String email,
                                      @NotNull @Pattern(regexp="^[\\x20-\\x7E]{8,32}$") String password) {
        @Override public String toString(){return "VerificationRequest[REDACTED]";}
    }
    public record AddressRequest(@NotNull @Email @Size(max=254) @Pattern(regexp="^[\\x21-\\x7E]+$") String email) {
        @Override public String toString(){return "AddressRequest[REDACTED]";}
    }
    public record Token(@NotNull @Pattern(regexp="^[a-f0-9]{64}$") String token) {
        @Override public String toString(){return "EmailToken[REDACTED]";}
    }
    public record Reset(@NotNull @Pattern(regexp="^[a-f0-9]{64}$") String token,
                        @NotNull @Pattern(regexp="^[\\x20-\\x7E]{8,32}$") String newPassword) {
        @Override public String toString(){return "PasswordReset[REDACTED]";}
    }
    @GetMapping("/users/me/email") public Result<EmailSecurityService.Address> address() {return Result.ok(emails.address(AuthContext.currentUserId()));}
    @PostMapping("/users/me/email/verification-requests") @RateLimit("email-request-per-minute")
    public Result<Void> bind(@Valid @RequestBody VerificationRequest request) {
        emails.requestVerification(AuthContext.currentUserId(),request.email(),request.password());return Result.ok();
    }
    @SaIgnore @PostMapping("/auth/email/verify") @RateLimit("email-confirm-per-minute")
    public Result<Void> verify(@Valid @RequestBody Token request) {emails.confirm(request.token(),"VERIFY",null);return Result.ok();}
    @SaIgnore @PostMapping("/auth/password/reset-requests") @RateLimit("password-reset-request-per-minute")
    public Result<Void> requestReset(@Valid @RequestBody AddressRequest request) {emails.requestReset(request.email());return Result.ok();}
    @SaIgnore @PostMapping("/auth/password/reset") @RateLimit("email-confirm-per-minute")
    public Result<Void> reset(@Valid @RequestBody Reset request) {emails.confirm(request.token(),"RESET",request.newPassword());return Result.ok();}

    @SaIgnore @GetMapping(value="/auth/email/verification",produces=MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> verificationForm(@RequestParam @Pattern(regexp="^[a-f0-9]{64}$") String token) {
        return form("邮箱验证","/api/v1/auth/email/verification",token,"");
    }
    @SaIgnore @PostMapping(value="/auth/email/verification",consumes=MediaType.APPLICATION_FORM_URLENCODED_VALUE) @RateLimit("email-confirm-per-minute")
    public Result<Void> confirmForm(@RequestParam @Pattern(regexp="^[a-f0-9]{64}$") String token) {emails.confirm(token,"VERIFY",null);return Result.ok();}
    @SaIgnore @GetMapping(value="/auth/password/reset-form",produces=MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> resetForm(@RequestParam @Pattern(regexp="^[a-f0-9]{64}$") String token) {
        return form("重置密码","/api/v1/auth/password/reset-form",token,"<label>新密码<input type=password name=newPassword minlength=8 maxlength=32 autocomplete=new-password required></label>");
    }
    @SaIgnore @PostMapping(value="/auth/password/reset-form",consumes=MediaType.APPLICATION_FORM_URLENCODED_VALUE) @RateLimit("email-confirm-per-minute")
    public Result<Void> resetFormSubmit(@RequestParam @Pattern(regexp="^[a-f0-9]{64}$") String token,@RequestParam @Pattern(regexp="^[\\x20-\\x7E]{8,32}$") String newPassword) {
        emails.confirm(token,"RESET",newPassword);return Result.ok();
    }
    private ResponseEntity<String> form(String title,String action,String token,String fields) {
        String html="<!doctype html><html lang=zh-CN><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>Code Nest</title>"
                +"<style>body{font:16px system-ui;margin:48px auto;padding:0 24px;max-width:480px;color:#20252a}h1{font-size:24px}label,input,button{display:block;margin:16px 0}input,button{font:inherit;padding:10px;max-width:100%;box-sizing:border-box}button{background:#176b52;color:white;border:0;cursor:pointer}</style>"
                +"<h1>Code Nest</h1><h2>"+title+"</h2><form method=post action='"+action+"'><input type=hidden name=token value='"+token+"'>"+fields+"<button type=submit>确认</button></form></html>";
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).header("Cache-Control","no-store").header("Referrer-Policy","no-referrer")
                .header("X-Content-Type-Options","nosniff").header("X-Frame-Options","DENY")
                .header("Content-Security-Policy","default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'").body(html);
    }
}

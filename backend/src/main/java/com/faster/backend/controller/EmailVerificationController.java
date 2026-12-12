package com.faster.backend.controller;

import com.faster.backend.service.EmailVerificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class EmailVerificationController {

    private final EmailVerificationService emailVerificationService;

    // ─── GET /api/auth/verify-email?token=… ───────────
    @GetMapping("/api/auth/verify-email")
    public ResponseEntity<String> verify(
            @RequestParam(name = "token", required = false) String token) {
        EmailVerificationService.Result result = emailVerificationService.verify(token);
        String page = switch (result) {
            case VERIFIED -> page("Your email is verified",
                    "Thank you. You can close this page and go back to the Faster app.");
            case EXPIRED -> page("This link has expired",
                    "Open the Faster app, go to Account and tap "
                            + "\"Send verification link\" to get a new one.");
            case INVALID -> page("This link does not work",
                    "It may have been used already, or a newer link was sent. "
                            + "Open the Faster app and check your Account page.");
        };
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, java.nio.charset.StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .body(page);
    }

    private static String page(String title, String text) {
        return "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + title + " - Faster</title></head>"
                + "<body style=\"margin:0;min-height:100vh;display:flex;align-items:center;"
                + "justify-content:center;background:#0A0A0B;color:#F5F5F7;"
                + "font-family:Arial,Helvetica,sans-serif\">"
                + "<div style=\"max-width:420px;padding:32px;text-align:center\">"
                + "<div style=\"color:#00D1FF;font-size:24px;font-weight:700;"
                + "letter-spacing:4px;margin-bottom:28px\">FASTER</div>"
                + "<h1 style=\"font-size:24px;margin:0 0 12px\">" + title + "</h1>"
                + "<p style=\"color:#A0A0AB;line-height:1.6;margin:0 0 28px\">" + text + "</p>"
                + "<a href=\"https://faster-app.org\" style=\"color:#00D1FF\">faster-app.org</a>"
                + "</div></body></html>";
    }
}

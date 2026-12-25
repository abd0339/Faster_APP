package com.faster.backend.service;

import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.util.List;

/**
 * Account emails, sent through Zoho Mail. Each one is sent in the
 * background: a slow mail server must not slow down sign-up.
 */
@Slf4j
@Service
public class EmailService {

    private final JavaMailSender mailSender;
    private final String username;
    private final String from;
    private final String replyTo;

    public EmailService(JavaMailSender mailSender,
            @Value("${spring.mail.username:}") String username,
            @Value("${app.mail.from:}") String from,
            @Value("${app.mail.reply-to:support@faster-app.org}") String replyTo) {
        this.mailSender = mailSender;
        this.username = username;
        // A From address the mailbox does not own is refused by Zoho, and
        // then every email would fail.
        this.from = from == null || from.isBlank() ? "Faster <" + username + ">" : from;
        this.replyTo = replyTo;
    }

    /** False until the server has a mailbox to send from. */
    public boolean isEnabled() {
        return username != null && !username.isBlank();
    }

    @Async("emailExecutor")
    public void sendWelcome(String to, String name, String verifyUrl) {
        deliver(to, "Welcome to Faster - please verify your email",
                "Welcome to Faster, " + name,
                List.of("Thanks for joining Faster. To finish setting up your "
                        + "account, please confirm that this is your email address.",
                        "The link works for 48 hours."),
                "Verify my email", verifyUrl,
                "If you did not create a Faster account, you can ignore this email.");
    }

    @Async("emailExecutor")
    public void sendVerifyLink(String to, String name, String verifyUrl) {
        deliver(to, "Verify your email for Faster",
                "Hi " + name,
                List.of("Please confirm that this is your email address.",
                        "The link works for 48 hours."),
                "Verify my email", verifyUrl,
                "If you did not ask for this, you can ignore this email.");
    }

    @Async("emailExecutor")
    public void sendPasswordResetCode(String to, String name, String code, int minutes) {
        deliver(to, "Your Faster password reset code: " + code,
                "Hi " + name,
                List.of("Use this code to choose a new password:",
                        CODE_MARK + code,
                        "It expires in " + minutes + " minutes."),
                null, null,
                "If you did not ask to reset your password, ignore this email. "
                        + "Your password stays the same.");
    }

    @Async("emailExecutor")
    public void sendPasswordChanged(String to, String name) {
        deliver(to, "Your Faster password was changed",
                "Hi " + name,
                List.of("The password of your Faster account was just changed, "
                        + "and every device was signed out."),
                null, null,
                "If this was not you, contact support@faster-app.org right away.");
    }

    @Async("emailExecutor")
    public void sendAccountDeleted(String to, String name) {
        deliver(to, "Your Faster account was deleted",
                "Goodbye, " + name,
                List.of("Your Faster account was deleted at your request. "
                        + "Records we must keep are handled as described in our "
                        + "Privacy Policy: https://faster-app.org/privacy/",
                        "Thank you for using Faster."),
                null, null,
                "If you did not delete your account, contact support@faster-app.org.");
    }

    @Async("emailExecutor")
    public void sendAdminAlert(String to, String subject, String text) {
        deliver(to, subject, "Hello", List.of(text), null, null,
                "You get this email because you are an administrator of Faster.");
    }

    // A paragraph starting with this is shown as a large code.
    private static final String CODE_MARK = "[[code]]";

    private void deliver(String to, String subject, String heading,
            List<String> paragraphs, String buttonLabel, String buttonUrl,
            String footnote) {
        if (!isEnabled()) {
            log.info("Email not sent (no mailbox configured): {}", subject);
            return;
        }
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(from);
            helper.setReplyTo(replyTo);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(
                    plainText(heading, paragraphs, buttonLabel, buttonUrl, footnote),
                    html(heading, paragraphs, buttonLabel, buttonUrl, footnote));
            mailSender.send(message);
            log.info("Email sent to {}: {}", mask(to), subject);
        } catch (Exception e) {
            log.error("Email to {} failed: {}", mask(to), e.getMessage());
        }
    }

    static String plainText(String heading, List<String> paragraphs,
            String buttonLabel, String buttonUrl, String footnote) {
        StringBuilder text = new StringBuilder(heading).append("\n\n");
        for (String p : paragraphs) {
            text.append(p.startsWith(CODE_MARK) ? p.substring(CODE_MARK.length()) : p)
                    .append("\n\n");
        }
        if (buttonUrl != null) {
            text.append(buttonLabel).append(": ").append(buttonUrl).append("\n\n");
        }
        return text.append(footnote).append("\n\n-- \nFaster - faster-app.org\n")
                .toString();
    }

    static String html(String heading, List<String> paragraphs,
            String buttonLabel, String buttonUrl, String footnote) {
        StringBuilder body = new StringBuilder();
        for (String p : paragraphs) {
            if (p.startsWith(CODE_MARK)) {
                body.append("<p style=\"font-size:32px;font-weight:700;letter-spacing:6px;"
                        + "color:#0A0A0B;margin:24px 0\">")
                        .append(esc(p.substring(CODE_MARK.length()))).append("</p>");
            } else {
                body.append("<p style=\"margin:0 0 16px\">").append(esc(p)).append("</p>");
            }
        }
        if (buttonUrl != null) {
            body.append("<p style=\"margin:28px 0\"><a href=\"").append(esc(buttonUrl))
                    .append("\" style=\"background:#00D1FF;color:#0A0A0B;padding:14px 28px;"
                            + "border-radius:10px;text-decoration:none;font-weight:700;"
                            + "display:inline-block\">")
                    .append(esc(buttonLabel)).append("</a></p>")
                    .append("<p style=\"font-size:13px;color:#6B6B76;margin:0 0 16px\">"
                            + "If the button does not work, open this link:<br>")
                    .append("<a href=\"").append(esc(buttonUrl))
                    .append("\" style=\"color:#0094B5;word-break:break-all\">")
                    .append(esc(buttonUrl)).append("</a></p>");
        }
        return "<!DOCTYPE html><html><body style=\"margin:0;background:#F2F2F5;"
                + "font-family:Arial,Helvetica,sans-serif;color:#1C1C22\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" "
                + "cellspacing=\"0\"><tr><td align=\"center\" style=\"padding:32px 16px\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" "
                + "cellspacing=\"0\" style=\"max-width:520px;background:#FFFFFF;"
                + "border-radius:16px;overflow:hidden\">"
                + "<tr><td style=\"background:#0A0A0B;padding:20px 28px;color:#00D1FF;"
                + "font-size:22px;font-weight:700;letter-spacing:3px\">FASTER</td></tr>"
                + "<tr><td style=\"padding:28px;font-size:15px;line-height:1.6\">"
                + "<h1 style=\"font-size:20px;margin:0 0 20px\">" + esc(heading) + "</h1>"
                + body
                + "<p style=\"font-size:13px;color:#6B6B76;margin:24px 0 0\">"
                + esc(footnote) + "</p></td></tr>"
                + "<tr><td style=\"padding:16px 28px;background:#F7F7F9;font-size:12px;"
                + "color:#8A8A94\">Faster company - Abou Samra, Tripoli, Lebanon<br>"
                + "<a href=\"mailto:support@faster-app.org\" style=\"color:#0094B5\">"
                + "support@faster-app.org</a> - "
                + "<a href=\"https://faster-app.org/privacy/\" style=\"color:#0094B5\">"
                + "Privacy Policy</a></td></tr>"
                + "</table></td></tr></table></body></html>";
    }

    // Names are typed by users.
    private static String esc(String text) {
        return HtmlUtils.htmlEscape(text == null ? "" : text, "UTF-8");
    }

    private static String mask(String email) {
        int at = email == null ? -1 : email.indexOf('@');
        return at <= 1 ? "***" : email.charAt(0) + "***" + email.substring(at);
    }
}

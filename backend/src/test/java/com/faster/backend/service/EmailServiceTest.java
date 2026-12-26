package com.faster.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;

import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

class EmailServiceTest {

    private final JavaMailSender sender = mock(JavaMailSender.class);

    @Test
    void sendsFromFasterWithRepliesToSupport() throws Exception {
        when(sender.createMimeMessage())
                .thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        new EmailService(sender, "support@faster-app.org",
                "Faster <no-reply@faster-app.org>", "support@faster-app.org")
                .sendPasswordResetCode("rana@example.test", "Rana", "482917", 10);

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(sent.capture());
        MimeMessage message = sent.getValue();
        assertEquals("no-reply@faster-app.org",
                ((InternetAddress) message.getFrom()[0]).getAddress());
        assertEquals("support@faster-app.org",
                ((InternetAddress) message.getReplyTo()[0]).getAddress());
        // The subject shows on a locked phone and in the logs.
        assertEquals("Your Faster password reset code", message.getSubject());
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        message.writeTo(raw);
        assertTrue(raw.toString().contains("text/plain"));
        assertTrue(raw.toString().contains("text/html"));
    }

    @Test
    void withoutAMailboxNothingIsSent() {
        EmailService service = new EmailService(sender, "", "a@b.test", "a@b.test");
        assertFalse(service.isEnabled());
        service.sendWelcome("rana@example.test", "Rana", "https://x.test");
        verifyNoInteractions(sender);
    }

    @Test
    void namesCannotAddHtml() {
        String html = EmailService.html("Hi <script>alert(1)</script>",
                List.of("[[code]]123456", "Plain <b>text</b>"),
                "Verify", "https://faster-app.org/api/auth/verify-email?token=a&b", "Footer");

        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertFalse(html.contains("<b>text"));
        assertTrue(html.contains(">123456</p>"));
        assertTrue(html.contains("token=a&amp;b"));
        assertFalse(EmailService.plainText("Hi", List.of("[[code]]123456"), null, null, "F")
                .contains("[[code]]"));
    }

    @Test
    void aFailingMailServerDoesNotThrow() {
        when(sender.createMimeMessage()).thenThrow(new RuntimeException("down"));
        new EmailService(sender, "support@faster-app.org", "a@b.test", "a@b.test")
                .sendPasswordChanged("rana@example.test", "Rana");
        verify(sender).createMimeMessage();
    }

    @Test
    void withoutAnAliasMailComesFromTheMailboxItself() throws Exception {
        when(sender.createMimeMessage())
                .thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        new EmailService(sender, "support@faster-app.org", "", "support@faster-app.org")
                .sendPasswordChanged("rana@example.test", "Rana");

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender).send(sent.capture());
        InternetAddress from = (InternetAddress) sent.getValue().getFrom()[0];
        assertEquals("support@faster-app.org", from.getAddress());
        assertEquals("Faster", from.getPersonal());
    }
}

package com.faster.backend.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.faster.backend.entity.MessageLog;
import com.faster.backend.repository.MessageLogRepository;

/** Anybody could tell the server that a message had failed or arrived. */
class TwilioWebhookControllerTest {

    private final MessageLogRepository logs = mock(MessageLogRepository.class);
    private final MessageLog message = MessageLog.builder()
            .status(MessageLog.DeliveryStatus.SENT).build();

    private MockMvc server(String authToken) {
        when(logs.findByProviderMessageId("SM1")).thenReturn(List.of(message));
        return MockMvcBuilders.standaloneSetup(new TwilioWebhookController(
                logs, authToken, "https://faster.test")).build();
    }

    private static MockHttpServletRequestBuilder delivered() {
        return post("/api/webhooks/twilio/status")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("MessageStatus", "delivered")
                .param("MessageSid", "SM1")
                .param("AccountSid", "AC1");
    }

    // HMAC-SHA1 with the key "test-token" over the address and
    // "AccountSidAC1MessageSidSM1MessageStatusdelivered", from another program.
    private static final String SIGNATURE = "CpJUkG/7dNBxq3wy/CbdmmWjlh8=";

    @Test
    void aSignedReportIsSaved() throws Exception {
        server("test-token").perform(delivered().header("X-Twilio-Signature", SIGNATURE))
                .andExpect(status().isOk());
        assertEquals(MessageLog.DeliveryStatus.DELIVERED, message.getStatus());
    }

    @Test
    void withoutTheRightSignatureNothingChanges() throws Exception {
        MockMvc server = server("test-token");
        server.perform(delivered()).andExpect(status().isForbidden());
        server.perform(delivered().header("X-Twilio-Signature", "AAAA")).andExpect(status().isForbidden());
        server.perform(delivered().param("ErrorCode", "1").header("X-Twilio-Signature", SIGNATURE))
                .andExpect(status().isForbidden());
        verify(logs, never()).save(any());
    }

    @Test
    void withoutATokenNobodyIsTrusted() throws Exception {
        server("").perform(delivered().header("X-Twilio-Signature", SIGNATURE))
                .andExpect(status().isForbidden());
    }
}

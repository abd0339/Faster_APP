package com.faster.backend.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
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
import com.faster.backend.service.CommunicationService;

/** Anybody could tell the server that a message had failed or arrived. */
class TwilioWebhookControllerTest {

    private final MessageLogRepository logs = mock(MessageLogRepository.class);
    private final CommunicationService communication = mock(CommunicationService.class);
    private final MessageLog message = MessageLog.builder().id(3L).channel("SMS")
            .status(MessageLog.DeliveryStatus.SENT).build();

    private MockMvc server(String authToken) {
        when(logs.findByProviderMessageId("SM1")).thenReturn(List.of(message));
        return MockMvcBuilders.standaloneSetup(new TwilioWebhookController(
                logs, authToken, "https://faster.test", communication)).build();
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
    private static final String UNDELIVERED = "9KMPl3OdWCiWS5YK2TLnTSa23xQ=";

    private void undelivered(MockMvc server) throws Exception {
        server.perform(post("/api/webhooks/twilio/status")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("MessageStatus", "undelivered")
                .param("MessageSid", "SM1")
                .param("AccountSid", "AC1")
                .header("X-Twilio-Signature", UNDELIVERED))
                .andExpect(status().isOk());
    }

    // Twilio can report the same failure twice.
    @Test
    void anUndeliveredWhatsAppGetsOneSms() throws Exception {
        message.setChannel("WHATSAPP");
        when(logs.markFailedOnce(eq(3L), anyString(), eq(MessageLog.DeliveryStatus.FAILED)))
                .thenReturn(1, 0);
        MockMvc server = server("test-token");

        undelivered(server);
        undelivered(server);

        verify(communication, times(1)).sendSmsInstead(message);
    }

    @Test
    void anUndeliveredSmsIsOnlyWrittenDown() throws Exception {
        undelivered(server("test-token"));

        assertEquals(MessageLog.DeliveryStatus.FAILED, message.getStatus());
        verify(communication, never()).sendSmsInstead(any());
    }

}

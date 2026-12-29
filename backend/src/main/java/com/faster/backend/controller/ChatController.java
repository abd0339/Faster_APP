package com.faster.backend.controller;

import java.util.List;
import java.util.Map;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.faster.backend.dto.AdminChatMessage;
import com.faster.backend.dto.ChatReadRequest;
import com.faster.backend.dto.ChatSendRequest;
import com.faster.backend.dto.ChatView;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.ChatService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** New messages also arrive live, on the topic that the GET gives. */
@RestController
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;
    private final AuthenticatedUserResolver authResolver;

    @GetMapping("/api/orders/{orderId}/chat")
    public ChatView read(@PathVariable Long orderId,
            @RequestParam(defaultValue = "0") long after, Authentication auth) {
        return chatService.read(orderId, authResolver.resolve(auth), after);
    }

    @PostMapping("/api/orders/{orderId}/chat")
    public ChatView.Message send(@PathVariable Long orderId,
            @Valid @RequestBody ChatSendRequest request, Authentication auth) {
        return chatService.send(orderId, authResolver.resolve(auth),
                request.clientId(), request.text());
    }

    @PostMapping("/api/orders/{orderId}/chat/read")
    public Map<String, Object> markRead(@PathVariable Long orderId,
            @Valid @RequestBody ChatReadRequest request, Authentication auth) {
        chatService.markRead(orderId, authResolver.resolve(auth), request.lastId());
        return Map.of("message", "ok");
    }

    @GetMapping("/api/admin/orders/{orderId}/chat")
    public List<AdminChatMessage> readAsAdmin(@PathVariable Long orderId, Authentication auth) {
        return chatService.readAsAdmin(orderId, authResolver.resolveId(auth));
    }
}

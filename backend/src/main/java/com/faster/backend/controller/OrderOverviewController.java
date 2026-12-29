package com.faster.backend.controller;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.faster.backend.dto.OrderOverview;
import com.faster.backend.security.AuthenticatedUserResolver;
import com.faster.backend.service.OrderOverviewService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class OrderOverviewController {

    private final OrderOverviewService overviewService;
    private final AuthenticatedUserResolver authResolver;

    @GetMapping("/api/orders/{orderId}/overview")
    public OrderOverview overview(@PathVariable Long orderId, Authentication auth) {
        return overviewService.of(orderId, authResolver.resolve(auth));
    }
}

package com.faster.backend.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.Executor;

// ─────────────────────────────────────────────────────
// AsyncConfig
//
// @EnableAsync (BackendApplication) was added so
// PushNotificationService.sendToUser could stop holding a DB row
// lock across the blocking Firebase HTTP call — but with no
// executor bean defined, Spring falls back to
// SimpleAsyncTaskExecutor, which spawns a brand-new, unpooled OS
// thread for every single @Async call instead of reusing a bounded
// pool. A burst of order-status changes (many drivers notified at
// once, or a slow Firebase endpoint) would then create unbounded
// concurrent threads with no queueing or cap — trading the
// original lock-holding problem for an unbounded-thread one.
// ─────────────────────────────────────────────────────
@Slf4j
@Configuration
public class AsyncConfig {

    @Bean(name = "pushNotificationExecutor")
    public Executor pushNotificationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("push-notif-");
        executor.initialize();
        return executor;
    }

    // Same reasoning as pushNotificationExecutor above, for
    // CommunicationService's Twilio SMS/WhatsApp sends — those ran the
    // blocking Twilio HTTP call on the request thread (order-creation,
    // driver-accept, debt notifications), including inside a
    // transaction in some call paths.
    // Email has its own small pool: a slow or unreachable mail server must
    // never hold up SMS codes on communicationExecutor. When it is full,
    // new emails are dropped and logged instead of failing the request.
    @Bean(name = "emailExecutor")
    public Executor emailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("email-");
        executor.setRejectedExecutionHandler((task, pool) ->
                log.error("Email queue full: an email was dropped"));
        executor.initialize();
        return executor;
    }

    // Runs the timed dispatch waves, and the @Scheduled jobs.
    @Bean(name = {"dispatchScheduler", "taskScheduler"})
    public ThreadPoolTaskScheduler dispatchScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(4);
        scheduler.setThreadNamePrefix("dispatch-");
        scheduler.initialize();
        return scheduler;
    }

    @Bean(name = "communicationExecutor")
    public Executor communicationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("comm-");
        executor.initialize();
        return executor;
    }
}

package com.faster.backend.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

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
    public ThreadPoolTaskExecutor pushNotificationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("push-notif-");
        finishBeforeStop(executor, 5);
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
    public ThreadPoolTaskExecutor emailExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("email-");
        finishBeforeStop(executor, 10);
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
    public ThreadPoolTaskExecutor communicationExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("comm-");
        finishBeforeStop(executor, 20);
        executor.initialize();
        return executor;
    }

    private static void finishBeforeStop(ThreadPoolTaskExecutor executor, int seconds) {
        executor.setAcceptTasksAfterContextClose(true);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(seconds);
    }

    // At a stop, for example a deploy: sends what still waits. Phase 1 is
    // after the web server and before Redis (0) and the database.
    // stop_grace_period in docker-compose.prod.yml must be longer than the
    // seconds above together.
    @Bean
    public SmartLifecycle waitingMessages(ThreadPoolTaskExecutor communicationExecutor,
            ThreadPoolTaskExecutor emailExecutor, ThreadPoolTaskExecutor pushNotificationExecutor) {
        return new SmartLifecycle() {
            private volatile boolean running;

            @Override
            public void start() {
                running = true;
            }

            @Override
            public void stop() {
                // Messages first: some of them become a push.
                communicationExecutor.shutdown();
                emailExecutor.shutdown();
                pushNotificationExecutor.shutdown();
                running = false;
            }

            @Override
            public boolean isRunning() {
                return running;
            }

            @Override
            public int getPhase() {
                return 1;
            }
        };
    }
}

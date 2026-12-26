package com.faster.backend.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class ShutdownTest {

    // Stops like the real Redis connection does.
    static class Redis implements SmartLifecycle {
        private volatile boolean running;

        @Override
        public void start() {
            running = true;
        }

        @Override
        public void stop() {
            running = false;
        }

        @Override
        public boolean isRunning() {
            return running;
        }

        @Override
        public int getPhase() {
            return 0;
        }
    }

    // A code that waits to be sent must not get lost in a deploy.
    @Test
    void waitingMessagesAreSentBeforeTheStop() {
        var context = new AnnotationConfigApplicationContext(AsyncConfig.class, Redis.class);
        Redis redis = context.getBean(Redis.class);
        Executor sms = context.getBean("communicationExecutor", Executor.class);
        Executor push = context.getBean("pushNotificationExecutor", Executor.class);
        Executor email = context.getBean("emailExecutor", Executor.class);
        AtomicInteger sent = new AtomicInteger();
        Runnable send = () -> {
            pause();
            if (redis.isRunning()) {
                sent.incrementAndGet();
            }
        };
        for (int i = 0; i < 12; i++) {
            email.execute(send);
            // A message to somebody with the app becomes a push.
            sms.execute(() -> {
                send.run();
                push.execute(send);
            });
        }

        context.close();

        assertEquals(36, sent.get());
    }

    private static void pause() {
        try {
            Thread.sleep(30);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

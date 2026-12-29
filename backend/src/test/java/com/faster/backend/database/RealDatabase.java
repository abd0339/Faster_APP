package com.faster.backend.database;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Starts the whole backend on a real PostgreSQL and Redis, with nothing that
 * could send a message. Runs only when TEST_DB_URL is set, as in the pipeline:
 * TEST_DB_URL, DB_USERNAME, DB_PASSWORD, REDIS_HOST and REDIS_PORT of an empty
 * test database.
 */
@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = "jdbc:postgresql:.+")
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL}",
        "app.jwt.secret=only-for-tests-only-for-tests-only-for-tests-only-for-tests",
        "app.upload.dir=target/test-uploads",
        "app.private-upload.dir=target/test-private-uploads",
        "firebase.service-account-path=",
        "twilio.account-sid=",
        "twilio.auth-token=only-for-tests",
        "twilio.whatsapp.order-placed-sid=HXplaced",
        "app.base.url=https://faster.test",
        "spring.mail.host=localhost",
        "spring.mail.username="
})
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@interface RealDatabase {
}

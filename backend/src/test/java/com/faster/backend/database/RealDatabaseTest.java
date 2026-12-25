package com.faster.backend.database;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.sql.Connection;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
        "twilio.auth-token=",
        "spring.mail.host=localhost",
        "spring.mail.username="
})
class RealDatabaseTest {

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbc;

    // The start itself proves the rest: Hibernate compares every table with
    // the code and stops when a column is missing.
    @Test
    void anEmptyDatabaseGetsItsTables() {
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM exchange_rate", Integer.class));
    }

    // The live database had its tables long before Flyway.
    @Test
    void aDatabaseFromBeforeFlywayKeepsItsData() throws Exception {
        jdbc.execute("DROP SCHEMA IF EXISTS before_flyway CASCADE");
        jdbc.execute("CREATE SCHEMA before_flyway");
        try (Connection connection = dataSource.getConnection()) {
            connection.setSchema("before_flyway");
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V1__first_schema.sql"));
            JdbcTemplate old = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            old.update("UPDATE exchange_rate SET usd_to_lbp_rate = 90000");

            Flyway.configure().dataSource(dataSource).schemas("before_flyway")
                    .baselineOnMigrate(true).baselineVersion("1").load().migrate();

            assertEquals("BASELINE", old.queryForObject(
                    "SELECT type FROM flyway_schema_history WHERE version = '1'", String.class));
            assertEquals(90000, old.queryForObject(
                    "SELECT usd_to_lbp_rate FROM exchange_rate", Integer.class));
            connection.setSchema("public");
        }
        jdbc.execute("DROP SCHEMA before_flyway CASCADE");
    }
}

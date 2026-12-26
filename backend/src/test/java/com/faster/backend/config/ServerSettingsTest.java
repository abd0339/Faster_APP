package com.faster.backend.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

// A setting that the compose file does not hand over keeps its default,
// whatever the .env file on the server says.
class ServerSettingsTest {

    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final Path INFRA = Path.of("../infra");

    @Test
    void everySettingReachesTheContainer() throws IOException {
        Set<String> read = names(RESOURCES.resolve("application.properties"), "\\$\\{([A-Z][A-Z0-9_]*)");
        read.addAll(names(RESOURCES.resolve("application-prod.properties"), "\\$\\{([A-Z][A-Z0-9_]*)"));
        // The compose file mounts the key at the default place.
        read.remove("FIREBASE_SERVICE_ACCOUNT_PATH");

        assertThat(names(INFRA.resolve("docker-compose.prod.yml"), "(?m)^      ([A-Z][A-Z0-9_]*):"))
                .containsAll(read);
    }

    @Test
    void everySettingIsInTheExample() throws IOException {
        Path compose = INFRA.resolve("docker-compose.prod.yml");
        Set<String> settable = names(compose, "\\$\\{([A-Z][A-Z0-9_]*)");
        settable.addAll(names(compose, "(?m)^      ([A-Z][A-Z0-9_]*):$"));

        assertThat(names(INFRA.resolve("env.example"), "(?m)^(?:# )?([A-Z][A-Z0-9_]*)="))
                .containsExactlyInAnyOrderElementsOf(settable);
    }

    private static Set<String> names(Path file, String pattern) throws IOException {
        Set<String> names = new TreeSet<>();
        Pattern.compile(pattern).matcher(Files.readString(file).replace("\r", "")).results()
                .forEach(match -> names.add(match.group(1)));
        return names;
    }
}

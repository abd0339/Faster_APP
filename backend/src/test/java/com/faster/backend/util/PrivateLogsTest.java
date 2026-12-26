package com.faster.backend.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** Logs are read by more people, and kept longer, than an account. */
class PrivateLogsTest {

    private static final Pattern LOG = Pattern.compile("\\blog\\.(info|warn|error|debug)\\((.*?)\\);",
            Pattern.DOTALL);
    private static final Pattern PRIVATE = Pattern.compile("getPhone\\(|[pP]hone\\b|getEmail\\(|\\bto\\b"
            + "|getFullName\\(|[tT]rackingCode|[aA]ddress\\b|\\bcode\\b");

    @Test
    void noLogLineHoldsANamePhoneAddressOrCode() throws IOException {
        List<String> found = new ArrayList<>();
        int lines = 0;
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher log = LOG.matcher(Files.readString(file));
                while (log.find()) {
                    lines++;
                    // What stays after the texts and what is masked.
                    String values = log.group(2)
                            .replaceAll("\"([^\"\\\\]|\\\\.)*\"", "")
                            .replaceAll("Mask\\.\\w+\\((\\w+|\\w+\\.\\w+\\(\\))\\)", "");
                    if (PRIVATE.matcher(values).find()) {
                        found.add(file.getFileName() + ": " + values.strip().replaceAll("\\s+", " "));
                    }
                }
            }
        }
        assertTrue(lines > 50, "found only " + lines + " log lines");
        assertEquals(List.of(), found);
    }

    @Test
    void aMaskKeepsJustEnoughToRecogniseANumber() {
        assertEquals("+961****56", Mask.phone("+96170123456"));
        assertEquals("***", Mask.phone("7012"));
        assertEquals("***", Mask.phone(null));
    }

    // Twilio and the database repeat the value in their error text.
    @Test
    void numbersAndAddressesInsideATextAreMasked() {
        assertEquals("The 'To' number +961****56 is not valid (21211)",
                Mask.text("The 'To' number +96170123456 is not valid (21211)"));
        assertEquals("Key (phone)=(+961****56) already exists",
                Mask.text("Key (phone)=(+96170123456) already exists"));
        assertEquals("Key (email)=(s***@example.test) already exists",
                Mask.text("Key (email)=(sami@example.test) already exists"));
        assertEquals(null, Mask.text(null));
    }
}

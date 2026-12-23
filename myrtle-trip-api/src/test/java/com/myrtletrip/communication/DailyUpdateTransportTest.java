package com.myrtletrip.communication;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class DailyUpdateTransportTest {
    @Test void liveModeFailsClosedWithoutPublicUrlAndCredentials() {
        var env = new MockEnvironment().withProperty("gem.mail.mode", "smtp");
        var transport = new DailyUpdateTransport(env);
        assertEquals("disabled", transport.mode());
        env.setProperty("gem.mail.participant-url", "http://localhost:5173/participant");
        assertNull(transport.publicUrl());
        env.setProperty("gem.mail.participant-url", "https://example.invalid/participant");
        env.setProperty("gem.mail.host", "smtp.example.invalid");
        env.setProperty("gem.mail.username", "sender@example.invalid");
        env.setProperty("gem.mail.password", "test-placeholder");
        assertEquals("smtp", transport.mode());
        env.setActiveProfiles("e2e");
        assertEquals("capture", transport.mode());
    }

    @Test void captureWritesReviewableMimeMessageWithoutSmtp(@TempDir Path directory) throws Exception {
        var env = new MockEnvironment().withProperty("gem.mail.mode", "capture")
                .withProperty("gem.mail.capture-dir", directory.toString())
                .withProperty("gem.mail.username", "organizer@example.invalid");
        var transport = new DailyUpdateTransport(env);
        var body = new DailyUpdateMessage.Body("<p>Archived HTML</p>", "Archived text", List.of());
        Path file = Path.of(transport.capture(UUID.randomUUID().toString(), LocalDate.of(2027, 4, 21),
                "Daily update", body, List.of("golfer@example.invalid")));
        assertEquals(directory, file.getParent());
        assertTrue(file.getFileName().toString().endsWith(".eml"));
        try (var input = Files.newInputStream(file)) {
            var email = new MimeMessage(Session.getInstance(new Properties()), input);
            assertEquals("Daily update", email.getSubject());
            assertEquals("golfer@example.invalid", email.getRecipients(Message.RecipientType.BCC)[0].toString());
            assertTrue(containsPart(email, "text/html", "Archived HTML"));
            assertTrue(containsPart(email, "text/plain", "Archived text"));
        }
    }

    @Test void captureWorksWithoutConfiguredSender(@TempDir Path directory) throws Exception {
        var env = new MockEnvironment().withProperty("gem.mail.mode", "capture")
                .withProperty("gem.mail.capture-dir", directory.toString());
        var transport = new DailyUpdateTransport(env);
        var body = new DailyUpdateMessage.Body("<p>Preview</p>", "Preview", List.of());
        Path file = Path.of(transport.capture(UUID.randomUUID().toString(), LocalDate.of(2027, 4, 21),
                "Test only", body, List.of("golfer@example.invalid")));
        try (var input = Files.newInputStream(file)) {
            var email = new MimeMessage(Session.getInstance(new Properties()), input);
            assertEquals("Test only", email.getSubject());
            assertEquals("golfer@example.invalid", email.getRecipients(Message.RecipientType.BCC)[0].toString());
            assertTrue(containsPart(email, "text/html", "Preview"));
        }
    }

    private static boolean containsPart(Part part, String mime, String expected) throws Exception {
        if (part.isMimeType(mime)) return part.getContent().toString().contains(expected);
        if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++)
                if (containsPart(multipart.getBodyPart(i), mime, expected)) return true;
        }
        return false;
    }

    @Test void onlySingleMailboxAddressesAreEligible() {
        assertTrue(DailyUpdateTransport.validEmail("golfer@example.invalid"));
        assertFalse(DailyUpdateTransport.validEmail("golfer@example.invalid,other@example.invalid"));
        assertFalse(DailyUpdateTransport.validEmail("Golfer <golfer@example.invalid>"));
        assertFalse(DailyUpdateTransport.validEmail("golfer@example.invalid\r\nBcc:x@example.invalid"));
        assertFalse(DailyUpdateTransport.validEmail("not-an-email"));
        assertFalse(DailyUpdateTransport.validEmail(null));
    }
}

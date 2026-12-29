package com.myrtletrip.communication;

import com.myrtletrip.system.security.LocalDevUi;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.InternetAddress;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.UUID;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

@Component
class DailyUpdateTransport {
    private final Environment env;
    DailyUpdateTransport(Environment env) { this.env = env; }

    String mode() {
        // Even if live environment variables leak into Secure DEV or E2E, never deliver.
        if (env.acceptsProfiles(Profiles.of("gem-secure-dev", "e2e", "test"))) return "capture";
        String mode = prop("gem.mail.mode").toLowerCase(Locale.ROOT);
        if ("capture".equals(mode)) return mode;
        if ("smtp".equals(mode) && configured()) return mode;
        return "disabled";
    }

    String sender() { return prop("gem.mail.username"); }

    String publicUrl() {
        if (env.acceptsProfiles(Profiles.of("gem-secure-dev"))) {
            return LocalDevUi.secureParticipantCaptureUrl(env);
        }
        String configured = prop("gem.mail.participant-url");
        try {
            URI uri = URI.create(configured);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || !host.contains(".")
                    || host.equalsIgnoreCase("localhost") || host.endsWith(".localhost")
                    || host.matches("[0-9.]+") || host.endsWith(".local")
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || !"/participant".equals(uri.getPath())) return null;
            return uri.toASCIIString();
        } catch (IllegalArgumentException ex) { return null; }
    }

    private boolean configured() {
        return !prop("gem.mail.host").isBlank() && validEmail(sender())
                && !prop("gem.mail.password").isBlank() && publicUrl() != null
                && port() > 0 && port() <= 65535;
    }

    private int port() {
        try { return Integer.parseInt(env.getProperty("gem.mail.port", "587")); }
        catch (NumberFormatException ex) { return -1; }
    }

    private String prop(String name) { return env.getProperty(name, "").strip(); }

    static boolean validEmail(String email) {
        if (email == null || email.length() > 254 || !email.matches("[^@\\s,;<>]+@[^@\\s,;<>]+\\.[^@\\s,;<>]+")) return false;
        try {
            InternetAddress address = new InternetAddress(email, true);
            address.validate();
            return email.equals(address.getAddress()) && address.getPersonal() == null;
        } catch (Exception ex) { return false; }
    }

    void send(String subject, DailyUpdateMessage.Body body, List<String> addresses) throws Exception {
        if (!"smtp".equals(mode())) throw new IllegalStateException("Live delivery is disabled.");
        var sender = new JavaMailSenderImpl();
        sender.setHost(prop("gem.mail.host"));
        sender.setPort(port());
        sender.setUsername(sender());
        sender.setPassword(prop("gem.mail.password"));
        sender.setDefaultEncoding("UTF-8");
        var properties = new Properties();
        properties.setProperty("mail.smtp.auth", "true");
        properties.setProperty("mail.smtp.starttls.enable", "true");
        properties.setProperty("mail.smtp.starttls.required", "true");
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        properties.setProperty("mail.smtp.connectiontimeout", "10000");
        properties.setProperty("mail.smtp.timeout", "20000");
        properties.setProperty("mail.smtp.writetimeout", "20000");
        sender.setJavaMailProperties(properties);
        var message = sender.createMimeMessage();
        populate(message, sender(), subject, body, addresses);
        sender.send(message);
    }

    /** Local review copy only; never contacts any mail server. */
    String capture(String id, LocalDate date, String subject, DailyUpdateMessage.Body body, List<String> addresses) throws Exception {
        if (!"capture".equals(mode())) throw new IllegalStateException("Test capture is not enabled.");
        // Test profiles ignore the normal configured directory.
        boolean isolated = env.acceptsProfiles(Profiles.of("e2e", "test"));
        String configured = prop("gem.mail.capture-dir");
        Path directory = isolated
                ? Path.of(System.getProperty("java.io.tmpdir"), "gem-test-email-captures")
                : configured.isBlank() ? Path.of(System.getProperty("user.home"), ".gem", "email-captures") : Path.of(configured);
        directory = directory.toAbsolutePath().normalize();
        Files.createDirectories(directory);
        Path target = directory.resolve("gem-daily-" + date + "-" + UUID.fromString(id) + ".eml");
        var message = new MimeMessage(Session.getInstance(new Properties()));
        populate(message, sender(), subject, body, addresses);
        message.saveChanges();
        // Write to a unique temporary file, then move; never overwrite a capture.
        Path temporary = Files.createTempFile(directory, ".gem-capture-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporary)) {
                message.writeTo(output);
            }
            Files.move(temporary, target);
            return target.toString();
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void populate(MimeMessage message, String from, String subject,
                                 DailyUpdateMessage.Body body, List<String> addresses) throws Exception {
        var helper = new MimeMessageHelper(message, true, "UTF-8");
        if (validEmail(from)) {
            helper.setFrom(from, "Golf Event Manager");
            helper.setTo(from);
        }
        helper.setSubject(subject);
        helper.setText(body.text(), body.html());
        // Do not disclose the golfer mailing list in live delivery; the organizer receives the To copy.
        for (String address : addresses) {
            if (!address.equalsIgnoreCase(from))
                message.addRecipient(Message.RecipientType.BCC, new InternetAddress(address, true));
        }
    }
}

package com.myrtletrip.system.security;

import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** Fixed local build output only. No fallback to the offline UI. */
@RestController
@Profile("gem-secure-dev")
class SecureDevUiController {
    static final Path BUILD_DIRECTORY = Path.of("target", "gem-secure-ui").toAbsolutePath().normalize();

    @GetMapping("/secure")
    ResponseEntity<Void> redirect() {
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/secure/")).cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping(value = "/secure/", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<Resource> ui() {
        Resource page = new FileSystemResource(BUILD_DIRECTORY.resolve("secure-dev.html"));
        if (!page.isReadable()) {
            // Diagnostics remain useful before the UI build has been installed.
            page = new ByteArrayResource("""
                    <!doctype html><html lang="en"><head><meta charset="utf-8"><title>GEM Secure DEV</title></head>
                    <body><h1>Secure DEV UI not installed</h1>
                    <p>Build and install the secure UI from the GEM UI project.</p>
                    <p><a href="/">Authentication diagnostics</a></p></body></html>
                    """.getBytes(StandardCharsets.UTF_8));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.TEXT_HTML).body(page);
    }
}

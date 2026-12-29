package com.myrtletrip.system.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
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
import java.nio.file.Files;
import java.io.IOException;
import java.util.Map;

/** Shared UI shell and non-sensitive server-selected runtime metadata.
 * The historical class name is retained to replace the original controller
 * in existing source overlays; the old separate secure build is not served.
 */
@RestController
@Profile({"gem-offline-dev", "gem-secure-dev", "e2e"})
class SecureDevUiController {
    private final Path buildDirectory;
    private final String mode;
    private final LocalDevUi secureUi;

    SecureDevUiController(Environment environment) {
        RuntimeModeGuard.requireSafe(environment);
        buildDirectory = buildDirectory(environment);
        mode = switch (environment.getActiveProfiles()[0]) {
            case RuntimeModeGuard.SECURE -> "secure";
            case RuntimeModeGuard.OFFLINE -> "offline";
            case "e2e" -> "e2e";
            default -> throw new IllegalStateException("Unknown GEM runtime.");
        };
        secureUi = "secure".equals(mode) ? LocalDevUi.from(environment) : LocalDevUi.DIRECT;
    }

    static Path buildDirectory(Environment environment) {
        // Local deployment configuration only. No request parameters affect
        // the directory or mode. Fixed sibling path supports normal STS use.
        return Path.of(environment.getProperty("GEM_UI_DIST",
                "../../myrtle-trip-ui/dist")).toAbsolutePath().normalize();
    }

    @GetMapping("/api/runtime")
    ResponseEntity<Map<String, String>> runtime() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("mode", mode));
    }

    @GetMapping({"/secure", "/secure/"})
    ResponseEntity<Void> redirect(HttpServletRequest request) {
        // Preserve existing secure bookmarks (group/admin selection).
        try {
            String query = request.getQueryString();
            URI target = URI.create(secureUi.returnToUi(query == null ? "" : "?" + query));
            return ResponseEntity.status(HttpStatus.FOUND)
                    .location(target).cacheControl(CacheControl.noStore()).build();
        } catch (IllegalArgumentException invalid) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        }
    }

    @GetMapping(value = "/", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<Resource> ui() {
        if (secureUi == LocalDevUi.VITE) {
            return ResponseEntity.status(HttpStatus.SEE_OTHER)
                    .location(URI.create(secureUi.returnToUi("")))
                    .cacheControl(CacheControl.noStore()).build();
        }
        Resource page = new FileSystemResource(buildDirectory.resolve("index.html"));
        if (!hasCommonBuild()) {
            page = new ByteArrayResource("""
                    <!doctype html><html lang="en"><head><meta charset="utf-8"><title>Golf Event Manager</title></head>
                    <body><h1>GEM UI not built</h1>
                    <p>The common UI build is missing or outdated. Run npm run build for a built preview, or use npm run dev and open http://localhost:5173/.</p>
                    </body></html>
                    """.getBytes(StandardCharsets.UTF_8));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.TEXT_HTML).body(page);
    }

    private boolean hasCommonBuild() {
        try {
            Path index = buildDirectory.resolve("index.html");
            return Files.isRegularFile(index) && Files.size(index) < 1_000_000 &&
                    Files.readString(index).contains("name=\"gem-runtime-ui\" content=\"unified-v1\"");
        } catch (IOException | SecurityException unavailable) {
            return false;
        }
    }

    // Offline uses the existing browser routes and participant links; secure
    // mode keeps its hash router and never exposes these server-side routes.
    @GetMapping(value = {"/trips", "/trips/**", "/rounds", "/rounds/**",
            "/admin", "/admin/**"}, produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<Resource> offlineRoutes() {
        return "secure".equals(mode) ? ResponseEntity.status(HttpStatus.FORBIDDEN).build() : ui();
    }

    @GetMapping(value = "/participant", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<Resource> participant() {
        // Vite serves its own common shell; no redirect that could lose a link's group.
        return secureUi == LocalDevUi.VITE ? ResponseEntity.status(HttpStatus.FORBIDDEN).build() : ui();
    }

    @GetMapping({"/gem-icon.ico", "/gem-touch-icon.png", "/favicon.svg", "/icons.svg"})
    ResponseEntity<Resource> publicIcon(HttpServletRequest request) {
        String name = request.getRequestURI().substring(1);
        MediaType media = switch (name) {
            case "gem-icon.ico" -> MediaType.parseMediaType("image/x-icon");
            case "gem-touch-icon.png" -> MediaType.IMAGE_PNG;
            case "favicon.svg", "icons.svg" -> MediaType.parseMediaType("image/svg+xml");
            default -> null;
        };
        if (media == null) return ResponseEntity.notFound().build();
        Resource resource = new FileSystemResource(buildDirectory.resolve(name));
        return resource.isReadable() ? ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(media).body(resource) : ResponseEntity.notFound().build();
    }
}

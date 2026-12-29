package com.myrtletrip.system.security;

import com.myrtletrip.system.routing.GroupRequestScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(classes={UnifiedOfflineRuntimeTest.Fixture.class, LocalOfflineSecurity.class,
        SecureDevUiController.class, SecureDevUiAssets.class})
@ActiveProfiles("gem-offline-dev")
@TestPropertySource(properties={"server.address=127.0.0.1","server.port=8082","server.forward-headers-strategy=none",
        "spring.datasource.url=jdbc:postgresql://localhost:5432/myrtle_trip","gem.mail.mode=capture"})
class UnifiedOfflineRuntimeTest {
    static final Path BUILD=fixtureBuild();

    private static Path fixtureBuild() {
        try {
            Path root=Files.createTempDirectory("gem-common-ui-test");
            root.toFile().deleteOnExit();
            Path index=root.resolve("index.html");
            Files.writeString(index, """
                    <!doctype html><html><head><meta name="gem-runtime-ui" content="unified-v1" /></head>
                    <body>Common UI fixture</body></html>
                    """);
            index.toFile().deleteOnExit();
            Path assets=Files.createDirectory(root.resolve("assets"));
            assets.toFile().deleteOnExit();
            Path js=assets.resolve("fixture.js");
            Files.writeString(js,"console.log('fixture');");
            js.toFile().deleteOnExit();
            return root;
        } catch (IOException failure) { throw new IllegalStateException(failure); }
    }

    @DynamicPropertySource
    static void uiPath(DynamicPropertyRegistry registry) {
        registry.add("GEM_UI_DIST",BUILD::toString);
    }

    @Configuration(proxyBeanMethods=false)
    @EnableWebMvc
    static class Fixture {
        @Bean FixtureTrips fixtureTrips() { return new FixtureTrips(); }
    }

    @RestController
    static class FixtureTrips {
        final AtomicInteger requests=new AtomicInteger();
        @GetMapping("/api/trips") Map<String,String> read() {
            requests.incrementAndGet(); return Map.of("value","offline");
        }
        @PostMapping("/api/trips") Map<String,String> write() {
            requests.incrementAndGet(); return Map.of("value","written");
        }
    }
    @Autowired WebApplicationContext context;
    @Autowired FixtureTrips trips;
    MockMvc mvc;
    @BeforeEach void setup() {
        trips.requests.set(0);
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test void serverChoosesOfflineWithoutIdentityProvider() throws Exception {
        mvc.perform(get("/api/runtime").param("mode","secure")).andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("offline"))
                .andExpect(header().string("Cache-Control","no-store"));
        for (String path : new String[]{"/","/trips/9","/rounds/2/scoring","/admin/players","/participant"}) {
            mvc.perform(get(path)).andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("text/html"))
                    .andExpect(content().string(containsString("Common UI fixture")));
        }
        mvc.perform(get("/assets/fixture.js")).andExpect(status().isOk())
                .andExpect(content().string(containsString("fixture")));
        mvc.perform(get("/api/not-a-route")).andExpect(status().isNotFound());
        assertEquals(0,trips.requests.get());
    }

    @Test void oldSecureDocumentCannotReadOrWriteOfflineData() throws Exception {
        String id="aaaaaaaa-aaaa-4aaa-aaaa-aaaaaaaaaaaa";
        mvc.perform(get("/api/trips").header(GroupRequestScope.GROUP_HEADER,id)).andExpect(status().isForbidden());
        mvc.perform(post("/api/trips").header(GroupRequestScope.GROUP_HEADER,id)).andExpect(status().isForbidden());
        mvc.perform(post("/api/trips").header("X-CSRF-TOKEN","old-token")).andExpect(status().isForbidden());
        mvc.perform(get("/api/participant/event").header("X-GEM-Participant-Group","myrtle-beach")).andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/session")).andExpect(status().isForbidden());
        mvc.perform(get("/api/system/overview")).andExpect(status().isForbidden());
        assertEquals(0,trips.requests.get());
        mvc.perform(get("/api/trips")).andExpect(status().isOk()).andExpect(jsonPath("$.value").value("offline"));
        mvc.perform(post("/api/trips")).andExpect(status().isOk()).andExpect(jsonPath("$.value").value("written"));
        assertEquals(2,trips.requests.get());
    }
}

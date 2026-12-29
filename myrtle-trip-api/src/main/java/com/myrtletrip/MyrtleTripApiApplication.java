package com.myrtletrip;

import com.myrtletrip.system.security.RuntimeModeGuard;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class MyrtleTripApiApplication {
    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(MyrtleTripApiApplication.class);
        // Validate the explicit local startup mode before any datasource,
        // migration, persistence context or security configuration starts.
        app.addInitializers(context -> RuntimeModeGuard.requireSafe(context.getEnvironment()));
        app.run(args);
    }
}

package com.myrtletrip.authdev;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.env.Environment;

/**
 * Separate Maven test application with registry-only read access; no group data.
 * Not a production application and never part of the ordinary API scan.
 */
@SpringBootApplication
public class CognitoDevApplication {
    public static void main(String[] args) {
        if (args.length != 0) {
            throw new IllegalArgumentException("Cognito DEV harness accepts no application arguments.");
        }
        var app = new SpringApplication(CognitoDevApplication.class);
        app.addInitializers(context -> requireLoopback(context.getEnvironment()));
        app.run(args);
    }

    static void requireLoopback(Environment env) {
        if (!"127.0.0.1".equals(env.getProperty("server.address"))
                || !"8082".equals(env.getProperty("server.port"))
                || !env.getProperty("server.servlet.context-path", "").isEmpty()
                || Boolean.parseBoolean(env.getProperty("server.ssl.enabled", "false"))
                || !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy", ""))) {
            throw new IllegalStateException("GEM Cognito DEV verification requires loopback HTTP localhost:8082, without a proxy or context path.");
        }
    }
}

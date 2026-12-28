package com.myrtletrip.authdev;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
class RegistryDevConfiguration {
    @Bean
    RegistryAuthorization.Lookup registryLookup(Environment env) {
        // Explicit enablement is handled by the local startup script.
        // No password -> identity probe only; permissions fail closed.
        return DevRegistryLookup.local(env.getProperty("GEM_AUTH_REGISTRY_PASSWORD"));
    }

    @Bean
    RegistryAuthorization registryAuthorization(RegistryAuthorization.Lookup lookup) {
        return new RegistryAuthorization(lookup);
    }
}

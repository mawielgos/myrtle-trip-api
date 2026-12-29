package com.myrtletrip.system.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Shared Vite-generated asset directory, distinct from API paths. */
@Configuration(proxyBeanMethods = false)
@Profile({"gem-offline-dev", "gem-secure-dev", "e2e"})
class SecureDevUiAssets implements WebMvcConfigurer {
    private final Environment environment;

    SecureDevUiAssets(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = SecureDevUiController.buildDirectory(environment).resolve("assets").toUri().toString();
        if (!location.endsWith("/")) location += "/";
        registry.addResourceHandler("/assets/**").addResourceLocations(location)
                .setCacheControl(CacheControl.noStore());
    }
}

package com.myrtletrip.system.security;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Serve only Vite's generated assets from a separate, local build directory. */
@Configuration(proxyBeanMethods = false)
@Profile("gem-secure-dev")
class SecureDevUiAssets implements WebMvcConfigurer {
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = SecureDevUiController.BUILD_DIRECTORY.resolve("assets").toUri().toString();
        if (!location.endsWith("/")) location += "/";
        registry.addResourceHandler("/secure/assets/**")
                .addResourceLocations(location)
                .setCacheControl(CacheControl.noStore());
    }
}

package com.myrtletrip.system.security;

import com.myrtletrip.system.routing.GroupRequestScope;
import com.myrtletrip.system.routing.RoutedDevPools;
import com.myrtletrip.system.routing.ScopedGroupDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

import java.sql.SQLException;

@Configuration(proxyBeanMethods = false)
@Profile("gem-secure-dev")
class RoutedDevConfiguration {
    @Bean(destroyMethod = "close")
    RoutedDevPools routedDevPools(Environment env) throws SQLException {
        RuntimeModeGuard.requireSafe(env);
        return new RoutedDevPools(env.getProperty("GEM_ROUTED_REGISTRY_PASSWORD"),
                env.getProperty("GEM_ROUTED_GROUP_PASSWORD"),
                env.getProperty("GEM_ROUTED_REGISTRY_WRITER_PASSWORD"),
                env.getProperty("GEM_ROUTED_PARTICIPANT_PASSWORD"));
    }

    @Bean
    com.myrtletrip.system.routing.SecureParticipantReader secureParticipantReader(RoutedDevPools pools) {
        return pools.participantReader();
    }

    // The only DataSource bean. Both Boot JPA and JdbcTemplate use this.
    // Pool holder closes the underlying pools when the application stops.
    @Bean(destroyMethod = "")
    ScopedGroupDataSource dataSource(RoutedDevPools pools) {
        return pools.scoped();
    }

    @Bean
    GroupRequestScope groupRequestScope(ScopedGroupDataSource dataSource) {
        return new GroupRequestScope(dataSource);
    }

    @Bean
    SystemAdministrationService systemAdministrationService(RoutedDevPools pools) {
        return new SystemAdministrationService(pools.registryWriter(),pools::configuredGroup);
    }

    @Bean
    RegistryAuthorization registryAuthorization(RoutedDevPools pools) {
        return new RegistryAuthorization(new DevRegistryLookup(pools.registry()));
    }
}

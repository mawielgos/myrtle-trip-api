package com.myrtletrip.system.security;

import com.myrtletrip.system.routing.GroupRequestScope;
import com.myrtletrip.system.routing.DevGroupSlot;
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
    @Bean
    DevMfaPolicy devMfaPolicy(Environment env) { return DevMfaPolicy.from(env); }

    @Bean(destroyMethod = "close")
    RoutedDevPools routedDevPools(Environment env, DevMfaPolicy mfaPolicy) throws SQLException {
        RuntimeModeGuard.requireSafe(env);
        return new RoutedDevPools(env.getProperty("GEM_ROUTED_REGISTRY_PASSWORD"),
                env.getProperty("GEM_ROUTED_GROUP_PASSWORD"),
                env.getProperty("GEM_ROUTED_REGISTRY_WRITER_PASSWORD"),
                env.getProperty("GEM_ROUTED_PARTICIPANT_PASSWORD"), mfaPolicy,
                DevGroupSlot.parse(env.getProperty("GEM_DEV_GROUP_SLOTS")), env::getProperty);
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

    @Bean(destroyMethod = "close")
    CommissionerInvitationGateway commissionerInvitationGateway(Environment environment, CognitoDevSettings settings) {
        return CognitoDevInvitationGateway.from(environment, settings);
    }

    @Bean
    SystemAdministrationService systemAdministrationService(RoutedDevPools pools, DevMfaPolicy mfaPolicy,
                                                              CommissionerInvitationGateway invitations) {
        return new SystemAdministrationService(pools.registryWriter(),pools::configuredGroup,mfaPolicy,
                pools.slots(),pools::emptySlot,invitations);
    }

    @Bean
    RegistryAuthorization registryAuthorization(RoutedDevPools pools, DevMfaPolicy mfaPolicy) {
        return new RegistryAuthorization(new DevRegistryLookup(pools.registry()),mfaPolicy);
    }
}

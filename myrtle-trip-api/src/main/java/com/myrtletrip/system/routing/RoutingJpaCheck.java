package com.myrtletrip.system.routing;

import com.myrtletrip.player.repository.PlayerRepository;
import com.myrtletrip.trip.repository.TripRepository;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Standalone integration exercise, invoked only by the guarded local routing test.
 * Reuses the real GEM JPA mappings/repositories and a Spring transaction manager,
 * with the same routed datasource used for JdbcTemplate. No app context scan,
 * controller, HTTP server, ordinary datasource or synthetic login endpoint.
 */
final class RoutingJpaCheck {
    private RoutingJpaCheck() {}

    static void verify(GroupDatabaseRouter router,
                       GroupDatabaseRouter.Identity admin,
                       GroupDatabaseRouter.Identity commA,
                       GroupDatabaseRouter.Identity commB,
                       UUID groupA, UUID groupB) throws SQLException {
        var scoped = new ScopedGroupDataSource(router);
        var requestScope = new GroupRequestScope(scoped);
        noScope(scoped);
        var emfBean = new LocalContainerEntityManagerFactoryBean();
        emfBean.setPersistenceUnitName("gem-routing-fixture");
        emfBean.setDataSource(scoped);
        emfBean.setPackagesToScan("com.myrtletrip");
        emfBean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        // No tenant selected during shared persistence-unit bootstrap. Explicit
        // dialect, no JDBC metadata lookup/schema DDL or default connection.
        // Each fixture database was independently migrated and Flyway-validated.
        // No shared cross-tenant cache; every work unit owns a new transaction/EM.
        emfBean.setJpaPropertyMap(Map.of(
                "hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect",
                "hibernate.boot.allow_jdbc_metadata_access", false,
                "hibernate.hbm2ddl.auto", "none",
                "hibernate.cache.use_second_level_cache", false,
                "hibernate.cache.use_query_cache", false));
        try {
            emfBean.afterPropertiesSet();
            var emf = emfBean.getObject();
            var txManager = new JpaTransactionManager(emf);
            txManager.setDataSource(scoped);
            txManager.setJpaDialect(new HibernateJpaDialect());
            txManager.afterPropertiesSet();
            var tx = new TransactionTemplate(txManager);

            var sharedEm = SharedEntityManagerCreator.createSharedEntityManager(emf);
            var factory = new JpaRepositoryFactory(sharedEm);
            var players = factory.getRepository(PlayerRepository.class);
            var trips = factory.getRepository(TripRepository.class);
            var jdbc = new JdbcTemplate(scoped);
            // The transaction manager itself must fail closed, not merely the
            // direct datasource test above. No transaction may start unscoped.
            try {
                tx.execute(status -> trips.findById(1L));
                throw new AssertionError("Unscoped JPA transaction succeeded.");
            } catch (RuntimeException ex) {
                if (!hasSqlState(ex, "28000")) throw ex;
            }

            // Real Spring JPA/JDBC work through the same explicit request
            // selection seam that the servlet filter will use.
            require("Alpha Golfer|Alpha Event".equals(requestScope.inRequest(commA, List.of(groupA.toString()),
                    () -> tx.execute(status -> read(players, trips, jdbc)))), "JPA Alpha request read differs.");
            require("Bravo Golfer|Bravo Event".equals(requestScope.inRequest(commB, List.of(groupB.toString()),
                    () -> tx.execute(status -> read(players, trips, jdbc)))), "JPA Bravo request read differs.");
            try {
                requestScope.inRequest(admin, List.of(), () -> {
                    throw new AssertionError("Request without explicit group reached a transaction.");
                });
                throw new AssertionError("Expected missing group denial.");
            } catch (GroupRequestScope.InvalidSelection expected) { /* expected */ }
            try {
                requestScope.inRequest(null, List.of(groupA.toString()), () -> {
                    throw new AssertionError("Anonymous request reached a transaction.");
                });
                throw new AssertionError("Expected anonymous denial.");
            } catch (GroupRequestScope.Unauthenticated expected) { /* expected */ }
            try {
                requestScope.inRequest(new GroupDatabaseRouter.Identity(admin.issuer(), admin.subject()),
                        List.of(groupA.toString()), () -> {
                    throw new AssertionError("Admin without proven MFA reached a transaction.");
                });
                throw new AssertionError("Expected MFA denial.");
            } catch (GroupDatabaseRouter.AccessDenied expected) { /* expected */ }
            noScope(scoped);
            System.out.println("Verified request selection over real Spring JPA: explicit group and verified login required before transaction.");
            // Same thread and same persistence unit must not reuse another group's entity ID.
            require("Alpha Golfer|Alpha Event".equals(scoped.inGroup(admin, groupA,
                    () -> tx.execute(status -> read(players, trips, jdbc)))), "JPA group switch leaked an entity.");
            try {
                requestScope.inRequest(commA, List.of(groupB.toString()), () -> {
                    throw new AssertionError("Unauthorized group request reached transaction boundary.");
                });
                throw new AssertionError("Expected Commissioner access denial.");
            } catch (GroupDatabaseRouter.AccessDenied expected) { /* expected */ }
            noScope(scoped);

            // Real managed entity update, visible through JDBC in the SAME transaction.
            try {
                scoped.inGroup(commA, groupA, () -> tx.execute(status -> {
                    var trip = trips.findById(1L).orElseThrow();
                    trip.setName("Alpha JPA Updated");
                    trips.saveAndFlush(trip);
                    require("Alpha JPA Updated".equals(jdbc.queryForObject(
                            "SELECT name FROM public.trip WHERE id=1", String.class)),
                            "JPA/JDBC did not share the selected transaction.");
                    return null;
                }));
                require("Alpha Golfer|Alpha JPA Updated".equals(scoped.inGroup(admin, groupA,
                        () -> tx.execute(status -> read(players, trips, jdbc)))), "JPA update did not commit.");
                require("Bravo Golfer|Bravo Event".equals(scoped.inGroup(admin, groupB,
                        () -> tx.execute(status -> read(players, trips, jdbc)))), "JPA update leaked to Bravo.");
            } finally {
                scoped.inGroup(admin, groupA, () -> tx.execute(status -> {
                    jdbc.update("UPDATE public.trip SET name='Alpha Event' WHERE id=1");
                    return null;
                }));
            }

            // Both JDBC and JPA writes must roll back after an exception.
            try {
                scoped.inGroup(admin, groupA, () -> tx.execute(status -> {
                    var trip = trips.findById(1L).orElseThrow();
                    trip.setName("Rollback JPA");
                    trips.saveAndFlush(trip);
                    jdbc.update("UPDATE public.player SET display_name='Rollback JDBC' WHERE id=1");
                    throw new RollbackProbe();
                }));
                throw new AssertionError("Expected rollback probe.");
            } catch (RollbackProbe expected) { /* transaction rolled back */ }
            require("Alpha Golfer|Alpha Event".equals(scoped.inGroup(commA, groupA,
                    () -> tx.execute(status -> read(players, trips, jdbc)))), "JPA/JDBC rollback failed.");
            noScope(scoped);

            // A running Spring transaction cannot select another group.
            scoped.inGroup(admin, groupA, () -> tx.execute(status -> {
                try {
                    scoped.inGroup(admin, groupB, () -> {
                        throw new AssertionError("Nested group scope reached work.");
                    });
                    throw new AssertionError("Expected nested group scope rejection.");
                } catch (IllegalStateException expected) {
                    require("Nested group scopes are not supported.".equals(expected.getMessage()),
                            "Unexpected nested group scope failure.");
                } catch (SQLException ex) {
                    throw new IllegalStateException(ex);
                }
                return null;
            }));
            noScope(scoped);

            // Two simultaneous transactions against overlapping primary keys.
            var barrier = new CyclicBarrier(2);
            try (var executor = Executors.newFixedThreadPool(2)) {
                var first = executor.submit(() -> scoped.inGroup(commA, groupA,
                        () -> tx.execute(status -> concurrentRead(barrier, players, trips, jdbc))));
                var second = executor.submit(() -> scoped.inGroup(commB, groupB,
                        () -> tx.execute(status -> concurrentRead(barrier, players, trips, jdbc))));
                require("Alpha Golfer|Alpha Event".equals(first.get(20, TimeUnit.SECONDS)),
                        "Concurrent Alpha scope differs.");
                require("Bravo Golfer|Bravo Event".equals(second.get(20, TimeUnit.SECONDS)),
                        "Concurrent Bravo scope differs.");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Concurrent routing verification interrupted.", ex);
            } catch (Exception ex) {
                throw new IllegalStateException("Concurrent routing verification failed.", ex);
            }
            noScope(scoped);
            System.out.println("Verified Spring JPA repositories and JDBC: same transaction, commit, rollback,");
            System.out.println("sequential and concurrent group isolation, denied nested/unscoped access, no default datasource.");
        } finally {
            emfBean.destroy();
        }
    }

    private static String concurrentRead(CyclicBarrier barrier, PlayerRepository players,
                                         TripRepository trips, JdbcTemplate jdbc) {
        String first = read(players, trips, jdbc);
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        require(first.equals(read(players, trips, jdbc)), "Concurrent group changed during transaction.");
        return first;
    }

    private static String read(PlayerRepository players, TripRepository trips, JdbcTemplate jdbc) {
        String player = players.findById(1L).orElseThrow().getDisplayName();
        String trip = trips.findById(1L).orElseThrow().getName();
        require(trip.equals(jdbc.queryForObject("SELECT name FROM public.trip WHERE id=1", String.class)),
                "JPA and JDBC selected different groups.");
        return player + "|" + trip;
    }

    private static void noScope(ScopedGroupDataSource scoped) throws SQLException {
        try (Connection ignored = scoped.getConnection()) {
            throw new AssertionError("Unscoped datasource opened a connection.");
        } catch (SQLException expected) {
            if (!"28000".equals(expected.getSQLState())) throw expected;
        }
    }

    private static boolean hasSqlState(Throwable failure, String state) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && state.equals(sql.getSQLState())) return true;
            if (cause.getCause() == cause) break;
        }
        return false;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class RollbackProbe extends RuntimeException {}
}

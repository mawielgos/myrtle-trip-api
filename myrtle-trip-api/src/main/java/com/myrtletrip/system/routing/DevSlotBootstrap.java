package com.myrtletrip.system.routing;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import java.sql.DriverManager;

/** Standalone owner-only setup of a NEW blank DEV slot. Never starts Spring. */
public final class DevSlotBootstrap {
    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !"--new-dev-slot".equals(args[0]) || !args[1].matches("[1-8]"))
            throw new IllegalArgumentException("Explicit new DEV slot required.");
        var slot = new DevGroupSlot(Integer.parseInt(args[1]));
        String password = System.getenv("GEM_SLOT_BOOTSTRAP_PASSWORD");
        if (password == null || password.isBlank()) throw new IllegalArgumentException("Slot owner password required.");
        String url = "jdbc:postgresql://127.0.0.1:5432/" + slot.database();
        try (var c = DriverManager.getConnection(url,slot.owner(),password);
             var q = c.createStatement();
             var r = q.executeQuery("""
                     SELECT current_database(), current_user,
                       (SELECT datdba FROM pg_database WHERE datname=current_database())=r.oid,
                       NOT (r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR r.rolreplication OR r.rolbypassrls),
                       NOT EXISTS (SELECT 1 FROM pg_class t JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname='public'),
                       NOT EXISTS (SELECT 1 FROM pg_auth_members WHERE member=r.oid),
                       shobj_description(r.oid,'pg_authid')='GEM local secure DEV slot owner'
                     FROM pg_roles r WHERE r.rolname=current_user
                     """)) {
            if (!r.next() || !slot.database().equals(r.getString(1)) || !slot.owner().equals(r.getString(2))
                    || !r.getBoolean(3) || !r.getBoolean(4) || !r.getBoolean(5) || !r.getBoolean(6) || !r.getBoolean(7))
                throw new IllegalStateException("Slot must be a new empty database with its dedicated owner.");
        }
        Flyway flyway = Flyway.configure().dataSource(url,slot.owner(),password)
                .locations("classpath:db/migration").cleanDisabled(true).baselineOnMigrate(false).load();
        flyway.migrate();
        flyway.validate();
        if (!MigrationVersion.fromVersion("011").equals(flyway.info().current().getVersion()))
            throw new IllegalStateException("Expected group schema V011.");
        try (var c = DriverManager.getConnection(url,slot.owner(),password)) {
            c.setAutoCommit(false);
            GroupDatabaseIdentity.provision(c,slot.database(),slot.id());
            c.commit();
        }
        System.out.println("New DEV slot V011 initialized: " + slot.database());
    }
}

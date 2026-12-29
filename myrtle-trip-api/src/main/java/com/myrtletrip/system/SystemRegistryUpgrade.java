package com.myrtletrip.system;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import java.sql.*;
import java.util.List;

/** Explicit upgrade of an EXISTING local registry; never seeds or touches group rows. */
public final class SystemRegistryUpgrade {
    private SystemRegistryUpgrade() {}
    public static void main(String[] args) throws SQLException {
        if (args.length!=1 || !"--upgrade-dev".equals(args[0]))
            throw new IllegalArgumentException("Explicit --upgrade-dev required.");
        var target=SystemRegistryBootstrap.localDevTarget(System.getenv());
        List<String> before;
        try (var c=DriverManager.getConnection(target.url(),target.username(),target.password());
             var s=c.createStatement();
             var r=s.executeQuery("""
                     SELECT current_database(),current_user,
                         to_regclass('public.trip') IS NULL AND to_regclass('public.player') IS NULL
                         AND to_regclass('public.flyway_schema_history') IS NULL,
                         (SELECT version FROM public.flyway_system_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1),
                         EXISTS(SELECT 1 FROM public.gem_group WHERE group_id='ee3846bb-5b7f-4988-bc87-bb071b728424'::uuid
                                AND slug='myrtle-beach' AND expected_database_name='myrtle_trip' AND connection_ref='myrtle-beach-dev'),
                         EXISTS(SELECT 1 FROM public.gem_admin_user WHERE active AND system_admin)
                     """)) {
            if (!r.next() || !"gem_system_dev".equals(r.getString(1)) || !"myrtle_app".equals(r.getString(2))
                || !r.getBoolean(3) || !List.of("001","002").contains(r.getString(4)) || !r.getBoolean(5) || !r.getBoolean(6))
                throw new IllegalStateException("Refusing upgrade: existing DEV registry identity or version differs.");
            before=fingerprints(c);
        }
        Flyway flyway=Flyway.configure().dataSource(target.url(),target.username(),target.password())
                .locations("classpath:db/system-migration").defaultSchema("public").schemas("public")
                .table("flyway_system_schema_history").baselineOnMigrate(false).cleanDisabled(true)
                .target("002").validateOnMigrate(true).outOfOrder(false).load();
        flyway.migrate();
        flyway.validate();
        if (!MigrationVersion.fromVersion("002").equals(flyway.info().current().getVersion()))
            throw new IllegalStateException("Registry version did not reach V002.");
        try (var c=DriverManager.getConnection(target.url(),target.username(),target.password())) {
            if (!before.equals(fingerprints(c)))
                throw new IllegalStateException("Existing registry rows changed during upgrade. Stop and review backup.");
        }
        System.out.println("SYSTEM DEV V002 READY: existing groups, accounts and assignments unchanged.");
    }
    private static List<String> fingerprints(Connection c) throws SQLException {
        var result=new java.util.ArrayList<String>();
        for (String table:List.of("gem_group","gem_admin_user","gem_group_commissioner")) {
            try (var s=c.createStatement();var r=s.executeQuery("SELECT count(*)::text||':'||md5(coalesce(string_agg(j,',' ORDER BY j),'')) FROM (SELECT row_to_json(t)::text j FROM public."+table+" t) snapshot_rows")) {
                r.next();result.add(r.getString(1));
            }
        }
        return result;
    }
}

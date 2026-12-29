package com.myrtletrip.system.security;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Registry capabilities for the current verified identity only. The result is
 * not a group routing scope. Never cache these rights in a browser or session.
 */
final class RegistryAuthorization {
    record GroupOption(UUID groupId, String slug, String displayName, boolean commissioner) {}
    record Account(boolean systemAdmin, List<GroupOption> groups) {
        Account { groups = List.copyOf(groups); }
    }
    record Permissions(boolean systemAdministrator, List<GroupOption> authorizedGroups) {
        Permissions { authorizedGroups = List.copyOf(authorizedGroups); }
    }

    @FunctionalInterface
    interface Lookup {
        Optional<Account> find(String issuer, String subject) throws SQLException;
    }

    static final class Denied extends RuntimeException {
        Denied() { super("GEM access denied."); }
    }
    static final class Unavailable extends RuntimeException {
        Unavailable() { super("GEM authorization unavailable."); }
    }

    private final Lookup lookup;
    private final DevMfaPolicy mfaPolicy;

    RegistryAuthorization(Lookup lookup) { this(lookup, DevMfaPolicy.required()); }

    RegistryAuthorization(Lookup lookup, DevMfaPolicy mfaPolicy) {
        this.lookup = java.util.Objects.requireNonNull(lookup);
        this.mfaPolicy = java.util.Objects.requireNonNull(mfaPolicy);
    }

    Permissions resolve(CognitoIdentity identity, CognitoMfa.Evidence evidence) {
        if (identity == null) throw new Denied();
        final Account account;
        try {
            account = lookup.find(identity.issuer(), identity.subject()).orElseThrow(Denied::new);
        } catch (SQLException failure) {
            // Never send SQL exception messages, credentials, or registry internals.
            throw new Unavailable();
        }
        // Even dual-role users must meet the System Administrator requirement.
        // Do not silently downgrade a System Administrator to Commissioner.
        if (account.systemAdmin() && !mfaPolicy.permits(evidence == CognitoMfa.Evidence.VERIFIED)) throw new Denied();
        if (!account.systemAdmin() && account.groups().isEmpty()) throw new Denied();
        return new Permissions(account.systemAdmin(), account.groups());
    }
}

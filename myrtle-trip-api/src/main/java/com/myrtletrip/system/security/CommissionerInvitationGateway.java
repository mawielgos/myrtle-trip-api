package com.myrtletrip.system.security;

/** Provider boundary. Never accepts a client-supplied pool, issuer, subject or password. */
interface CommissionerInvitationGateway extends AutoCloseable {
    boolean enabled();
    String issuer();

    /** Create a NEW identity without sending any credentials yet. Return its immutable subject. */
    String create(String email);

    /** Send/reset the initial temporary password for this exact existing provider identity. */
    void send(String subject, String email);

    @Override default void close() {}

    static CommissionerInvitationGateway disabled() {
        return new CommissionerInvitationGateway() {
            public boolean enabled() { return false; }
            public String issuer() { throw unavailable(); }
            public String create(String email) { throw unavailable(); }
            public void send(String subject, String email) { throw unavailable(); }
        };
    }

    private static SystemAdministrationService.Failure unavailable() {
        return new SystemAdministrationService.Failure(409, "DEV invitations are not configured.");
    }
}

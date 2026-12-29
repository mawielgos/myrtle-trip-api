package com.myrtletrip.system.security;

import javax.sql.DataSource;
import com.myrtletrip.system.routing.DevGroupSlot;
import java.util.function.Predicate;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * Only the dedicated registry writer, never JPA or a scoped group datasource.
 * Each operation is transactional. The control-plane lock serializes role checks
 * and mutations, so a revoked administrator cannot begin a later write.
 */
final class SystemAdministrationService {
    record Caller(CognitoIdentity identity, boolean mfaVerified) {}
    record Group(UUID groupId, String slug, String displayName, String status, boolean databaseReady, String updatedAt) {}
    enum InvitationStatus { NOT_APPLICABLE, AWAITING_FIRST_SIGN_IN, ACCEPTED }
    record User(UUID userId, String displayName, String email, boolean active, boolean systemAdmin,
                List<UUID> groupIds, String updatedAt, InvitationStatus invitationStatus) {}
    record AccessRequest(UUID requestId, String displayName, String verifiedEmail, String status, String requestedAt) {}
    record Audit(String actor, String action, String summary, String occurredAt) {}
    record Overview(UUID currentUserId, List<Group> groups, List<User> users,
                    List<AccessRequest> requests, List<Audit> recentActivity, int availableDatabases, boolean invitationsEnabled) {
        Overview(UUID currentUserId, List<Group> groups, List<User> users, List<AccessRequest> requests, List<Audit> recentActivity) {
            this(currentUserId, groups, users, requests, recentActivity, 0, false);
        }
        Overview(UUID currentUserId, List<Group> groups, List<User> users, List<AccessRequest> requests,
                 List<Audit> recentActivity, int availableDatabases) {
            this(currentUserId, groups, users, requests, recentActivity, availableDatabases, false);
        }
    }
    record InviteCommissioner(String displayName, String email, List<UUID> groupIds) {}
    record CreateGroup(String slug, String displayName) {}
    record EditGroup(String displayName, String updatedAt) {}
    record GroupStatus(String status, String updatedAt) {}
    record EditUser(String displayName, Boolean active, Boolean systemAdmin, List<UUID> groupIds, String updatedAt) {}
    record ApproveRequest(String displayName, Boolean systemAdmin, List<UUID> groupIds) {}
    record RequestAccess(String displayName) {}
    record Result(String message) {}

    interface DatabaseMapping {
        boolean ready(UUID id, String connectionRef, String expectedDatabase);
    }

    static final class Failure extends RuntimeException {
        final int status;
        Failure(int status, String message) { super(message); this.status = status; }
    }

    private final DataSource registry;
    private final DatabaseMapping mapping;
    private final DevMfaPolicy mfaPolicy;
    private final List<DevGroupSlot> slots;
    private final Predicate<DevGroupSlot> empty;
    private final CommissionerInvitationGateway invitations;

    SystemAdministrationService(DataSource registry, DatabaseMapping mapping) {
        this(registry, mapping, DevMfaPolicy.required());
    }

    SystemAdministrationService(DataSource registry, DatabaseMapping mapping, DevMfaPolicy mfaPolicy) {
        this(registry,mapping,mfaPolicy,List.of(),slot -> false);
    }

    SystemAdministrationService(DataSource registry, DatabaseMapping mapping, DevMfaPolicy mfaPolicy,
                                List<DevGroupSlot> slots, Predicate<DevGroupSlot> empty) {
        this(registry,mapping,mfaPolicy,slots,empty,CommissionerInvitationGateway.disabled());
    }

    SystemAdministrationService(DataSource registry, DatabaseMapping mapping, DevMfaPolicy mfaPolicy,
                                List<DevGroupSlot> slots, Predicate<DevGroupSlot> empty,
                                CommissionerInvitationGateway invitations) {
        this.invitations = Objects.requireNonNull(invitations);
        this.slots = List.copyOf(slots);
        this.empty = Objects.requireNonNull(empty);
        this.registry = Objects.requireNonNull(registry);
        this.mapping = Objects.requireNonNull(mapping);
        this.mfaPolicy = Objects.requireNonNull(mfaPolicy);
    }

    Overview overview(Caller caller) {
        return transaction(c -> {
            UUID actor = requireAdmin(c, caller);
            List<Group> groups = query(c, """
                    SELECT group_id,slug,display_name,status,connection_ref,expected_database_name,updated_at
                    FROM public.gem_group ORDER BY display_name,slug
                    """, r -> new Group(id(r,1), r.getString(2), r.getString(3), r.getString(4),
                    mapping.ready(id(r,1),r.getString(5),r.getString(6)),stamp(r,7)));
            Map<UUID,List<UUID>> assignments = new HashMap<>();
            query(c, "SELECT admin_user_id,group_id FROM public.gem_group_commissioner ORDER BY group_id", r -> {
                assignments.computeIfAbsent(id(r,1), key -> new ArrayList<>()).add(id(r,2));
                return true;
            });
            List<User> users = query(c, """
                    SELECT u.admin_user_id,u.display_name,u.email,u.active,u.system_admin,u.updated_at,
                    """ + INVITATION_STATUS_SQL + """
                    FROM public.gem_admin_user u ORDER BY u.display_name,u.admin_user_id
                    """, r -> new User(id(r,1),r.getString(2),r.getString(3),r.getBoolean(4),r.getBoolean(5),
                    List.copyOf(assignments.getOrDefault(id(r,1),List.of())),stamp(r,6),
                    InvitationStatus.valueOf(r.getString(7))));
            List<AccessRequest> requests = query(c, """
                    SELECT request_id,display_name,verified_email,status,requested_at
                    FROM public.gem_admin_access_request WHERE status<>'APPROVED' ORDER BY requested_at DESC
                    """, r -> new AccessRequest(id(r,1),r.getString(2),r.getString(3),r.getString(4),stamp(r,5)));
            List<Audit> audit = query(c, """
                    SELECT u.display_name,a.action,a.summary,a.occurred_at
                    FROM public.gem_system_audit a JOIN public.gem_admin_user u ON u.admin_user_id=a.actor_id
                    ORDER BY a.occurred_at DESC,a.audit_id DESC LIMIT 50
                    """, r -> new Audit(r.getString(1),r.getString(2),r.getString(3),stamp(r,4)));
            return new Overview(actor,groups,users,requests,audit,available(c).size(),invitations.enabled());
        });
    }

    Result inviteCommissioner(Caller caller, InviteCommissioner input) {
        UUID user = transaction(c -> {
            UUID actor = requireAdmin(c, caller);
            requireInvitations();
            if (input == null) throw bad("Commissioner details are required.");
            String displayName = name(input.displayName());
            String email = invitationEmail(input.email());
            Set<UUID> groups = validateGroups(c,input.groupIds());
            if (groups.isEmpty()) throw bad("Select at least one Commissioner assignment.");
            if (scalar(c,"SELECT count(*) FROM public.gem_admin_user WHERE lower(email)=?",email) != 0)
                throw conflict("An administrator with this email already exists. Edit the existing account.");
            // Prevent invitations from bypassing a pending/rejected access decision.
            if (scalar(c,"SELECT count(*) FROM public.gem_admin_access_request WHERE lower(verified_email)=? AND status<>'APPROVED'",email) != 0)
                throw conflict("An access request exists for this email. Review it first.");
            // Create a fresh provider identity WITHOUT sending an invitation. If
            // the registry transaction fails, it remains unassigned and inaccessible.
            String issuer = invitations.issuer();
            String subject = invitations.create(email);
            UUID id = UUID.randomUUID();
            execute(c,"""
                    INSERT INTO public.gem_admin_user(admin_user_id,identity_issuer,identity_subject,display_name,email,system_admin)
                    VALUES (?,?,?,?,?,false)
                    """,id,issuer,subject,displayName,email);
            replaceAssignments(c,actor,id,displayName,groups);
            audit(c,actor,"COMMISSIONER_INVITED",id,displayName+": account created with "+groups.size()+" Commissioner assignment(s)");
            return id;
        });
        // Provider delivery is deliberately AFTER the committed role assignment.
        // A later failure cannot recreate or duplicate the identity. Resend from
        // the existing record; never automatically bind a pre-existing provider account.
        try {
            resendInvitation(caller,user);
            return new Result("Commissioner created. Cognito accepted the invitation email request.");
        } catch (Failure failure) {
            if (failure.status == 401 || failure.status == 403) throw failure;
            return new Result("Commissioner created, but invitation delivery was not confirmed. Review the account and use Resend initial invitation.");
        }
    }

    Result resendInvitation(Caller caller, UUID user) {
        return transaction(c -> {
            UUID actor = requireAdmin(c,caller);
            requireInvitations();
            if (actor.equals(user)) throw conflict("You cannot resend your own initial invitation.");
            var account = one(query(c,"""
                    SELECT identity_issuer,identity_subject,email,display_name,active,system_admin,
                    """ + INVITATION_STATUS_SQL + """
                    FROM public.gem_admin_user u WHERE admin_user_id=?
                    """,r -> new InvitationAccount(r.getString(1),r.getString(2),r.getString(3),
                    r.getString(4),r.getBoolean(5),r.getBoolean(6),InvitationStatus.valueOf(r.getString(7))),user),"Administrator not found.");
            if (!account.active() || account.admin() || account.email()==null ||
                    !invitations.issuer().equals(account.issuer()) ||
                    scalar(c,"SELECT count(*) FROM public.gem_group_commissioner WHERE admin_user_id=?",user)==0)
                throw conflict("Only an active Commissioner with a group assignment can receive an initial invitation.");
            if (account.invitationStatus() != InvitationStatus.AWAITING_FIRST_SIGN_IN)
                throw conflict("Only a GEM invitation awaiting first sign-in can be resent.");
            invitations.send(account.subject(),account.email());
            audit(c,actor,"INVITATION_REQUESTED",user,account.name()+": Cognito accepted initial invitation email request");
            return new Result("Cognito accepted the invitation email request.");
        });
    }

    // Durable invitation lifecycle is separate from account activity and assignments.
    // Derive from the complete append-only audit, never just the latest 50 entries.
    private static final String INVITATION_STATUS_SQL = """
            CASE WHEN EXISTS (SELECT 1 FROM public.gem_system_audit a
                 WHERE a.target_id=u.admin_user_id AND a.action='INVITATION_ACCEPTED') THEN 'ACCEPTED'
                 WHEN EXISTS (SELECT 1 FROM public.gem_system_audit a
                 WHERE a.target_id=u.admin_user_id AND a.action='COMMISSIONER_INVITED') THEN 'AWAITING_FIRST_SIGN_IN'
                 ELSE 'NOT_APPLICABLE' END
            """;

    private record InvitationAccount(String issuer,String subject,String email,String name,boolean active,boolean admin,
                                     InvitationStatus invitationStatus) {}

    /**
     * Called only after successful authenticated permissions resolution. The
     * immutable token identity, rather than email or client input, identifies
     * the invited account. Use the same transaction lock as resend, and never
     * update roles, activity, assignments or the account's optimistic version.
     */
    void recordInvitationAcceptance(CognitoIdentity identity) {
        if (identity == null) return;
        transaction(c -> {
            var pending = query(c, """
                    SELECT u.admin_user_id,u.display_name FROM public.gem_admin_user u
                    WHERE u.identity_issuer=? AND u.identity_subject=? AND u.active
                      AND (""" + INVITATION_STATUS_SQL + """
                    )='AWAITING_FIRST_SIGN_IN'
                    """,r -> new AcceptedIdentity(id(r,1),r.getString(2)),identity.issuer(),identity.subject());
            for (var account : pending)
                audit(c,account.id(),"INVITATION_ACCEPTED",account.id(),account.name()+": first authenticated GEM access recorded");
            return null;
        });
    }

    private record AcceptedIdentity(UUID id,String name) {}

    private void requireInvitations() {
        if (!invitations.enabled()) throw conflict("DEV invitations are not configured.");
    }

    static String invitationEmail(String input) {
        String email = input == null ? "" : input.strip().toLowerCase(Locale.ROOT);
        // Match the supported DEV email-as-username pool; prohibit control
        // characters, whitespace, Unicode confusables and implausible addresses.
        if (email.length()>128 || !email.matches("[a-z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+")
                || email.indexOf('@')>64 || email.startsWith(".") || email.contains("..") || email.contains(".@"))
            throw bad("Enter a valid email address of at most 128 characters.");
        return email;
    }

    Result createGroup(Caller caller, CreateGroup input) {
        return transaction(c -> {
            UUID actor = requireAdmin(c, caller);
            String name = name(input == null ? null : input.displayName());
            String slug = input.slug() == null ? "" : input.slug().strip();
            if (slug.length()>63 || !slug.matches("[a-z0-9]+(-[a-z0-9]+)*"))
                throw bad("Use a lowercase group slug with letters, numbers and hyphens.");
            var available = available(c);
            if (available.isEmpty()) throw conflict("No unused DEV database is configured. Prepare another database slot.");
            DevGroupSlot slot = available.getFirst();
            // The fixed slot identity and mapping are exclusively server-selected.
            execute(c, """
                    INSERT INTO public.gem_group(group_id,slug,display_name,connection_ref,expected_database_name)
                    VALUES (?,?,?,?,?)
                    """,slot.id(),slug,name,slot.ref(),slot.database());
            audit(c,actor,"GROUP_CREATED",slot.id(),"Created "+name+" with verified DEV database (Provisioning)");
            return new Result("Group created with its own database. Activate it when ready.");
        });
    }

    private List<DevGroupSlot> available(Connection c) throws SQLException {
        if (slots.isEmpty()) return List.of();
        // The existing control-plane advisory lock serializes allocation and updates.
        // ANY matching identity/reference/database disqualifies a slot.
        var used = query(c,"SELECT group_id,connection_ref,expected_database_name FROM public.gem_group",
                r -> new Object[]{id(r,1),r.getString(2),r.getString(3)});
        return slots.stream().filter(slot -> used.stream().noneMatch(row ->
                slot.id().equals(row[0]) || slot.ref().equals(row[1]) || slot.database().equals(row[2])))
                .filter(slot -> mapping.ready(slot.id(),slot.ref(),slot.database()) && empty.test(slot)).toList();
    }

    Result editGroup(Caller caller, UUID group, EditGroup input) {
        return transaction(c -> {
            UUID actor = requireAdmin(c, caller);
            GroupRow old = group(c,group);
            if (input == null) throw bad("Group details are required.");
            sameVersion(old.updatedAt(),input.updatedAt());
            String next = name(input.displayName());
            execute(c,"UPDATE public.gem_group SET display_name=?,updated_at=clock_timestamp() WHERE group_id=?",next,group);
            audit(c,actor,"GROUP_RENAMED",group,old.name()+" → "+next);
            return new Result("Group saved.");
        });
    }

    Result changeGroupStatus(Caller caller, UUID group, GroupStatus input) {
        return transaction(c -> {
            UUID actor = requireAdmin(c, caller);
            GroupRow old = group(c,group);
            if (input == null) throw bad("Group status is required.");
            sameVersion(old.updatedAt(),input.updatedAt());
            String next = input.status();
            if ("ACTIVE".equals(next)) {
                if (!Set.of("PROVISIONING","SUSPENDED").contains(old.status()))
                    throw conflict("Only a provisioning or suspended group can be activated.");
                if (!mapping.ready(group,old.ref(),old.database()))
                    throw conflict("Provision and verify the group database before activating it.");
            } else if (!"SUSPENDED".equals(next) || !"ACTIVE".equals(old.status())) {
                throw conflict("Only an active group can be suspended.");
            }
            execute(c,"UPDATE public.gem_group SET status=?,updated_at=clock_timestamp() WHERE group_id=?",next,group);
            audit(c,actor,"GROUP_STATUS",group,old.name()+": "+old.status()+" → "+next);
            return new Result("Group status updated.");
        });
    }

    Result editUser(Caller caller, UUID user, EditUser input) {
        return transaction(c -> {
            UUID actor = requireAdmin(c, caller);
            UserRow old = user(c,user);
            if (input == null || input.active()==null || input.systemAdmin()==null)
                throw bad("Account status and role are required.");
            sameVersion(old.updatedAt(),input.updatedAt());
            String nextName = name(input.displayName());
            boolean active=input.active(), admin=input.systemAdmin();
            if (actor.equals(user) && (!active || !admin))
                throw conflict("You cannot deactivate or remove your own System Administrator role.");
            if (old.active() && old.admin() && (!active || !admin) &&
                    scalar(c,"SELECT count(*) FROM public.gem_admin_user WHERE active AND system_admin") <= 1)
                throw conflict("At least one active System Administrator is required.");
            Set<UUID> groups = validateGroups(c,input.groupIds());
            execute(c, """
                    UPDATE public.gem_admin_user SET display_name=?,active=?,system_admin=?,updated_at=clock_timestamp()
                    WHERE admin_user_id=?
                    """,nextName,active,admin,user);
            replaceAssignments(c,actor,user,nextName,groups);
            audit(c,actor,"ACCOUNT_UPDATED",user,nextName+": "+(active?"active":"inactive")+
                    ", System Administrator="+admin+", "+groups.size()+" Commissioner assignment(s)");
            return new Result("Administrator saved.");
        });
    }

    // Invitation-only Cognito creates accounts. A real signed-in identity may ask
    // for access, but cannot choose roles, groups or a different identity.
    Result requestAccess(Caller caller, RequestAccess input) {
        return transaction(c -> {
            requireIdentity(caller);
            CognitoIdentity identity = caller.identity();
            String email = identity.verifiedEmail();
            if (email == null || email.isBlank() || email.length()>320)
                throw bad("A verified Cognito email is required. Contact your System Administrator.");
            String displayName = name(input == null ? null : input.displayName());
            if (scalar(c,"SELECT count(*) FROM public.gem_admin_user WHERE identity_issuer=? AND identity_subject=?",
                    identity.issuer(),identity.subject()) != 0)
                return new Result("An account already exists. Contact your System Administrator for group access.");
            execute(c, """
                    INSERT INTO public.gem_admin_access_request(request_id,identity_issuer,identity_subject,verified_email,display_name)
                    VALUES (?,?,?,?,?) ON CONFLICT(identity_issuer,identity_subject) DO NOTHING
                    """,UUID.randomUUID(),identity.issuer(),identity.subject(),email,displayName);
            return new Result("Access request recorded. Contact your System Administrator for approval.");
        });
    }

    Result approve(Caller caller, UUID request, ApproveRequest input) {
        return transaction(c -> {
            UUID actor = requireAdmin(c, caller);
            RequestRow row = request(c,request);
            if ("APPROVED".equals(row.status())) throw conflict("This request has already been approved.");
            if (input == null || input.systemAdmin()==null) throw bad("Role is required.");
            String displayName = name(input.displayName());
            Set<UUID> groups = validateGroups(c,input.groupIds());
            if (!input.systemAdmin() && groups.isEmpty())
                throw bad("Assign at least one group or grant the System Administrator role.");
            UUID user = UUID.randomUUID();
            execute(c, """
                    INSERT INTO public.gem_admin_user(admin_user_id,identity_issuer,identity_subject,display_name,email,system_admin)
                    VALUES (?,?,?,?,?,?)
                    """,user,row.issuer(),row.subject(),displayName,row.email(),input.systemAdmin());
            replaceAssignments(c,actor,user,displayName,groups);
            decide(c,actor,request,"APPROVED");
            audit(c,actor,"ACCOUNT_APPROVED",user,displayName+": System Administrator="+input.systemAdmin()+
                    ", "+groups.size()+" Commissioner assignment(s)");
            return new Result("Account approved. Access follows the assigned roles and active groups.");
        });
    }

    Result reject(Caller caller, UUID request) {
        return transaction(c -> {
            UUID actor = requireAdmin(c, caller);
            RequestRow row = request(c,request);
            if (!"PENDING".equals(row.status())) throw conflict("Only a pending request can be rejected.");
            decide(c,actor,request,"REJECTED");
            audit(c,actor,"REQUEST_REJECTED",request,"Rejected access request from "+row.name());
            return new Result("Access request rejected.");
        });
    }

    private void decide(Connection c, UUID actor, UUID request, String status) throws SQLException {
        execute(c,"UPDATE public.gem_admin_access_request SET status=?,decided_by=?,decided_at=clock_timestamp() WHERE request_id=?",
                status,actor,request);
    }

    private Set<UUID> validateGroups(Connection c,List<UUID> ids) throws SQLException {
        if (ids==null || ids.size()>500 || ids.stream().anyMatch(Objects::isNull))
            throw bad("A valid list of selected groups is required.");
        Set<UUID> groups = new LinkedHashSet<>(ids);
        if (groups.size()!=ids.size()) throw bad("Duplicate group selection.");
        Set<UUID> existing = new HashSet<>(query(c,"SELECT group_id FROM public.gem_group",r -> id(r,1)));
        if (!existing.containsAll(groups)) throw bad("One or more selected groups no longer exist.");
        return groups;
    }

    private void replaceAssignments(Connection c,UUID actor,UUID user,String userName,Set<UUID> desired) throws SQLException {
        Set<UUID> current = new HashSet<>(query(c,"SELECT group_id FROM public.gem_group_commissioner WHERE admin_user_id=?",
                r -> id(r,1),user));
        for (UUID group : current) if (!desired.contains(group)) {
            execute(c,"DELETE FROM public.gem_group_commissioner WHERE group_id=? AND admin_user_id=?",group,user);
            audit(c,actor,"COMMISSIONER_REMOVED",user,userName+": removed Commissioner assignment for "+group(c,group).name());
        }
        for (UUID group : desired) if (!current.contains(group)) {
            execute(c,"INSERT INTO public.gem_group_commissioner(group_id,admin_user_id,assigned_by_admin_user_id) VALUES (?,?,?)",
                    group,user,actor);
            audit(c,actor,"COMMISSIONER_ASSIGNED",user,userName+": assigned Commissioner for "+group(c,group).name());
        }
    }

    private static void requireIdentity(Caller caller) {
        if (caller == null || caller.identity()==null || caller.identity().issuer()==null ||
                caller.identity().subject()==null) throw new Failure(401,"Sign in again.");
    }
    private UUID requireAdmin(Connection c, Caller caller) throws SQLException {
        requireIdentity(caller);
        if (!mfaPolicy.permits(caller.mfaVerified())) throw new Failure(403,"System Administration requires verified MFA.");
        List<UUID> ids = query(c, """
                SELECT admin_user_id FROM public.gem_admin_user
                WHERE identity_issuer=? AND identity_subject=? AND active AND system_admin
                """,r -> id(r,1),caller.identity().issuer(),caller.identity().subject());
        if (ids.size()!=1) throw new Failure(403,"System Administrator access required.");
        return ids.getFirst();
    }

    private record GroupRow(String name,String status,String ref,String database,String updatedAt) {}
    private GroupRow group(Connection c, UUID group) throws SQLException {
        return one(query(c,"SELECT display_name,status,connection_ref,expected_database_name,updated_at FROM public.gem_group WHERE group_id=?",
                r -> new GroupRow(r.getString(1),r.getString(2),r.getString(3),r.getString(4),stamp(r,5)),group),"Group not found.");
    }
    private record UserRow(boolean active,boolean admin,String updatedAt) {}
    private UserRow user(Connection c, UUID user) throws SQLException {
        return one(query(c,"SELECT active,system_admin,updated_at FROM public.gem_admin_user WHERE admin_user_id=?",
                r -> new UserRow(r.getBoolean(1),r.getBoolean(2),stamp(r,3)),user),"Administrator not found.");
    }
    private record RequestRow(String issuer,String subject,String email,String name,String status) {}
    private RequestRow request(Connection c, UUID request) throws SQLException {
        return one(query(c,"SELECT identity_issuer,identity_subject,verified_email,display_name,status FROM public.gem_admin_access_request WHERE request_id=?",
                r -> new RequestRow(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5)),request),"Request not found.");
    }
    private static <T> T one(List<T> rows,String message) {
        if (rows.size()!=1) throw new Failure(404,message);
        return rows.getFirst();
    }
    static String name(String value) {
        String result = value==null?"":value.strip();
        if (result.isEmpty() || result.length()>150 || result.chars().anyMatch(Character::isISOControl))
            throw bad("Enter a name of 1–150 characters without control characters.");
        return result;
    }
    private static void sameVersion(String current,String supplied) {
        if (!current.equals(supplied)) throw conflict("The record has changed. Refresh and try again.");
    }
    private static Failure bad(String message) { return new Failure(400,message); }
    private static Failure conflict(String message) { return new Failure(409,message); }
    private static UUID id(ResultSet row,int column) throws SQLException { return row.getObject(column,UUID.class); }
    private static String stamp(ResultSet row,int column) throws SQLException {
        return row.getObject(column,OffsetDateTime.class).toInstant().toString();
    }

    @FunctionalInterface private interface Work<T> { T run(Connection c) throws SQLException; }
    @FunctionalInterface private interface Row<T> { T map(ResultSet r) throws SQLException; }
    private <T> T transaction(Work<T> work) {
        try (Connection c=registry.getConnection()) {
            c.setAutoCommit(false);
            try {
                // Serialize all control-plane operations; never acquire a group scope.
                // Use blocking with a bounded transaction lock timeout.
                try (Statement s=c.createStatement()) {
                    s.setQueryTimeout(5);
                    s.execute("SET LOCAL lock_timeout='5s'");
                    s.execute("SELECT pg_advisory_xact_lock(713532001)");
                }
                T result=work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException ex) {
                c.rollback();
                throw ex;
            }
        } catch (SQLException ex) {
            if ("23505".equals(ex.getSQLState())) throw conflict("A group slug or identity already exists. Refresh and try again.");
            if ("23503".equals(ex.getSQLState()) || "23514".equals(ex.getSQLState()))
                throw conflict("The requested change conflicts with registry constraints.");
            throw new Failure(503,"System registry unavailable. No change was confirmed.");
        }
    }
    private static PreparedStatement statement(Connection c,String sql,Object... params) throws SQLException {
        PreparedStatement s=c.prepareStatement(sql);
        try {
            s.setQueryTimeout(5);
            for (int i=0;i<params.length;i++) s.setObject(i+1,params[i]);
            return s;
        } catch (SQLException | RuntimeException ex) { s.close(); throw ex; }
    }
    private static <T> List<T> query(Connection c,String sql,Row<T> mapper,Object... params) throws SQLException {
        try (var s=statement(c,sql,params);var r=s.executeQuery()) {
            List<T> rows=new ArrayList<>();
            while(r.next()) rows.add(mapper.map(r));
            return rows;
        }
    }
    private static long scalar(Connection c,String sql,Object... params) throws SQLException {
        return query(c,sql,r->r.getLong(1),params).getFirst();
    }
    private static void execute(Connection c,String sql,Object... params) throws SQLException {
        try (var s=statement(c,sql,params)) { s.executeUpdate(); }
    }
    private static void audit(Connection c,UUID actor,String action,UUID target,String summary) throws SQLException {
        execute(c,"INSERT INTO public.gem_system_audit(audit_id,actor_id,action,target_id,summary) VALUES (?,?,?,?,?)",
                UUID.randomUUID(),actor,action,target,summary);
    }
}

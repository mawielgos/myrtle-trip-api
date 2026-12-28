package com.myrtletrip.system.routing;

import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Synchronous administrative request boundary. A caller selects exactly one
 * group; the identity must already be verified by server-side authentication.
 * No registration in the ordinary GEM application in this milestone.
 */
public final class GroupRequestScope {
    public static final String GROUP_HEADER = "X-GEM-Group-Id";

    public static final class Unauthenticated extends RuntimeException {
        public Unauthenticated() { super("Authentication required."); }
    }

    public static final class InvalidSelection extends RuntimeException {
        public InvalidSelection() { super("Select one group."); }
    }

    private final ScopedGroupDataSource scoped;

    public GroupRequestScope(ScopedGroupDataSource scoped) {
        this.scoped = Objects.requireNonNull(scoped);
    }

    public <T> T inRequest(GroupDatabaseRouter.Identity identity, List<String> groupHeaders,
                           ScopedGroupDataSource.ScopedWork<T> work) throws SQLException {
        if (identity == null) throw new Unauthenticated();
        UUID groupId = selection(groupHeaders);
        return scoped.inGroup(identity, groupId, Objects.requireNonNull(work));
    }

    // Do not trim or choose a first value. Reject ambiguous, joined,
    // duplicate or noncanonical UUIDs before a registry lookup.
    private static UUID selection(List<String> values) {
        if (values == null || values.size() != 1 || values.getFirst() == null) {
            throw new InvalidSelection();
        }
        String value = values.getFirst();
        if (value.length() != 36) throw new InvalidSelection();
        try {
            UUID id = UUID.fromString(value);
            if (!id.toString().equals(value)) throw new InvalidSelection();
            return id;
        } catch (IllegalArgumentException invalid) {
            throw new InvalidSelection();
        }
    }
}

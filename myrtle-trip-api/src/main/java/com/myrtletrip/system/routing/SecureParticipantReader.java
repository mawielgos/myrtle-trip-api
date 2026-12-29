package com.myrtletrip.system.routing;

import com.myrtletrip.participant.ParticipantPortalService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Local DEV only. This reader cannot open an administrative request scope.
 * Resolve exactly the configured group, never search other DBs by token.
 */
public final class SecureParticipantReader {
    public static final String GROUP_HEADER = "X-GEM-Participant-Group";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern SLUG = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");
    private final DataSource registry;
    private final Map<String,GroupDatabaseRouter.GroupPool> readers;
    private final JsonMapper mapper = JsonMapper.builder().build();

    SecureParticipantReader(DataSource registry, DataSource reader) {
        this(registry, Map.of(RoutedDevPools.CONNECTION_REF,
                new GroupDatabaseRouter.GroupPool(RoutedDevPools.GROUP_ID, RoutedDevPools.GROUP_DB, reader)));
    }

    SecureParticipantReader(DataSource registry, Map<String,GroupDatabaseRouter.GroupPool> readers) {
        this.registry = registry;
        this.readers = Map.copyOf(readers);
    }

    public Optional<ParticipantPortalService.PublishedEvent> read(String group, String token) throws SQLException {
        if (group == null || group.length() > 63 || !SLUG.matcher(group).matches()
                || token == null || !TOKEN.matcher(token).matches()) return Optional.empty();
        var pool = active(group);
        if (pool == null) return Optional.empty();
        try (var connection = pool.dataSource().getConnection()) {
            if (!connection.isReadOnly()) return Optional.empty();
            try {
                GroupDatabaseIdentity.verify(connection, pool.databaseName(), pool.groupId());
            } catch (GroupDatabaseRouter.AccessDenied denied) {
                return Optional.empty();
            }
            var snapshot = ParticipantPortalService.readPublishedEvent(
                    new JdbcTemplate(new SingleConnectionDataSource(connection, true)), mapper, token);
            return snapshot.isPresent() && pool.equals(active(group)) ? snapshot : Optional.empty();
        }
    }

    private GroupDatabaseRouter.GroupPool active(String group) throws SQLException {
        try (var c = registry.getConnection();
             var statement = c.prepareStatement("""
                     SELECT group_id,connection_ref,expected_database_name FROM public.gem_group
                     WHERE slug=? AND status='ACTIVE' AND current_database()='gem_system_dev'
                     """)) {
            statement.setString(1, group);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return null;
                UUID id = rows.getObject(1, UUID.class);
                String ref = rows.getString(2);
                var pool = ref == null ? null : readers.get(ref);
                return pool != null && pool.groupId().equals(id)
                        && pool.databaseName().equals(rows.getString(3)) && !rows.next() ? pool : null;
            }
        }
    }
}

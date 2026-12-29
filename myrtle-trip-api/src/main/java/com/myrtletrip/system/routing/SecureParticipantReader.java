package com.myrtletrip.system.routing;

import com.myrtletrip.participant.ParticipantPortalService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Optional;
import java.util.regex.Pattern;

/** Local DEV only. This reader cannot open an administrative request scope.
 * Resolve exactly the configured group, never search other DBs by token.
 */
public final class SecureParticipantReader {
    public static final String GROUP_HEADER = "X-GEM-Participant-Group";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String SLUG = RoutedDevPools.GROUP_SLUG;
    private final DataSource registry;
    private final DataSource reader;
    private final JsonMapper mapper = JsonMapper.builder().build();

    SecureParticipantReader(DataSource registry, DataSource reader) {
        this.registry = registry;
        this.reader = reader;
    }

    public Optional<ParticipantPortalService.PublishedEvent> read(String group, String token) throws SQLException {
        if (!SLUG.equals(group) || token == null || !TOKEN.matcher(token).matches()) {
            return Optional.empty();
        }
        if (!active()) return Optional.empty();
        try (var connection = reader.getConnection()) {
            if (!connection.isReadOnly()) return Optional.empty();
            try {
                GroupDatabaseIdentity.verify(connection, RoutedDevPools.GROUP_DB, RoutedDevPools.GROUP_ID);
            } catch (GroupDatabaseRouter.AccessDenied denied) {
                return Optional.empty();
            }
            var snapshot = ParticipantPortalService.readPublishedEvent(
                    new JdbcTemplate(new SingleConnectionDataSource(connection, true)), mapper, token);
            // Recheck suspension/mapping after the read, before returning information.
            return snapshot.isPresent() && active() ? snapshot : Optional.empty();
        }
    }

    private boolean active() throws SQLException {
        try (var c = registry.getConnection();
             var statement = c.prepareStatement("""
                     SELECT group_id FROM public.gem_group
                     WHERE group_id=? AND slug=? AND status='ACTIVE'
                       AND connection_ref=? AND expected_database_name=?
                     """)) {
            statement.setObject(1, RoutedDevPools.GROUP_ID);
            statement.setString(2, SLUG);
            statement.setString(3, RoutedDevPools.CONNECTION_REF);
            statement.setString(4, RoutedDevPools.GROUP_DB);
            try (var rows = statement.executeQuery()) {
                return rows.next() && RoutedDevPools.GROUP_ID.equals(rows.getObject(1, java.util.UUID.class)) && !rows.next();
            }
        }
    }
}

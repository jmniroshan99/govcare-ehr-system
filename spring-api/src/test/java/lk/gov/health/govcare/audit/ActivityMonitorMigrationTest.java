package lk.gov.health.govcare.audit;

import db.migration.R__Restore_activity_monitor;
import org.flywaydb.core.api.migration.Context;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ActivityMonitorMigrationTest {
    private final R__Restore_activity_monitor migration = new R__Restore_activity_monitor();
    private final Context context = mock(Context.class);
    private final Statement statement = mock(Statement.class);
    private final ResultSet schema = mock(ResultSet.class);

    @BeforeEach
    void setUp() throws SQLException {
        Connection connection = mock(Connection.class);
        when(context.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenReturn(schema);
        when(schema.next()).thenReturn(true);
    }

    @Test
    void ignoresOtherVersionHistories() throws Exception {
        migration.migrate(context);
        verify(statement, never()).execute(anyString());
    }

    @Test
    void restoresMissingObjectsOnAdmissionCodingHistory() throws Exception {
        when(schema.getBoolean(1)).thenReturn(true);
        migration.migrate(context);
        verify(statement).execute(contains("add column department_id uuid"));
    }

    @Test
    void skipsAlreadyRestoredDatabase() throws Exception {
        when(schema.getBoolean(anyInt())).thenReturn(true);
        migration.migrate(context);
        verify(statement, never()).execute(anyString());
    }

    @Test
    void rejectsPartialInstallationBeforeRunningDdl() throws Exception {
        when(schema.getBoolean(1)).thenReturn(true);
        when(schema.getBoolean(2)).thenReturn(true);
        assertThrows(SQLException.class, () -> migration.migrate(context));
        verify(statement, never()).execute(anyString());
    }
}

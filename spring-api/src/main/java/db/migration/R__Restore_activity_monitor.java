package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;

/**
 * An older GovCare release used V51 for admission coding and V52 for CKD exports.
 * Flyway repair can align checksums without installing any of the audit objects.
 * A repeatable migration runs after versioned scripts on both release histories
 * without claiming another version or invalidating the other release's V52.
 */
public final class R__Restore_activity_monitor extends BaseJavaMigration {
    private static final String SCRIPT = "/db/migration/V51__activity_monitor.sql";

    @Override
    public void migrate(Context context) throws Exception {
        // Flyway holds the migration lock and owns the PostgreSQL transaction.
        try (var statement = context.getConnection().createStatement()) {
            try (var result = statement.executeQuery("""
                    select exists(select 1 from flyway_schema_history
                                  where version='51' and success and script='V51__admission_diagnosis_coding.sql'),
                           exists(select 1 from pg_attribute where attrelid='audit_logs'::regclass
                                  and attname='department_id' and not attisdropped),
                           to_regclass('monitor_work') is not null,
                           to_regclass('audit_policy') is not null
                    """)) {
                result.next();
                if (!result.getBoolean(1)) return;
                boolean columns = result.getBoolean(2), work = result.getBoolean(3), policy = result.getBoolean(4);
                if (columns && work && policy) return;
                if (columns || work || policy) {
                    throw new SQLException("Partial activity monitor schema. Inspect the existing audit objects before upgrading.");
                }
            }
            // Use the original SQL verbatim. PostgreSQL JDBC handles the dollar-quoted functions.
            try (InputStream sql = getClass().getResourceAsStream(SCRIPT)) {
                if (sql == null) throw new SQLException("Missing activity monitor migration " + SCRIPT);
                statement.execute("set local lock_timeout = '5s'");
                statement.execute(new String(sql.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }
}

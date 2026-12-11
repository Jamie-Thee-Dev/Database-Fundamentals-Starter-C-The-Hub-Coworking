package com.amalitech.hubcoworking.audit;

import com.amalitech.hubcoworking.db.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Reads the audit trail the schema's triggers write. It is read-only: the log is written
 * by the database itself, never by the application.
 */
public final class AuditLogDao {

    private static final String SELECT_BOOKING_CHANGES = "SELECT action, changed_by, changed_at,"
            + " old_values::text AS old_values, new_values::text AS new_values"
            + " FROM audit_log WHERE table_name = 'booking' AND row_key = ? ORDER BY audit_id";

    private final Database database;

    public AuditLogDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    /** Every recorded change to one booking, oldest first, including after it was deleted. */
    public List<AuditEntry> findBookingChanges(int bookingId) {
        return database.read("read the audit trail of booking " + bookingId, connection -> {
            try (PreparedStatement statement =
                    connection.prepareStatement(SELECT_BOOKING_CHANGES)) {
                statement.setString(1, Integer.toString(bookingId));
                try (ResultSet rows = statement.executeQuery()) {
                    List<AuditEntry> entries = new ArrayList<>();
                    while (rows.next()) {
                        entries.add(toEntry(rows));
                    }
                    return entries;
                }
            }
        });
    }

    private static AuditEntry toEntry(ResultSet row) throws SQLException {
        return new AuditEntry(
                row.getString("action"),
                row.getString("changed_by"),
                row.getObject("changed_at", OffsetDateTime.class),
                row.getString("old_values"),
                row.getString("new_values"));
    }
}

package com.amalitech.hubcoworking.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Opens connections and runs work on them in a transaction, always closing what it opens.
 *
 * <p>Reads run in a read-only transaction, so read code cannot change data by mistake.
 * Writes first record the acting staff member in the {@code app.staff_user} setting,
 * which the schema's audit triggers store as {@code changed_by}. Use
 * {@link #actingAs(String)} to say who that is.
 */
public final class Database {

    private static final String SET_STAFF_USER = "SELECT set_config('app.staff_user', ?, true)";

    private final ConnectionSettings settings;
    private final String staffUser;

    public Database(ConnectionSettings settings) {
        this(settings, null);
    }

    private Database(ConnectionSettings settings, String staffUser) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.staffUser = staffUser;
    }

    /** Returns a database whose writes the audit log records as made by {@code staffUser}. */
    public Database actingAs(String staffUser) {
        return new Database(settings, Objects.requireNonNull(staffUser, "staffUser"));
    }

    /**
     * Runs work in a read-only transaction; any attempt to write fails.
     *
     * @param action what the work does, for the error message, for example "find booking 7"
     */
    public <T> T read(String action, SqlWork<T> work) {
        try (Connection connection = open()) {
            connection.setReadOnly(true);
            return commitOrRollBack(connection, work);
        } catch (SQLException e) {
            throw new DataAccessException("Could not " + action, e);
        }
    }

    /**
     * Runs work in one transaction: commits on success, rolls back on any failure.
     *
     * @param action what the work does, for the error message, for example "create booking"
     * @throws IllegalStateException if no staff member was given with {@link #actingAs(String)}
     */
    public <T> T inTransaction(String action, SqlWork<T> work) {
        if (staffUser == null) {
            throw new IllegalStateException("Cannot " + action + ": call actingAs(staffUser)"
                    + " first, so the audit log knows who made the change");
        }
        try (Connection connection = open()) {
            return commitOrRollBack(connection, auditedConnection -> {
                recordStaffUser(auditedConnection);
                return work.run(auditedConnection);
            });
        } catch (SQLException e) {
            throw new DataAccessException("Could not " + action, e);
        }
    }

    private <T> T commitOrRollBack(Connection connection, SqlWork<T> work) throws SQLException {
        connection.setAutoCommit(false);
        try {
            T result = work.run(connection);
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException e) {
            rollBack(connection, e);
            throw e;
        }
    }

    /** Rolls back; if that fails too, the original failure stays the one reported. */
    private static void rollBack(Connection connection, Exception originalFailure) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            originalFailure.addSuppressed(rollbackFailure);
        }
    }

    private void recordStaffUser(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SET_STAFF_USER)) {
            statement.setString(1, staffUser);
            statement.execute();
        }
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(settings.url(), settings.user(), settings.password());
    }
}

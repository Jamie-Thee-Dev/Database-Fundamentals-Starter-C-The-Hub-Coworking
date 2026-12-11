package com.amalitech.hubcoworking.db;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.amalitech.hubcoworking.TestDatabase;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DatabaseTest {

    private static final String UNDEFINED_TABLE = "42P01";
    private static final String READ_ONLY_TRANSACTION = "25006";
    private static final String COUNT_COMPANIES = "SELECT count(*) FROM company";
    private static final String INSERT_COMPANY =
            "INSERT INTO company (name) VALUES ('Rolled Back Ltd')";
    private static final ConnectionSettings UNREACHABLE =
            new ConnectionSettings("jdbc:postgresql://127.0.0.1:1/hub", "nobody", "wrong");

    private Database database;

    @BeforeEach
    void loadSeedData() {
        database = TestDatabase.seeded();
    }

    @Test
    void refusesWritesWhenNoStaffMemberIsKnown() {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> database.inTransaction("create company", connection -> null));

        assertTrue(failure.getMessage().startsWith("Cannot create company"));
    }

    @Test
    void addsTheActionAndKeepsTheSqlStateWhenAReadFails() {
        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> database.read("count gadgets",
                        connection -> runStatement(connection, "SELECT count(*) FROM gadget")));

        assertAll(
                () -> assertTrue(failure.getMessage().startsWith("Could not count gadgets: ")),
                () -> assertEquals(UNDEFINED_TABLE, failure.sqlState()));
    }

    @Test
    void refusesToWriteInsideARead() {
        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> database.read("sneak in a write",
                        connection -> runStatement(connection, INSERT_COMPANY)));

        assertEquals(READ_ONLY_TRANSACTION, failure.sqlState());
    }

    @Test
    void rollsBackEarlierStatementsWhenALaterStatementFails() {
        Database staffDatabase = database.actingAs("test.staff");

        assertThrows(DataAccessException.class, () -> staffDatabase.inTransaction("two steps",
                connection -> {
                    runStatement(connection, INSERT_COMPANY);
                    return runStatement(connection, "SELECT name FROM gadget");
                }));

        assertEquals("6", TestDatabase.queryForString(COUNT_COMPANIES));
    }

    @Test
    void rollsBackAndRethrowsTheSameRuntimeException() {
        Database staffDatabase = database.actingAs("test.staff");
        IllegalArgumentException thrown = new IllegalArgumentException("business rule failed");

        IllegalArgumentException caught = assertThrows(IllegalArgumentException.class,
                () -> staffDatabase.inTransaction("insert then fail", connection -> {
                    runStatement(connection, INSERT_COMPANY);
                    throw thrown;
                }));

        assertAll(
                () -> assertSame(thrown, caught),
                () -> assertEquals("6", TestDatabase.queryForString(COUNT_COMPANIES)));
    }

    @Test
    void keepsTheOriginalFailureWhenTheRollbackAlsoFails() {
        IllegalArgumentException thrown = new IllegalArgumentException("business rule failed");

        IllegalArgumentException caught = assertThrows(IllegalArgumentException.class,
                () -> database.actingAs("test.staff").inTransaction("fail on a lost connection",
                        connection -> {
                            connection.close();
                            throw thrown;
                        }));

        assertAll(
                () -> assertSame(thrown, caught),
                () -> assertEquals(1, caught.getSuppressed().length));
    }

    @Test
    void recordsTheStaffMemberForTheAuditLog() {
        String recorded = database.actingAs("front-desk.ama").inTransaction("read staff user",
                connection -> {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "SELECT current_setting('app.staff_user')");
                            ResultSet row = statement.executeQuery()) {
                        row.next();
                        return row.getString(1);
                    }
                });

        assertEquals("front-desk.ama", recorded);
    }

    @Test
    void reportsAFailedConnectionOnRead() {
        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> new Database(UNREACHABLE).read("list members", connection -> null));

        assertTrue(failure.getMessage().startsWith("Could not list members"));
    }

    @Test
    void reportsAFailedConnectionOnWrite() {
        Database unreachable = new Database(UNREACHABLE).actingAs("test.staff");

        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> unreachable.inTransaction("create member", connection -> null));

        assertTrue(failure.getMessage().startsWith("Could not create member"));
    }

    private static Integer runStatement(Connection connection, String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.execute();
            return statement.getUpdateCount();
        }
    }
}

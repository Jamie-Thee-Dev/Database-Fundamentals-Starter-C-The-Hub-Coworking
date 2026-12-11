package com.amalitech.hubcoworking;

import com.amalitech.hubcoworking.db.ConnectionSettings;
import com.amalitech.hubcoworking.db.Database;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One real PostgreSQL 18.7 for the whole test run, reset to a known state before each
 * test by re-running the project's own sql/schema.sql (which drops everything),
 * seed.sql and roles.sql.
 *
 * <p>Code under test connects as hub_app, the limited login from roles.sql, so the tests
 * prove the application works with only the rights it is given. Test setup connects as
 * postgres. The embedded server trusts local logins, so the password is not checked.
 */
public final class TestDatabase {

    private static final String DATABASE_NAME = "postgres";
    private static final String APPLICATION_USER = "hub_app";
    private static final String PASSWORD = "not-checked-by-the-embedded-server";
    private static final Path SQL_FOLDER = Path.of("..", "sql");
    private static final String PSQL_META_COMMAND = "(?m)^\\\\.*$";

    private static EmbeddedPostgres server;

    private TestDatabase() {
    }

    /** Schema and seed data loaded: 8 members, 45 bookings, 16 invoices. */
    public static Database seeded() {
        runScript("schema.sql");
        runScript("seed.sql");
        runScript("roles.sql");
        return new Database(settings());
    }

    /** Schema only, with no rows: for testing what happens when seed data is missing. */
    public static Database empty() {
        runScript("schema.sql");
        runScript("roles.sql");
        return new Database(settings());
    }

    /** Connection settings for the application's limited login, hub_app. */
    public static ConnectionSettings settings() {
        String url = "jdbc:postgresql://localhost:" + server().getPort() + "/" + DATABASE_NAME;
        return new ConnectionSettings(url, APPLICATION_USER, PASSWORD);
    }

    /** The environment variables a deployed application would see for this database. */
    public static Map<String, String> environment() {
        ConnectionSettings settings = settings();
        return Map.of("HUB_DB_URL", settings.url(), "HUB_DB_USER", settings.user(),
                "HUB_DB_PASSWORD", settings.password());
    }

    /** Runs fixed SQL directly as postgres, for arranging a test. */
    public static void execute(String sql) {
        try (Connection connection = connect();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("Test setup SQL failed: " + sql, e);
        }
    }

    /** Returns the first column of the first row of a parameterized query, or null. */
    public static String queryForString(String sql, Object... parameters) {
        try (Connection connection = connect();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < parameters.length; index++) {
                statement.setObject(index + 1, parameters[index]);
            }
            try (ResultSet row = statement.executeQuery()) {
                return row.next() ? row.getString(1) : null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Test query failed: " + sql, e);
        }
    }

    /** Runs one of the project's sql/ scripts and returns its notices and result tables. */
    public static ScriptOutput runScript(String scriptName) {
        try (Connection connection = connect();
                Statement statement = connection.createStatement()) {
            boolean hasResultSet = statement.execute(readScript(scriptName));
            List<List<List<String>>> tables = collectTables(statement, hasResultSet);
            return new ScriptOutput(notices(statement.getWarnings()), tables);
        } catch (SQLException e) {
            throw new IllegalStateException("Script failed: " + scriptName, e);
        }
    }

    /** What a script printed: RAISE NOTICE messages, and each query's rows as text. */
    public record ScriptOutput(List<String> notices, List<List<List<String>>> tables) {
    }

    private static List<List<List<String>>> collectTables(
            Statement statement, boolean hasResultSet) throws SQLException {
        List<List<List<String>>> tables = new ArrayList<>();
        boolean isResultSet = hasResultSet;
        while (isResultSet || statement.getUpdateCount() != -1) {
            if (isResultSet) {
                tables.add(rowsOf(statement.getResultSet()));
            }
            isResultSet = statement.getMoreResults();
        }
        return tables;
    }

    private static List<List<String>> rowsOf(ResultSet resultSet) throws SQLException {
        try (resultSet) {
            int columnCount = resultSet.getMetaData().getColumnCount();
            List<List<String>> rows = new ArrayList<>();
            while (resultSet.next()) {
                List<String> row = new ArrayList<>();
                for (int column = 1; column <= columnCount; column++) {
                    row.add(resultSet.getString(column));
                }
                rows.add(row);
            }
            return rows;
        }
    }

    private static List<String> notices(SQLWarning firstWarning) {
        List<String> messages = new ArrayList<>();
        for (SQLWarning warning = firstWarning; warning != null;
                warning = warning.getNextWarning()) {
            messages.add(warning.getMessage());
        }
        return messages;
    }

    private static String readScript(String scriptName) {
        try {
            // psql meta-commands such as \set are not SQL; JDBC cannot run them.
            String script = Files.readString(SQL_FOLDER.resolve(scriptName));
            return script.replaceAll(PSQL_META_COMMAND, "");
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + SQL_FOLDER.resolve(scriptName), e);
        }
    }

    private static Connection connect() throws SQLException {
        return server().getPostgresDatabase().getConnection();
    }

    private static synchronized EmbeddedPostgres server() {
        if (server == null) {
            try {
                server = EmbeddedPostgres.builder().start();
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot start the embedded PostgreSQL", e);
            }
        }
        return server;
    }
}

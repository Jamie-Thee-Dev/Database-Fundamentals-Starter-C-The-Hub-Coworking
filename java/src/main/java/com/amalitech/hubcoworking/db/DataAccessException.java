package com.amalitech.hubcoworking.db;

import java.io.Serial;
import java.sql.SQLException;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

/**
 * Unchecked wrapper for a database failure that keeps the SQLSTATE, so callers can react
 * to it.
 *
 * <p>The message carries PostgreSQL's primary error text only. Its "Detail" part, which
 * can quote row values such as a member's email, stays in the cause, so personal data
 * does not reach messages shown to users or written to logs.
 */
public class DataAccessException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String sqlState;

    public DataAccessException(String message, SQLException cause) {
        super(message + ": " + describe(cause), cause);
        this.sqlState = cause.getSQLState();
    }

    protected DataAccessException(String message, DataAccessException cause) {
        super(message, cause);
        this.sqlState = cause.sqlState();
    }

    /** The five-character SQLSTATE reported by PostgreSQL, for example 23P01. */
    public String sqlState() {
        return sqlState;
    }

    private static String describe(SQLException cause) {
        if (cause instanceof PSQLException postgresFailure
                && postgresFailure.getServerErrorMessage() != null) {
            ServerErrorMessage serverMessage = postgresFailure.getServerErrorMessage();
            return serverMessage.getMessage() + " (SQLSTATE " + cause.getSQLState() + ")";
        }
        return cause.getMessage();
    }
}

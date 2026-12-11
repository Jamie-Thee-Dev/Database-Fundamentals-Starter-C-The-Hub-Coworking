package com.amalitech.hubcoworking.db;

import java.sql.Connection;
import java.sql.SQLException;

/** A unit of JDBC work run on a connection that {@link Database} opens and closes. */
@FunctionalInterface
public interface SqlWork<T> {
    T run(Connection connection) throws SQLException;
}

package com.amalitech.hubcoworking.db;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class DataAccessExceptionTest {

    @Test
    void keepsTheMessageAndStateOfAFailureThatDidNotComeFromTheServer() {
        SQLException driverFailure = new SQLException("Connection attempt timed out", "08001");

        DataAccessException failure =
                new DataAccessException("Could not list members", driverFailure);

        assertAll(
                () -> assertEquals("Could not list members: Connection attempt timed out",
                        failure.getMessage()),
                () -> assertEquals("08001", failure.sqlState()));
    }
}

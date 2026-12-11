package com.amalitech.hubcoworking;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DemoTest {

    private static final String DEMO_EMAIL = "abena.mensah@example.com";
    private static final OffsetDateTime MARCH_1 =
            OffsetDateTime.of(2025, 3, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errors = new ByteArrayOutputStream();

    @Test
    void showsTheDatabaseRefusingTheDoubleBooking() {
        TestDatabase.seeded();

        int exitCode = launch(TestDatabase.environment());

        assertAll(
                () -> assertEquals(Demo.EXIT_OK, exitCode),
                () -> assertTrue(text(output).contains("refused by the database")));
    }

    @Test
    void removesEverythingItCreated() {
        TestDatabase.seeded();

        launch(TestDatabase.environment());

        assertEquals("0", TestDatabase.queryForString(
                "SELECT count(*) FROM member WHERE email = ?", DEMO_EMAIL));
    }

    @Test
    void printsWhoDeletedTheBooking() {
        TestDatabase.seeded();

        launch(TestDatabase.environment());

        assertTrue(text(output).contains("DELETE by demo.front-desk"));
    }

    @Test
    void removesWhatItCreatedWhenALaterStepFails() {
        TestDatabase.seeded();
        TestDatabase.execute("CREATE OR REPLACE FUNCTION refuse_row() RETURNS trigger"
                + " LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'bookings are closed'; END; $$;"
                + " CREATE TRIGGER refuse_booking BEFORE INSERT ON booking"
                + " FOR EACH ROW EXECUTE FUNCTION refuse_row()");

        int exitCode = launch(TestDatabase.environment());

        assertAll(
                () -> assertEquals(Demo.EXIT_FAILED, exitCode),
                () -> assertEquals("0", TestDatabase.queryForString(
                        "SELECT count(*) FROM member WHERE email = ?", DEMO_EMAIL)));
    }

    @Test
    void canBeRunTwiceInARow() {
        TestDatabase.seeded();
        int firstExitCode = launch(TestDatabase.environment());

        int secondExitCode = launch(TestDatabase.environment());

        assertAll(
                () -> assertEquals(Demo.EXIT_OK, firstExitCode),
                () -> assertEquals(Demo.EXIT_OK, secondExitCode));
    }

    @Test
    void failsWhenTheDatabaseAcceptsADoubleBooking() {
        TestDatabase.seeded();
        TestDatabase.execute("ALTER TABLE booking DROP CONSTRAINT booking_no_double_booking");

        int exitCode = launch(TestDatabase.environment());

        assertAll(
                () -> assertEquals(Demo.EXIT_FAILED, exitCode),
                () -> assertTrue(text(errors).contains("accepted a double-booking")));
    }

    @Test
    void removesTheAcceptedDoubleBooking() {
        TestDatabase.seeded();
        TestDatabase.execute("ALTER TABLE booking DROP CONSTRAINT booking_no_double_booking");

        launch(TestDatabase.environment());

        assertEquals("0", TestDatabase.queryForString(
                "SELECT count(*) FROM booking WHERE starts_at >= ?", MARCH_1));
    }

    @Test
    void reportsTheFailedStepWhenTheCleanUpAlsoFails() {
        TestDatabase.seeded();
        TestDatabase.execute("CREATE OR REPLACE FUNCTION refuse_row() RETURNS trigger"
                + " LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'refused by test'; END; $$;"
                + " CREATE TRIGGER refuse_booking BEFORE INSERT ON booking"
                + " FOR EACH ROW EXECUTE FUNCTION refuse_row();"
                + " CREATE TRIGGER refuse_member_delete BEFORE DELETE ON member"
                + " FOR EACH ROW EXECUTE FUNCTION refuse_row()");

        launch(TestDatabase.environment());

        assertTrue(text(errors).startsWith("Demo failed: Could not create booking"));
    }

    @Test
    void failsWithAMessageWhenThePasswordIsNotSet() {
        int exitCode = launch(Map.of());

        assertAll(
                () -> assertEquals(Demo.EXIT_FAILED, exitCode),
                () -> assertTrue(text(errors).startsWith("Demo failed: Set HUB_DB_PASSWORD")));
    }

    @Test
    void failsWithAMessageWhenTheSeedDataIsMissing() {
        TestDatabase.empty();

        int exitCode = launch(TestDatabase.environment());

        assertAll(
                () -> assertEquals(Demo.EXIT_FAILED, exitCode),
                () -> assertTrue(text(errors).contains("Could not find Room A")));
    }

    @Test
    void failsWithAMessageWhenASeededMemberIsMissing() {
        TestDatabase.seeded();
        TestDatabase.execute("UPDATE member SET email = 'bright@elsewhere.example'"
                + " WHERE email = 'bright@voltalabs.com'");

        int exitCode = launch(TestDatabase.environment());

        assertAll(
                () -> assertEquals(Demo.EXIT_FAILED, exitCode),
                () -> assertTrue(text(errors).contains("Could not find member Bright")));
    }

    @Test
    void failsWithAMessageThatLeavesOutPersonalData() {
        TestDatabase.seeded();
        TestDatabase.execute("INSERT INTO member (full_name, email)"
                + " VALUES ('Abena Mensah', 'abena.mensah@example.com')");

        int exitCode = launch(TestDatabase.environment());

        assertAll(
                () -> assertEquals(Demo.EXIT_FAILED, exitCode),
                () -> assertTrue(text(errors).contains("Could not create member")),
                () -> assertFalse(text(errors).contains(DEMO_EMAIL)));
    }

    private int launch(Map<String, String> environment) {
        return Demo.launch(environment, new PrintStream(output, true, StandardCharsets.UTF_8),
                new PrintStream(errors, true, StandardCharsets.UTF_8));
    }

    private static String text(ByteArrayOutputStream stream) {
        return stream.toString(StandardCharsets.UTF_8);
    }
}

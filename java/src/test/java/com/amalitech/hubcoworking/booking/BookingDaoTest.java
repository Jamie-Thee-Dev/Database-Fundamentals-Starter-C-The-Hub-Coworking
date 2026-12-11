package com.amalitech.hubcoworking.booking;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.amalitech.hubcoworking.TestDatabase;
import com.amalitech.hubcoworking.db.DataAccessException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BookingDaoTest {

    private static final int MISSING_ID = 999_999;
    private static final String EXCLUSION_VIOLATION = "23P01";
    private static final String FOREIGN_KEY_VIOLATION = "23503";
    private static final int KOJO_SEEDED_BOOKINGS = 5;
    private static final OffsetDateTime MARCH_3_AT_10 =
            OffsetDateTime.of(2025, 3, 3, 10, 0, 0, 0, ZoneOffset.UTC);

    private BookingDao bookings;
    private int kojoId;
    private int naaId;
    private int roomAId;

    @BeforeEach
    void loadSeedData() {
        bookings = new BookingDao(TestDatabase.seeded().actingAs("front-desk.ama"));
        kojoId = memberId("kojo.anane@example.com");
        naaId = memberId("naa.dedei@example.com");
        roomAId = Integer.parseInt(TestDatabase.queryForString(
                "SELECT resource_id FROM resource WHERE name = ?", "Room A"));
    }

    @Test
    void createsABooking() {
        Booking created = bookings.create(twoHoursFrom(MARCH_3_AT_10, kojoId));
        Booking expected = new Booking(
                created.id(), kojoId, roomAId, MARCH_3_AT_10, MARCH_3_AT_10.plusHours(2));

        assertEquals(expected, created);
    }

    @Test
    void refusesABookingThatOverlapsAnotherInTheSameRoom() {
        bookings.create(twoHoursFrom(MARCH_3_AT_10, kojoId));

        DoubleBookingException failure = assertThrows(DoubleBookingException.class,
                () -> bookings.create(twoHoursFrom(MARCH_3_AT_10.plusHours(1), naaId)));

        assertEquals(EXCLUSION_VIOLATION, failure.sqlState());
    }

    @Test
    void reportsOtherFailuresAsPlainDataAccessErrors() {
        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> bookings.create(twoHoursFrom(MARCH_3_AT_10, MISSING_ID)));

        assertAll(
                () -> assertEquals(FOREIGN_KEY_VIOLATION, failure.sqlState()),
                () -> assertFalse(failure instanceof DoubleBookingException));
    }

    @Test
    void reportsAnInsertThatReturnedNoRow() {
        TestDatabase.execute("CREATE OR REPLACE FUNCTION skip_row() RETURNS trigger"
                + " LANGUAGE plpgsql AS $$ BEGIN RETURN NULL; END; $$;"
                + " CREATE TRIGGER skip_booking BEFORE INSERT ON booking"
                + " FOR EACH ROW EXECUTE FUNCTION skip_row()");

        assertThrows(IllegalStateException.class,
                () -> bookings.create(twoHoursFrom(MARCH_3_AT_10, kojoId)));
    }

    @Test
    void findsABookingById() {
        Booking created = bookings.create(twoHoursFrom(MARCH_3_AT_10, kojoId));

        assertEquals(created, bookings.findById(created.id()).orElseThrow());
    }

    @Test
    void findsNothingForAnUnknownId() {
        assertTrue(bookings.findById(MISSING_ID).isEmpty());
    }

    @Test
    void listsAMembersBookingsInTimeOrder() {
        List<Booking> kojos = bookings.findByMember(kojoId);
        List<Booking> sortedByStart =
                kojos.stream().sorted(Comparator.comparing(Booking::startsAt)).toList();

        assertAll(
                () -> assertEquals(KOJO_SEEDED_BOOKINGS, kojos.size()),
                () -> assertEquals(sortedByStart, kojos));
    }

    @Test
    void movesABookingToAFreeHour() {
        Booking created = bookings.create(twoHoursFrom(MARCH_3_AT_10, kojoId));
        Booking moved = created.movedTo(MARCH_3_AT_10.plusHours(3), MARCH_3_AT_10.plusHours(4));

        boolean updated = bookings.update(moved);

        assertAll(
                () -> assertTrue(updated),
                () -> assertEquals(moved, bookings.findById(created.id()).orElseThrow()));
    }

    @Test
    void refusesToMoveABookingOntoAnotherBooking() {
        bookings.create(twoHoursFrom(MARCH_3_AT_10, kojoId));
        Booking later = bookings.create(twoHoursFrom(MARCH_3_AT_10.plusHours(4), naaId));

        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> bookings.update(later.movedTo(MARCH_3_AT_10, MARCH_3_AT_10.plusHours(1))));

        assertInstanceOf(DoubleBookingException.class, failure);
    }

    @Test
    void reportsThatAnUnknownBookingWasNotUpdated() {
        Booking unknown = new Booking(
                MISSING_ID, kojoId, roomAId, MARCH_3_AT_10, MARCH_3_AT_10.plusHours(1));

        assertFalse(bookings.update(unknown));
    }

    @Test
    void deletesABooking() {
        Booking created = bookings.create(twoHoursFrom(MARCH_3_AT_10, kojoId));

        boolean deleted = bookings.delete(created.id());

        assertAll(
                () -> assertTrue(deleted),
                () -> assertTrue(bookings.findById(created.id()).isEmpty()));
    }

    @Test
    void reportsThatAnUnknownBookingWasNotDeleted() {
        assertFalse(bookings.delete(MISSING_ID));
    }

    @Test
    void recordsWhoMovedABookingInTheAuditLog() {
        Booking created = bookings.create(twoHoursFrom(MARCH_3_AT_10, kojoId));
        bookings.update(created.movedTo(MARCH_3_AT_10.plusHours(3), MARCH_3_AT_10.plusHours(4)));

        assertEquals("front-desk.ama", TestDatabase.queryForString(
                "SELECT changed_by FROM audit_log"
                        + " WHERE table_name = 'booking' AND action = 'UPDATE' AND row_key = ?",
                Integer.toString(created.id())));
    }

    private NewBooking twoHoursFrom(OffsetDateTime start, int memberId) {
        return new NewBooking(memberId, roomAId, start, start.plusHours(2));
    }

    private static int memberId(String email) {
        return Integer.parseInt(TestDatabase.queryForString(
                "SELECT member_id FROM member WHERE email = ?", email));
    }
}

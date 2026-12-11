package com.amalitech.hubcoworking.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.amalitech.hubcoworking.TestDatabase;
import com.amalitech.hubcoworking.booking.BookingDao;
import com.amalitech.hubcoworking.db.Database;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuditLogDaoTest {

    private static final int SEEDED_BOOKING_ID = 46;

    private AuditLogDao auditLog;
    private BookingDao bookings;

    @BeforeEach
    void loadSeedData() {
        Database database = TestDatabase.seeded();
        auditLog = new AuditLogDao(database);
        bookings = new BookingDao(database.actingAs("front-desk.ama"));
    }

    @Test
    void listsEveryChangeToABookingOldestFirst() {
        List<String> actions = deletedBookingChanges().stream().map(AuditEntry::action).toList();

        assertEquals(List.of("INSERT", "DELETE"), actions);
    }

    @Test
    void namesTheStaffMemberWhoMadeEachChange() {
        List<String> authors =
                deletedBookingChanges().stream().map(AuditEntry::changedBy).toList();

        assertEquals(List.of("seed-script", "front-desk.ama"), authors);
    }

    @Test
    void keepsTheDeletedBookingAsItWas() {
        AuditEntry deletion = deletedBookingChanges().get(1);

        assertTrue(deletion.oldValues().contains("\"booking_id\": 46"));
    }

    @Test
    void recordsNoNewValuesForADeletion() {
        AuditEntry deletion = deletedBookingChanges().get(1);

        assertNull(deletion.newValues());
    }

    @Test
    void findsNothingForABookingThatNeverExisted() {
        assertTrue(auditLog.findBookingChanges(999_999).isEmpty());
    }

    private List<AuditEntry> deletedBookingChanges() {
        bookings.delete(SEEDED_BOOKING_ID);
        return auditLog.findBookingChanges(SEEDED_BOOKING_ID);
    }
}

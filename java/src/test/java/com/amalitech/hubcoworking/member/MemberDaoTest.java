package com.amalitech.hubcoworking.member;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.amalitech.hubcoworking.TestDatabase;
import com.amalitech.hubcoworking.db.DataAccessException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemberDaoTest {

    private static final int MISSING_ID = 999_999;
    // PostgreSQL 18 reports a blocked ON DELETE RESTRICT as restrict_violation (23001);
    // PostgreSQL 17 and earlier reported foreign_key_violation (23503).
    private static final String RESTRICT_VIOLATION = "23001";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final List<String> SEEDED_NAMES_IN_ORDER = List.of("Bright Asare", "Efua",
            "Kojo Anane", "Linda Owusu", "Naa Dedei", "Nii Armah", "Tunde Bello", "Zainab Musah");

    private MemberDao members;

    @BeforeEach
    void loadSeedData() {
        members = new MemberDao(TestDatabase.seeded().actingAs("test.staff"));
    }

    @Test
    void createsAFreelancerWithTheEmailInCanonicalForm() {
        Member created = members.create(
                new NewMember(" Abena Mensah ", " Abena@Example.COM ", null));

        assertAll(
                () -> assertTrue(created.id() > 0),
                () -> assertEquals("Abena Mensah", created.fullName()),
                () -> assertEquals("abena@example.com", created.email()),
                () -> assertNull(created.companyId()));
    }

    @Test
    void createsAMemberOfACompany() {
        Integer voltaLabs = members.findByEmail("bright@voltalabs.com").orElseThrow().companyId();

        Member created = members.create(new NewMember("Esi Asare", "esi@voltalabs.com", voltaLabs));

        assertEquals(voltaLabs, created.companyId());
    }

    @Test
    void refusesASecondMemberWithTheSameEmailInAnyCase() {
        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> members.create(new NewMember("Linda O.", "LINDA@owusuco.com", null)));

        assertEquals(UNIQUE_VIOLATION, failure.sqlState());
    }

    @Test
    void keepsTheEmailOutOfTheErrorMessage() {
        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> members.create(new NewMember("Linda O.", "linda@owusuco.com", null)));

        assertFalse(failure.getMessage().contains("linda@owusuco.com"));
    }

    @Test
    void reportsAnInsertThatReturnedNoRow() {
        TestDatabase.execute("CREATE OR REPLACE FUNCTION skip_row() RETURNS trigger"
                + " LANGUAGE plpgsql AS $$ BEGIN RETURN NULL; END; $$;"
                + " CREATE TRIGGER skip_member BEFORE INSERT ON member"
                + " FOR EACH ROW EXECUTE FUNCTION skip_row()");

        assertThrows(IllegalStateException.class,
                () -> members.create(new NewMember("Kofi Boateng", "kofi@example.com", null)));
    }

    @Test
    void findsAMemberById() {
        Member created = members.create(new NewMember("Kofi Boateng", "kofi@example.com", null));

        assertEquals(created, members.findById(created.id()).orElseThrow());
    }

    @Test
    void findsNothingForAnUnknownId() {
        assertTrue(members.findById(MISSING_ID).isEmpty());
    }

    @Test
    void findsAMemberByEmailIgnoringCase() {
        Member found = members.findByEmail(" LINDA@OwusuCo.com").orElseThrow();

        assertEquals("Linda Owusu", found.fullName());
    }

    @Test
    void listsAllMembersSortedByName() {
        List<String> names = members.findAll().stream().map(Member::fullName).toList();

        assertEquals(SEEDED_NAMES_IN_ORDER, names);
    }

    @Test
    void updatesAMember() {
        Member created = members.create(new NewMember("Ama Serwaa", "ama@example.com", null));
        Member renamed = new Member(created.id(), "Ama Serwaa Boakye", "AMA@example.com", null);

        boolean updated = members.update(renamed);

        assertAll(
                () -> assertTrue(updated),
                () -> assertEquals(
                        new Member(created.id(), "Ama Serwaa Boakye", "ama@example.com", null),
                        members.findById(created.id()).orElseThrow()));
    }

    @Test
    void reportsThatAnUnknownMemberWasNotUpdated() {
        assertFalse(members.update(new Member(MISSING_ID, "Nobody", "nobody@example.com", null)));
    }

    @Test
    void deletesAMemberWithNoHistory() {
        Member created = members.create(new NewMember("Yaw Darko", "yaw@example.com", null));

        boolean deleted = members.delete(created.id());

        assertAll(
                () -> assertTrue(deleted),
                () -> assertTrue(members.findById(created.id()).isEmpty()));
    }

    @Test
    void reportsThatAnUnknownMemberWasNotDeleted() {
        assertFalse(members.delete(MISSING_ID));
    }

    @Test
    void refusesToDeleteAMemberWithBookingsAndInvoices() {
        int bright = members.findByEmail("bright@voltalabs.com").orElseThrow().id();

        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> members.delete(bright));

        assertEquals(RESTRICT_VIOLATION, failure.sqlState());
    }
}

package com.amalitech.hubcoworking.resource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.amalitech.hubcoworking.TestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ResourceDaoTest {

    private ResourceDao resources;

    @BeforeEach
    void loadSeedData() {
        resources = new ResourceDao(TestDatabase.seeded());
    }

    @Test
    void findsARoomByName() {
        Resource roomB = resources.findByName("Room B").orElseThrow();

        assertAll(
                () -> assertEquals("Room B", roomB.name()),
                () -> assertEquals("ROOM", roomB.resourceType()));
    }

    @Test
    void findsNothingForAnUnknownName() {
        assertTrue(resources.findByName("Room Z").isEmpty());
    }
}

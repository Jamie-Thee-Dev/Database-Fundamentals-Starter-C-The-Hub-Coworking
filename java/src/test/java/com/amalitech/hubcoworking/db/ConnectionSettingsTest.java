package com.amalitech.hubcoworking.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ConnectionSettingsTest {

    @Test
    void refusesToStartWithoutAPassword() {
        assertThrows(IllegalStateException.class,
                () -> ConnectionSettings.fromEnvironment(Map.of()));
    }

    @Test
    void treatsABlankPasswordAsMissing() {
        Map<String, String> environment = Map.of(ConnectionSettings.PASSWORD_VARIABLE, "  ");

        assertThrows(IllegalStateException.class,
                () -> ConnectionSettings.fromEnvironment(environment));
    }

    @Test
    void defaultsToTheLocalHubDatabaseWhenTheUrlIsBlank() {
        ConnectionSettings settings = ConnectionSettings.fromEnvironment(Map.of(
                ConnectionSettings.PASSWORD_VARIABLE, "secret",
                ConnectionSettings.URL_VARIABLE, " "));

        assertEquals("jdbc:postgresql://localhost:5432/hub", settings.url());
    }

    @Test
    void defaultsToTheLimitedApplicationLogin() {
        ConnectionSettings settings = ConnectionSettings.fromEnvironment(Map.of(
                ConnectionSettings.PASSWORD_VARIABLE, "secret"));

        assertEquals("hub_app", settings.user());
    }

    @Test
    void takesThePasswordFromTheEnvironment() {
        ConnectionSettings settings = ConnectionSettings.fromEnvironment(Map.of(
                ConnectionSettings.PASSWORD_VARIABLE, "secret"));

        assertEquals("secret", settings.password());
    }

    @Test
    void neverShowsThePasswordWhenPrinted() {
        ConnectionSettings settings =
                new ConnectionSettings("jdbc:postgresql://db/hub", "hub_app", "s3cret");

        assertFalse(settings.toString().contains("s3cret"));
    }

    @Test
    void usesTheUrlFromTheEnvironmentWhenSet() {
        ConnectionSettings settings = ConnectionSettings.fromEnvironment(Map.of(
                ConnectionSettings.PASSWORD_VARIABLE, "secret",
                ConnectionSettings.URL_VARIABLE, "jdbc:postgresql://db.example:5432/hub_prod"));

        assertEquals("jdbc:postgresql://db.example:5432/hub_prod", settings.url());
    }

    @Test
    void usesTheUserFromTheEnvironmentWhenSet() {
        ConnectionSettings settings = ConnectionSettings.fromEnvironment(Map.of(
                ConnectionSettings.PASSWORD_VARIABLE, "secret",
                ConnectionSettings.USER_VARIABLE, "hub_reporting"));

        assertEquals("hub_reporting", settings.user());
    }
}

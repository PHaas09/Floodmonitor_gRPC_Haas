package com.example.floodmonitor;

import com.example.floodmonitor.model.Location;
import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.Station;
import com.example.floodmonitor.model.StationStatus;
import com.example.floodmonitor.model.WarningLevel;
import com.example.floodmonitor.service.WarningLevelCalculator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Grenzwerte der Warnstufen (Warnwert 300 cm, kritischer Wert 400 cm) und Veralten nach 5 Minuten. */
class WarningLevelCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    private final Station station = new Station("ST-T", "Test", "Testfluss",
            new Location(48, 16), 200, 300, 400, 100, true);
    // feste Uhr -> der Test haengt nicht von der echten Zeit ab
    private final WarningLevelCalculator calculator = new WarningLevelCalculator(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void normal() {
        assertEquals(WarningLevel.NORMAL, calculator.calculate(station, 299.9));
    }

    @Test
    void warning() {
        assertEquals(WarningLevel.WARNING, calculator.calculate(station, 300));
        assertEquals(WarningLevel.WARNING, calculator.calculate(station, 399.9));
    }

    @Test
    void critical() {
        assertEquals(WarningLevel.CRITICAL, calculator.calculate(station, 400));
    }

    @Test
    void unknown() {
        assertEquals(WarningLevel.UNKNOWN, calculator.calculate(station, -1));
        assertEquals(WarningLevel.UNKNOWN, calculator.current(station, null));
    }

    @Test
    void measurementOutdatedAfterFiveMinutes() {
        // genau 5 Minuten alt: noch aktuell
        assertEquals(WarningLevel.WARNING, calculator.current(station, measurement(NOW.minusSeconds(300))));
        // 5 Minuten und 1 Sekunde alt: veraltet
        assertEquals(WarningLevel.UNKNOWN, calculator.current(station, measurement(NOW.minusSeconds(301))));
    }

    private Measurement measurement(Instant time) {
        return new Measurement("ST-T", time, 350, 100, 0, 15, 90, StationStatus.ONLINE, WarningLevel.WARNING);
    }
}

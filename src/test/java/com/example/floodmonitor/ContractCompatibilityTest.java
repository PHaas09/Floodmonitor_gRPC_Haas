package com.example.floodmonitor;

import com.example.floodmonitor.grpc.v1.Location;
import com.example.floodmonitor.grpc.v1.Station;
import com.example.floodmonitor.grpc.v1.StationStatus;
import com.example.floodmonitor.grpc.v1.WarningLevel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Abwaertskompatible Vertragsaenderung: Station hat seit v1.1 das neue Feld mean_flow_rate (Nummer 11).
 * Alte Clients (v1.0) und neue Clients muessen die Nachrichten des jeweils anderen weiterhin lesen koennen.
 */
class ContractCompatibilityTest {

    private final Station newStation = Station.newBuilder()
            .setId("ST-001").setName("Donaubrücke Linz").setRiver("Donau")
            .setLocation(Location.newBuilder().setLatitude(48.3069).setLongitude(14.2858))
            .setNormalWaterLevel(350).setWarningWaterLevel(550).setCriticalWaterLevel(700)
            .setIsActive(true)
            .setStatus(StationStatus.STATION_STATUS_ONLINE)
            .setCurrentWarningLevel(WarningLevel.WARNING_LEVEL_WARNING)
            .setMeanFlowRate(1500)
            .build();

    @Test
    void oldClientReadsNewServerResponse() throws Exception {
        // neuer Server sendet -> alter Client liest
        var old = com.example.floodmonitor.compat.v1_0.Station.parseFrom(newStation.toByteArray());
        assertEquals("ST-001", old.getId());
        assertEquals(550, old.getWarningWaterLevel());
        assertEquals(com.example.floodmonitor.compat.v1_0.WarningLevel.WARNING_LEVEL_WARNING,
                old.getCurrentWarningLevel());
        assertFalse(old.getUnknownFields().asMap().isEmpty());   // Feld 11 kennt er nicht, ignoriert es aber
    }

    @Test
    void newClientReadsOldServerResponse() throws Exception {
        // alter Server (ohne Feld 11) sendet -> neuer Client liest, das neue Feld hat den Standardwert 0
        var old = com.example.floodmonitor.compat.v1_0.Station.newBuilder().setId("ST-001").setIsActive(true).build();
        Station parsed = Station.parseFrom(old.toByteArray());
        assertEquals("ST-001", parsed.getId());
        assertEquals(0, parsed.getMeanFlowRate());
    }
}

package com.example.floodmonitor;

import com.example.floodmonitor.exception.BadRequestException;
import com.example.floodmonitor.grpc.v1.StationStatus;
import com.example.floodmonitor.grpc.v1.WarningLevel;
import com.example.floodmonitor.mapper.GrpcMapper;
import com.example.floodmonitor.model.Measurement;
import com.google.protobuf.Timestamp;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Mapping Domain <-> Protobuf: Zeitstempel und Enums duerfen nicht verloren gehen. */
class GrpcMapperTest {

    @Test
    void measurementKeepsTimestampAndEnums() {
        Instant time = Instant.parse("2026-12-14T10:15:30.123456789Z");   // mit Nanosekunden
        Measurement domain = new Measurement("ST-001", time, 612.5, 2100.3, 12.4, 3.2, 77,
                com.example.floodmonitor.model.StationStatus.MAINTENANCE,
                com.example.floodmonitor.model.WarningLevel.WARNING);

        var proto = GrpcMapper.toProto(domain);
        assertEquals(time.getEpochSecond(), proto.getTimestamp().getSeconds());
        assertEquals(123_456_789, proto.getTimestamp().getNanos());
        assertEquals(WarningLevel.WARNING_LEVEL_WARNING, proto.getWarningLevel());
        assertEquals(StationStatus.STATION_STATUS_MAINTENANCE, proto.getStatus());

        assertEquals(domain, GrpcMapper.toDomain(proto));   // Hin und zurueck ergibt dasselbe Objekt
    }

    @Test
    void everyEnumValueHasAPartner() {
        for (var level : com.example.floodmonitor.model.WarningLevel.values()) {
            assertEquals(level, GrpcMapper.toDomain(GrpcMapper.toProto(level)));
        }
        for (var status : com.example.floodmonitor.model.StationStatus.values()) {
            assertEquals(status, GrpcMapper.toDomain(GrpcMapper.toProto(status)));
        }
    }

    @Test
    void unspecifiedMeansNoValue() {
        assertNull(GrpcMapper.toDomain(WarningLevel.WARNING_LEVEL_UNSPECIFIED));
        assertEquals(WarningLevel.WARNING_LEVEL_UNSPECIFIED,
                GrpcMapper.toProto((com.example.floodmonitor.model.WarningLevel) null));
    }

    @Test
    void invalidValuesAreRejected() {
        assertThrows(BadRequestException.class, () -> GrpcMapper.toDomain(WarningLevel.UNRECOGNIZED));
        assertThrows(BadRequestException.class,
                () -> GrpcMapper.toInstant(Timestamp.newBuilder().setNanos(-1).build()));
    }
}

package com.example.floodmonitor.mapper;

import com.example.floodmonitor.exception.BadRequestException;
import com.example.floodmonitor.grpc.v1.Location;
import com.example.floodmonitor.grpc.v1.Measurement;
import com.example.floodmonitor.grpc.v1.Station;
import com.example.floodmonitor.grpc.v1.StationStatus;
import com.example.floodmonitor.grpc.v1.WarningLevel;
import com.google.protobuf.Timestamp;

import java.time.Instant;

/**
 * Wandelt Domain-Objekte (Paket model) in Protobuf-Nachrichten (Paket grpc.v1) um und zurueck.
 * Die Klassen heissen in beiden Paketen gleich, deshalb stehen die Domain-Klassen hier mit vollem Namen.
 *
 * Enum-Konvention: Domain NORMAL <-> WARNING_LEVEL_NORMAL usw.
 * UNSPECIFIED (0) bedeutet "kein Wert" und wird zu null; unbekannte Zahlen (UNRECOGNIZED) sind ungueltig.
 */
public final class GrpcMapper {

    // gueltiger Bereich von google.protobuf.Timestamp: 0001-01-01 bis 9999-12-31
    private static final long MIN_SECONDS = -62_135_596_800L;
    private static final long MAX_SECONDS = 253_402_300_799L;

    private GrpcMapper() {
    }

    // ---------- Domain -> Protobuf ----------

    public static Station toProto(com.example.floodmonitor.model.Station s) {
        return Station.newBuilder()
                .setId(s.getId())
                .setName(s.getName())
                .setRiver(s.getRiver())
                .setLocation(Location.newBuilder()
                        .setLatitude(s.getLocation().latitude())
                        .setLongitude(s.getLocation().longitude()))
                .setNormalWaterLevel(s.getNormalWaterLevel())
                .setWarningWaterLevel(s.getWarningWaterLevel())
                .setCriticalWaterLevel(s.getCriticalWaterLevel())
                .setIsActive(s.isActive())
                .setStatus(toProto(s.getStatus()))
                .setCurrentWarningLevel(toProto(s.getCurrentWarningLevel()))
                .setMeanFlowRate(s.getMeanFlowRate())   // v1.1
                .build();
    }

    public static Measurement toProto(com.example.floodmonitor.model.Measurement m) {
        return Measurement.newBuilder()
                .setStationId(m.stationId())
                .setTimestamp(toTimestamp(m.timestamp()))
                .setWaterLevel(m.waterLevel())
                .setFlowRate(m.flowRate())
                .setRainfall(m.rainfall())
                .setTemperature(m.temperature())
                .setBatteryLevel(m.batteryLevel())
                .setStatus(toProto(m.status()))
                .setWarningLevel(toProto(m.warningLevel()))
                .build();
    }

    public static WarningLevel toProto(com.example.floodmonitor.model.WarningLevel level) {
        if (level == null) {
            return WarningLevel.WARNING_LEVEL_UNSPECIFIED;
        }
        return switch (level) {
            case NORMAL -> WarningLevel.WARNING_LEVEL_NORMAL;
            case WARNING -> WarningLevel.WARNING_LEVEL_WARNING;
            case CRITICAL -> WarningLevel.WARNING_LEVEL_CRITICAL;
            case UNKNOWN -> WarningLevel.WARNING_LEVEL_UNKNOWN;
        };
    }

    public static StationStatus toProto(com.example.floodmonitor.model.StationStatus status) {
        if (status == null) {
            return StationStatus.STATION_STATUS_UNSPECIFIED;
        }
        return switch (status) {
            case ONLINE -> StationStatus.STATION_STATUS_ONLINE;
            case MAINTENANCE -> StationStatus.STATION_STATUS_MAINTENANCE;
            case OFFLINE -> StationStatus.STATION_STATUS_OFFLINE;
        };
    }

    public static Timestamp toTimestamp(Instant instant) {
        return Timestamp.newBuilder()
                .setSeconds(instant.getEpochSecond())
                .setNanos(instant.getNano())
                .build();
    }

    // ---------- Protobuf -> Domain ----------

    public static com.example.floodmonitor.model.Measurement toDomain(Measurement m) {
        return new com.example.floodmonitor.model.Measurement(m.getStationId(), toInstant(m.getTimestamp()),
                m.getWaterLevel(), m.getFlowRate(), m.getRainfall(), m.getTemperature(), m.getBatteryLevel(),
                toDomain(m.getStatus()), toDomain(m.getWarningLevel()));
    }

    /** UNSPECIFIED -> null (kein Filter). */
    public static com.example.floodmonitor.model.WarningLevel toDomain(WarningLevel level) {
        return switch (level) {
            case WARNING_LEVEL_UNSPECIFIED -> null;
            case WARNING_LEVEL_NORMAL -> com.example.floodmonitor.model.WarningLevel.NORMAL;
            case WARNING_LEVEL_WARNING -> com.example.floodmonitor.model.WarningLevel.WARNING;
            case WARNING_LEVEL_CRITICAL -> com.example.floodmonitor.model.WarningLevel.CRITICAL;
            case WARNING_LEVEL_UNKNOWN -> com.example.floodmonitor.model.WarningLevel.UNKNOWN;
            case UNRECOGNIZED -> throw new BadRequestException("Unbekannte Warnstufe");
        };
    }

    public static com.example.floodmonitor.model.StationStatus toDomain(StationStatus status) {
        return switch (status) {
            case STATION_STATUS_UNSPECIFIED -> null;
            case STATION_STATUS_ONLINE -> com.example.floodmonitor.model.StationStatus.ONLINE;
            case STATION_STATUS_MAINTENANCE -> com.example.floodmonitor.model.StationStatus.MAINTENANCE;
            case STATION_STATUS_OFFLINE -> com.example.floodmonitor.model.StationStatus.OFFLINE;
            case UNRECOGNIZED -> throw new BadRequestException("Unbekannter Stationsstatus");
        };
    }

    public static Instant toInstant(Timestamp ts) {
        if (ts.getNanos() < 0 || ts.getNanos() > 999_999_999
                || ts.getSeconds() < MIN_SECONDS || ts.getSeconds() > MAX_SECONDS) {
            throw new BadRequestException("Ungültiger Zeitstempel");
        }
        return Instant.ofEpochSecond(ts.getSeconds(), ts.getNanos());
    }
}

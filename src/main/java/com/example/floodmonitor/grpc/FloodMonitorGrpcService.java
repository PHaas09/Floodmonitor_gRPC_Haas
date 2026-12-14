package com.example.floodmonitor.grpc;

import com.example.floodmonitor.exception.BadRequestException;
import com.example.floodmonitor.grpc.v1.Alert;
import com.example.floodmonitor.grpc.v1.FloodMonitorServiceGrpc;
import com.example.floodmonitor.grpc.v1.GetLatestMeasurementRequest;
import com.example.floodmonitor.grpc.v1.GetStationRequest;
import com.example.floodmonitor.grpc.v1.ListAlertsRequest;
import com.example.floodmonitor.grpc.v1.ListAlertsResponse;
import com.example.floodmonitor.grpc.v1.ListMeasurementsRequest;
import com.example.floodmonitor.grpc.v1.ListMeasurementsResponse;
import com.example.floodmonitor.grpc.v1.ListStationsRequest;
import com.example.floodmonitor.grpc.v1.ListStationsResponse;
import com.example.floodmonitor.grpc.v1.Measurement;
import com.example.floodmonitor.grpc.v1.Station;
import com.example.floodmonitor.grpc.v1.SubscribeMeasurementsRequest;
import com.example.floodmonitor.mapper.GrpcMapper;
import com.example.floodmonitor.model.WarningLevel;
import com.example.floodmonitor.service.MeasurementBroadcaster;
import com.example.floodmonitor.service.MeasurementService;
import com.example.floodmonitor.service.StationService;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * gRPC-Schnittstelle. Nur Eingaben pruefen, an die Services weitergeben und mit dem Mapper umwandeln.
 * Die Logik steckt (wie bei REST) in StationService und MeasurementService.
 * Fehler werden als Exception geworfen und im GrpcExceptionInterceptor zu einem gRPC-Status.
 */
@Component
public class FloodMonitorGrpcService extends FloodMonitorServiceGrpc.FloodMonitorServiceImplBase {

    private final StationService stationService;
    private final MeasurementService measurementService;
    private final MeasurementBroadcaster broadcaster;
    private final int queueCapacity;

    public FloodMonitorGrpcService(StationService stationService, MeasurementService measurementService,
                                   MeasurementBroadcaster broadcaster,
                                   @Value("${grpc.subscription.queue-capacity:100}") int queueCapacity) {
        this.stationService = stationService;
        this.measurementService = measurementService;
        this.broadcaster = broadcaster;
        this.queueCapacity = queueCapacity;
    }

    @Override
    public void listStations(ListStationsRequest request, StreamObserver<ListStationsResponse> responseObserver) {
        String river = request.hasRiver() ? requireText(request.getRiver(), "river") : null;
        Boolean isActive = request.hasIsActive() ? request.getIsActive() : null;   // nicht gesetzt != false
        WarningLevel level = GrpcMapper.toDomain(request.getWarningLevel());

        ListStationsResponse.Builder response = ListStationsResponse.newBuilder();
        for (var station : stationService.getStations(river, isActive, level)) {
            response.addStations(GrpcMapper.toProto(station));
        }
        reply(responseObserver, response.build());
    }

    @Override
    public void getStation(GetStationRequest request, StreamObserver<Station> responseObserver) {
        String id = requireText(request.getStationId(), "station_id");
        reply(responseObserver, GrpcMapper.toProto(stationService.getStation(id)));
    }

    @Override
    public void getLatestMeasurement(GetLatestMeasurementRequest request, StreamObserver<Measurement> responseObserver) {
        String id = requireText(request.getStationId(), "station_id");
        reply(responseObserver, GrpcMapper.toProto(measurementService.getLatest(id)));
    }

    @Override
    public void listMeasurements(ListMeasurementsRequest request,
                                 StreamObserver<ListMeasurementsResponse> responseObserver) {
        String id = requireText(request.getStationId(), "station_id");
        Instant from = request.hasFromTime() ? GrpcMapper.toInstant(request.getFromTime()) : null;
        Instant to = request.hasToTime() ? GrpcMapper.toInstant(request.getToTime()) : null;
        Integer limit = request.hasLimit() ? request.getLimit() : null;   // nicht gesetzt -> Standard 100
        WarningLevel level = GrpcMapper.toDomain(request.getWarningLevel());

        ListMeasurementsResponse.Builder response = ListMeasurementsResponse.newBuilder().setStationId(id);
        for (var m : measurementService.getHistory(id, from, to, limit, level)) {
            response.addMeasurements(GrpcMapper.toProto(m));
        }
        reply(responseObserver, response.build());
    }

    @Override
    public void listAlerts(ListAlertsRequest request, StreamObserver<ListAlertsResponse> responseObserver) {
        String river = request.hasRiver() ? requireText(request.getRiver(), "river") : null;
        WarningLevel level = GrpcMapper.toDomain(request.getWarningLevel());
        if (level != null && level != WarningLevel.WARNING && level != WarningLevel.CRITICAL) {
            throw new BadRequestException("Warnungen gibt es nur für WARNING oder CRITICAL");
        }

        ListAlertsResponse.Builder response = ListAlertsResponse.newBuilder();
        for (var m : measurementService.getAlertMeasurements(river, level)) {
            var station = stationService.getStation(m.stationId());
            response.addAlerts(Alert.newBuilder()
                    .setStationName(station.getName())
                    .setRiver(station.getRiver())
                    .setMeasurement(GrpcMapper.toProto(m)));
        }
        reply(responseObserver, response.build());
    }

    /**
     * Server-Streaming: liefert jede NEUE Messung der Station, bis der Client abbricht,
     * seine Deadline ablaeuft oder er zu langsam ist. Alte Messungen werden nicht nachgeschickt.
     */
    @Override
    public void subscribeMeasurements(SubscribeMeasurementsRequest request,
                                      StreamObserver<Measurement> responseObserver) {
        // zuerst pruefen, dann anmelden -> bei Fehlern wird nie etwas gesendet
        String id = requireText(request.getStationId(), "station_id");
        stationService.getStation(id);   // NOT_FOUND bei unbekannter Station
        WarningLevel level = GrpcMapper.toDomain(request.getWarningLevel());

        var observer = (ServerCallStreamObserver<Measurement>) responseObserver;
        new MeasurementSubscription(observer, id, level, queueCapacity).start(broadcaster);
    }

    private static String requireText(String value, String field) {
        if (value.isBlank()) {
            throw new BadRequestException("Feld '" + field + "' fehlt oder ist leer");
        }
        return value.trim();
    }

    private static <T> void reply(StreamObserver<T> observer, T response) {
        observer.onNext(response);
        observer.onCompleted();
    }
}

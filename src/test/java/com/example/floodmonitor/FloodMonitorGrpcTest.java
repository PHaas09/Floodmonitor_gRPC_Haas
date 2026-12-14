package com.example.floodmonitor;

import com.example.floodmonitor.exception.GrpcExceptionInterceptor;
import com.example.floodmonitor.grpc.FloodMonitorGrpcService;
import com.example.floodmonitor.grpc.v1.FloodMonitorServiceGrpc;
import com.example.floodmonitor.grpc.v1.GetLatestMeasurementRequest;
import com.example.floodmonitor.grpc.v1.GetStationRequest;
import com.example.floodmonitor.grpc.v1.ListAlertsRequest;
import com.example.floodmonitor.grpc.v1.ListAlertsResponse;
import com.example.floodmonitor.grpc.v1.ListMeasurementsRequest;
import com.example.floodmonitor.grpc.v1.ListMeasurementsResponse;
import com.example.floodmonitor.grpc.v1.ListStationsRequest;
import com.example.floodmonitor.grpc.v1.Measurement;
import com.example.floodmonitor.grpc.v1.Station;
import com.example.floodmonitor.grpc.v1.SubscribeMeasurementsRequest;
import com.example.floodmonitor.grpc.v1.WarningLevel;
import com.example.floodmonitor.mapper.GrpcMapper;
import com.example.floodmonitor.model.StationStatus;
import com.example.floodmonitor.repository.MeasurementRepository;
import com.example.floodmonitor.service.MeasurementBroadcaster;
import com.example.floodmonitor.service.MeasurementService;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Integrationstests ueber die generierten Stubs: echter gRPC-Aufruf ueber einen In-Process-Server und -Channel.
 * Die Simulation ist ausgeschaltet; jeder Test legt seine Messungen selbst an (kontrollierbarer Simulator).
 *
 * Stationen (aus DataInitializer): ST-001 Donau (Warnung 550 cm, kritisch 700 cm), ST-002 Donau,
 * ST-003 Salzach (290 / 340), ST-004 Inn, ST-005 Mur (inaktiv).
 */
@SpringBootTest(properties = {"simulation.enabled=false", "simulation.history-hours=0",
        "grpc.server.enabled=false", "grpc.subscription.queue-capacity=3"})
class FloodMonitorGrpcTest {

    @Autowired
    private FloodMonitorGrpcService grpcService;
    @Autowired
    private GrpcExceptionInterceptor exceptionInterceptor;
    @Autowired
    private MeasurementService measurementService;
    @Autowired
    private MeasurementRepository measurementRepository;
    @Autowired
    private MeasurementBroadcaster broadcaster;

    private Server server;
    private ManagedChannel channel;
    private FloodMonitorServiceGrpc.FloodMonitorServiceBlockingStub stub;
    private FloodMonitorServiceGrpc.FloodMonitorServiceStub asyncStub;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @BeforeEach
    void startServer() throws IOException {
        measurementRepository.deleteAll();
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name)
                .addService(ServerInterceptors.intercept(grpcService, exceptionInterceptor))
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(name).build();
        stub = FloodMonitorServiceGrpc.newBlockingStub(channel).withDeadlineAfter(5, TimeUnit.SECONDS);
        asyncStub = FloodMonitorServiceGrpc.newStub(channel);
    }

    @AfterEach
    void stopServer() throws InterruptedException {
        channel.shutdownNow().awaitTermination(1, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(1, TimeUnit.SECONDS);
        waitUntil(() -> broadcaster.subscriberCount() == 0);   // kein Abo darf uebrig bleiben
    }

    // ---------- Stationen ----------

    @Test
    void listAllStations() {
        assertEquals(5, stub.listStations(ListStationsRequest.getDefaultInstance()).getStationsCount());
    }

    @Test
    void getExistingStation() {
        Station station = stub.getStation(GetStationRequest.newBuilder().setStationId("ST-001").build());
        assertEquals("Donaubrücke Linz", station.getName());
        assertEquals("Donau", station.getRiver());
        assertEquals(48.3069, station.getLocation().getLatitude());
        assertEquals(550, station.getWarningWaterLevel());
        assertTrue(station.getIsActive());
    }

    @Test
    void unknownStationIsNotFound() {
        assertEquals(Status.Code.NOT_FOUND,
                code(() -> stub.getStation(GetStationRequest.newBuilder().setStationId("ST-999").build())));
    }

    @Test
    void missingStationIdIsInvalid() {
        assertEquals(Status.Code.INVALID_ARGUMENT, code(() -> stub.getStation(GetStationRequest.getDefaultInstance())));
    }

    @Test
    void omittedIsActiveDiffersFromFalse() {
        assertEquals(5, stub.listStations(ListStationsRequest.getDefaultInstance()).getStationsCount());
        var inactive = stub.listStations(ListStationsRequest.newBuilder().setIsActive(false).build());
        assertEquals(1, inactive.getStationsCount());
        assertEquals("ST-005", inactive.getStations(0).getId());
        assertEquals(4, stub.listStations(ListStationsRequest.newBuilder().setIsActive(true).build()).getStationsCount());
    }

    @Test
    void filterStationsByRiverAndWarningLevel() {
        addMeasurement("ST-003", now, 300);   // Salzach: WARNING
        assertEquals(2, stub.listStations(ListStationsRequest.newBuilder().setRiver("Donau").build()).getStationsCount());
        var warning = stub.listStations(ListStationsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_WARNING).build());
        assertEquals(1, warning.getStationsCount());
        assertEquals("ST-003", warning.getStations(0).getId());
        assertEquals(Status.Code.INVALID_ARGUMENT,
                code(() -> stub.listStations(ListStationsRequest.newBuilder().setRiver(" ").build())));
    }

    // ---------- Messungen ----------

    @Test
    void getLatestMeasurement() {
        addMeasurement("ST-001", now.minusSeconds(60), 400);
        addMeasurement("ST-001", now, 410);
        Measurement latest = stub.getLatestMeasurement(latestRequest("ST-001"));
        assertEquals(410, latest.getWaterLevel());
        assertEquals(now.getEpochSecond(), latest.getTimestamp().getSeconds());
        assertEquals(WarningLevel.WARNING_LEVEL_NORMAL, latest.getWarningLevel());
    }

    @Test
    void latestMeasurementWithoutDataIsNotFound() {
        assertEquals(Status.Code.NOT_FOUND, code(() -> stub.getLatestMeasurement(latestRequest("ST-002"))));
    }

    @Test
    void filterMeasurementsByPeriod() {
        addMeasurement("ST-001", now.minus(Duration.ofHours(3)), 400);
        addMeasurement("ST-001", now.minus(Duration.ofHours(2)), 401);
        addMeasurement("ST-001", now.minus(Duration.ofHours(1)), 402);

        ListMeasurementsResponse response = stub.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001")
                .setFromTime(GrpcMapper.toTimestamp(now.minus(Duration.ofMinutes(150))))
                .setToTime(GrpcMapper.toTimestamp(now.minus(Duration.ofMinutes(30))))
                .build());
        assertEquals(2, response.getMeasurementsCount());
        assertEquals(402, response.getMeasurements(0).getWaterLevel());   // neueste zuerst
        assertEquals(401, response.getMeasurements(1).getWaterLevel());
    }

    @Test
    void fromAfterToIsInvalid() {
        assertEquals(Status.Code.INVALID_ARGUMENT, code(() -> stub.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001")
                .setFromTime(GrpcMapper.toTimestamp(now))
                .setToTime(GrpcMapper.toTimestamp(now.minusSeconds(3600)))
                .build())));
    }

    @Test
    void defaultLimitAndAllowedRange() {
        for (int i = 0; i < 120; i++) {
            addMeasurement("ST-001", now.minusSeconds(120 - i), 400);
        }
        var base = ListMeasurementsRequest.newBuilder().setStationId("ST-001");
        assertEquals(100, stub.listMeasurements(base.build()).getMeasurementsCount());           // nicht gesetzt -> 100
        assertEquals(5, stub.listMeasurements(base.clone().setLimit(5).build()).getMeasurementsCount());
        assertEquals(120, stub.listMeasurements(base.clone().setLimit(1000).build()).getMeasurementsCount());
        assertEquals(Status.Code.INVALID_ARGUMENT, code(() -> stub.listMeasurements(base.clone().setLimit(0).build())));
        assertEquals(Status.Code.INVALID_ARGUMENT, code(() -> stub.listMeasurements(base.clone().setLimit(1001).build())));
    }

    @Test
    void noMatchingMeasurementsGiveEmptyList() {
        addMeasurement("ST-001", now, 400);   // NORMAL
        var response = stub.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-001").setWarningLevel(WarningLevel.WARNING_LEVEL_CRITICAL).build());
        assertEquals(0, response.getMeasurementsCount());
        assertEquals(0, stub.listMeasurements(ListMeasurementsRequest.newBuilder()
                .setStationId("ST-002").build()).getMeasurementsCount());
    }

    // ---------- Warnstufen (Grenzwerte ST-001: Warnung 550, kritisch 700) ----------

    @Test
    void warningLevelsIncludingBoundaries() {
        assertEquals(WarningLevel.WARNING_LEVEL_NORMAL, levelFor(549.9));
        assertEquals(WarningLevel.WARNING_LEVEL_WARNING, levelFor(550));
        assertEquals(WarningLevel.WARNING_LEVEL_WARNING, levelFor(699.9));
        assertEquals(WarningLevel.WARNING_LEVEL_CRITICAL, levelFor(700));
    }

    @Test
    void listAlerts() {
        addMeasurement("ST-001", now, 720);                       // CRITICAL
        addMeasurement("ST-003", now, 300);                       // WARNING
        addMeasurement("ST-002", now, 300);                       // NORMAL -> keine Warnung
        addMeasurement("ST-004", now.minusSeconds(600), 400);     // kritisch, aber veraltet -> keine Warnung

        ListAlertsResponse alerts = stub.listAlerts(ListAlertsRequest.getDefaultInstance());
        assertEquals(2, alerts.getAlertsCount());
        assertEquals("ST-001", alerts.getAlerts(0).getMeasurement().getStationId());   // CRITICAL zuerst
        assertEquals("ST-003", alerts.getAlerts(1).getMeasurement().getStationId());

        assertEquals(1, stub.listAlerts(ListAlertsRequest.newBuilder().setRiver("Salzach").build()).getAlertsCount());
        assertEquals(1, stub.listAlerts(ListAlertsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_CRITICAL).build()).getAlertsCount());
        assertEquals(Status.Code.INVALID_ARGUMENT, code(() -> stub.listAlerts(ListAlertsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_NORMAL).build())));
    }

    // ---------- Streaming ----------

    @Test
    void subscriptionDeliversNewMeasurements() throws Exception {
        addMeasurement("ST-001", now.minusSeconds(10), 400);   // alt -> darf nicht nachgeschickt werden
        Collector collector = subscribe("ST-001", WarningLevel.WARNING_LEVEL_UNSPECIFIED, true);

        addMeasurement("ST-001", now.plusSeconds(1), 401);
        addMeasurement("ST-001", now.plusSeconds(2), 560);
        addMeasurement("ST-001", now.plusSeconds(3), 710);

        assertEquals(401, collector.next().getWaterLevel());
        Measurement second = collector.next();
        assertEquals(560, second.getWaterLevel());
        assertEquals(WarningLevel.WARNING_LEVEL_WARNING, second.getWarningLevel());
        assertEquals(WarningLevel.WARNING_LEVEL_CRITICAL, collector.next().getWarningLevel());
        collector.cancel();
    }

    @Test
    void subscriptionFiltersStationAndWarningLevel() throws Exception {
        Collector collector = subscribe("ST-001", WarningLevel.WARNING_LEVEL_CRITICAL, true);

        addMeasurement("ST-002", now.plusSeconds(1), 800);   // andere Station
        addMeasurement("ST-001", now.plusSeconds(2), 400);   // andere Warnstufe
        addMeasurement("ST-001", now.plusSeconds(3), 720);   // passt

        Measurement first = collector.next();   // Reihenfolge bleibt erhalten -> nichts davor durchgekommen
        assertEquals("ST-001", first.getStationId());
        assertEquals(720, first.getWaterLevel());
        collector.cancel();
    }

    @Test
    void cancelRemovesSubscription() throws Exception {
        Collector collector = subscribe("ST-001", WarningLevel.WARNING_LEVEL_UNSPECIFIED, true);
        assertEquals(1, broadcaster.subscriberCount());

        collector.cancel();
        assertEquals(Status.Code.CANCELLED, collector.status().getCode());
        waitUntil(() -> broadcaster.subscriberCount() == 0);

        addMeasurement("ST-001", now, 400);   // Server laeuft weiter, nichts wird mehr gesendet
        assertNull(collector.received.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    void subscriptionToUnknownStationFailsBeforeStreaming() throws Exception {
        Collector collector = new Collector(true);
        asyncStub.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder().setStationId("ST-999").build(),
                collector);
        assertEquals(Status.Code.NOT_FOUND, collector.status().getCode());
        assertTrue(collector.received.isEmpty());
    }

    @Test
    void slowClientIsDisconnected() throws Exception {
        // Client fordert nie Nachrichten an -> Server darf nicht senden, Queue (Kapazitaet 3) laeuft voll
        Collector collector = subscribe("ST-001", WarningLevel.WARNING_LEVEL_UNSPECIFIED, false);
        for (int i = 1; i <= 4; i++) {
            addMeasurement("ST-001", now.plusSeconds(i), 400);
        }
        assertEquals(Status.Code.RESOURCE_EXHAUSTED, collector.status().getCode());
        waitUntil(() -> broadcaster.subscriberCount() == 0);
    }

    // ---------- Deadlines ----------

    @Test
    void delayedRequestExceedsDeadline() throws Exception {
        // Server, der jede Anfrage absichtlich 500 ms verzoegert
        ServerInterceptor delay = new ServerInterceptor() {
            @Override
            public <Q, R> io.grpc.ServerCall.Listener<Q> interceptCall(io.grpc.ServerCall<Q, R> call,
                    io.grpc.Metadata headers, io.grpc.ServerCallHandler<Q, R> next) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return next.startCall(call, headers);
            }
        };
        String name = InProcessServerBuilder.generateName();
        Server slowServer = InProcessServerBuilder.forName(name)
                .addService(ServerInterceptors.intercept(grpcService, exceptionInterceptor, delay)).build().start();
        ManagedChannel slowChannel = InProcessChannelBuilder.forName(name).build();
        try {
            var slowStub = FloodMonitorServiceGrpc.newBlockingStub(slowChannel)
                    .withDeadlineAfter(100, TimeUnit.MILLISECONDS);
            assertEquals(Status.Code.DEADLINE_EXCEEDED,
                    code(() -> slowStub.getStation(GetStationRequest.newBuilder().setStationId("ST-001").build())));
        } finally {
            slowChannel.shutdownNow();
            slowServer.shutdownNow().awaitTermination(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void subscriptionEndsWithDeadline() throws Exception {
        Collector collector = new Collector(true);
        asyncStub.withDeadlineAfter(300, TimeUnit.MILLISECONDS).subscribeMeasurements(
                SubscribeMeasurementsRequest.newBuilder().setStationId("ST-001").build(), collector);
        assertEquals(Status.Code.DEADLINE_EXCEEDED, collector.status().getCode());
        waitUntil(() -> broadcaster.subscriberCount() == 0);   // Server hat aufgeraeumt
    }

    // ---------- Hilfsmethoden ----------

    /** Legt eine Messung an (wie der Simulator). Die Warnstufe berechnet der Server. */
    private void addMeasurement(String stationId, Instant time, double waterLevel) {
        measurementService.save(new com.example.floodmonitor.model.Measurement(stationId, time, waterLevel,
                1500, 2.0, 14.0, 90, StationStatus.ONLINE, null));
    }

    private WarningLevel levelFor(double waterLevel) {
        addMeasurement("ST-001", Instant.now(), waterLevel);
        return stub.getLatestMeasurement(latestRequest("ST-001")).getWarningLevel();
    }

    private static GetLatestMeasurementRequest latestRequest(String stationId) {
        return GetLatestMeasurementRequest.newBuilder().setStationId(stationId).build();
    }

    private Collector subscribe(String stationId, WarningLevel level, boolean autoRequest) throws Exception {
        Collector collector = new Collector(autoRequest);
        asyncStub.subscribeMeasurements(SubscribeMeasurementsRequest.newBuilder()
                .setStationId(stationId).setWarningLevel(level).build(), collector);
        waitUntil(() -> broadcaster.subscriberCount() == 1);   // erst ab jetzt kommen neue Messungen an
        return collector;
    }

    private static Status.Code code(Executable call) {
        return assertThrows(StatusRuntimeException.class, call).getStatus().getCode();
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                fail("Bedingung wurde nicht rechtzeitig erfüllt");
            }
            Thread.sleep(10);
        }
    }

    /** Client-Seite eines Abos: sammelt Messungen, merkt sich den End-Status und kann abbrechen. */
    private static class Collector implements ClientResponseObserver<SubscribeMeasurementsRequest, Measurement> {
        final BlockingQueue<Measurement> received = new LinkedBlockingQueue<>();
        final CompletableFuture<Status> done = new CompletableFuture<>();
        final boolean autoRequest;
        ClientCallStreamObserver<SubscribeMeasurementsRequest> call;

        Collector(boolean autoRequest) {
            this.autoRequest = autoRequest;
        }

        @Override
        public void beforeStart(ClientCallStreamObserver<SubscribeMeasurementsRequest> call) {
            this.call = call;
            if (!autoRequest) {
                call.disableAutoRequestWithInitial(0);   // simuliert einen Client, der nichts abholt
            }
        }

        @Override
        public void onNext(Measurement value) {
            received.add(value);
        }

        @Override
        public void onError(Throwable t) {
            done.complete(Status.fromThrowable(t));
        }

        @Override
        public void onCompleted() {
            done.complete(Status.OK);
        }

        Measurement next() throws InterruptedException {
            Measurement m = received.poll(5, TimeUnit.SECONDS);
            assertNotNull(m, "keine Messung empfangen");
            return m;
        }

        void cancel() {
            call.cancel("Test beendet das Abo", null);
        }

        Status status() throws Exception {
            Status status = done.get(5, TimeUnit.SECONDS);
            assertFalse(status.isOk(), "Stream darf nicht normal enden");
            return status;
        }
    }
}

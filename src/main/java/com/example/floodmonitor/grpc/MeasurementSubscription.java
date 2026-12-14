package com.example.floodmonitor.grpc;

import com.example.floodmonitor.mapper.GrpcMapper;
import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.WarningLevel;
import com.example.floodmonitor.service.MeasurementBroadcaster;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.function.Consumer;

/**
 * Ein laufendes Abo (ein SubscribeMeasurements-Aufruf).
 *
 * - Neue Messungen kommen in eine begrenzte Queue und werden nur gesendet, wenn der Client bereit ist (isReady).
 * - Ist die Queue voll (Client zu langsam), wird das Abo mit RESOURCE_EXHAUSTED beendet -> kein unbegrenzter Puffer.
 * - Bricht der Client ab oder laeuft seine Deadline ab, meldet sich das Abo ab und gibt die Queue frei.
 * - Alle Methoden sind synchronized: Simulations-Thread, onReady- und onCancel-Handler benutzen den
 *   StreamObserver nie gleichzeitig. Nach dem Ende (closed) wird nichts mehr gesendet.
 */
class MeasurementSubscription implements Consumer<Measurement> {

    private static final Logger log = LoggerFactory.getLogger(MeasurementSubscription.class);

    private final ServerCallStreamObserver<com.example.floodmonitor.grpc.v1.Measurement> observer;
    private final String stationId;
    private final WarningLevel warningLevel;   // null = alle Warnstufen
    private final int capacity;
    private final Queue<Measurement> queue = new ArrayDeque<>();
    private Runnable unsubscribe;
    private boolean closed;

    MeasurementSubscription(ServerCallStreamObserver<com.example.floodmonitor.grpc.v1.Measurement> observer,
                            String stationId, WarningLevel warningLevel, int capacity) {
        this.observer = observer;
        this.stationId = stationId;
        this.warningLevel = warningLevel;
        this.capacity = capacity;
    }

    /** Muss noch innerhalb der Service-Methode aufgerufen werden (Handler setzen). */
    synchronized void start(MeasurementBroadcaster broadcaster) {
        observer.setOnCancelHandler(this::cancelled);   // Client bricht ab oder Deadline abgelaufen
        observer.setOnReadyHandler(this::drain);        // Client kann wieder Daten annehmen
        Runnable remove = broadcaster.subscribe(this);  // ab jetzt kommen nur NEUE Messungen
        unsubscribe = () -> {
            remove.run();
            log.info("Abo für {} beendet, aktive Abos: {}", stationId, broadcaster.subscriberCount());
        };
        log.info("Abo für {} gestartet, aktive Abos: {}", stationId, broadcaster.subscriberCount());
    }

    /** Wird vom Simulations-Thread fuer jede neue Messung aufgerufen. */
    @Override
    public synchronized void accept(Measurement m) {
        if (closed || !m.stationId().equals(stationId)
                || (warningLevel != null && m.warningLevel() != warningLevel)) {
            return;
        }
        if (queue.size() >= capacity) {
            fail(Status.RESOURCE_EXHAUSTED.withDescription(
                    "Client zu langsam: mehr als " + capacity + " Messungen ausständig, Abo beendet"));
            return;
        }
        queue.add(m);
        drain();
    }

    private synchronized void drain() {
        while (!closed && observer.isReady() && !queue.isEmpty()) {
            observer.onNext(GrpcMapper.toProto(queue.poll()));
        }
    }

    /** Abbruch durch Client oder Deadline: gRPC hat den Aufruf schon beendet, also kein onError/onCompleted. */
    private synchronized void cancelled() {
        close();
    }

    private void fail(Status status) {
        close();
        observer.onError(status.asRuntimeException());
    }

    private void close() {
        closed = true;
        queue.clear();
        if (unsubscribe != null) {
            unsubscribe.run();
            unsubscribe = null;
        }
    }
}

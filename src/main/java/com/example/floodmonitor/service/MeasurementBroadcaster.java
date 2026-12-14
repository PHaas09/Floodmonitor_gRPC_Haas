package com.example.floodmonitor.service;

import com.example.floodmonitor.model.Measurement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Consumer;

/**
 * Verteilt jede neu gespeicherte Messung an alle aktuellen Abonnenten (z.B. gRPC-Streams).
 * Es gibt nur EINEN Simulator: ein neues Abo startet keine eigene Simulation, sondern meldet sich hier an.
 * CopyOnWriteArraySet -> An- und Abmelden ist auch waehrend des Verteilens sicher.
 */
@Component
public class MeasurementBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(MeasurementBroadcaster.class);

    private final Set<Consumer<Measurement>> subscribers = new CopyOnWriteArraySet<>();

    /** Meldet einen Abonnenten an. Das Ergebnis meldet ihn wieder ab. */
    public Runnable subscribe(Consumer<Measurement> subscriber) {
        subscribers.add(subscriber);
        return () -> subscribers.remove(subscriber);
    }

    public void publish(Measurement measurement) {
        for (Consumer<Measurement> subscriber : subscribers) {
            try {
                subscriber.accept(measurement);
            } catch (RuntimeException e) {
                // ein fehlerhafter Abonnent darf die Simulation nicht stoppen
                log.warn("Abonnent konnte Messung nicht verarbeiten", e);
            }
        }
    }

    public int subscriberCount() {
        return subscribers.size();
    }
}

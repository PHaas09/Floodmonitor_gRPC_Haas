package com.example.floodmonitor.service;

import com.example.floodmonitor.dto.Alert;
import com.example.floodmonitor.dto.Statistics;
import com.example.floodmonitor.exception.NotFoundException;
import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.Station;
import com.example.floodmonitor.model.WarningLevel;
import com.example.floodmonitor.repository.MeasurementRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Logik fuer Messwerte: speichern, Historie, Statistik und Warnungen. Wird von REST und gRPC benutzt. */
@Service
public class MeasurementService {

    private final MeasurementRepository measurementRepository;
    private final StationService stationService;
    private final WarningLevelCalculator calculator;
    private final MeasurementBroadcaster broadcaster;

    public MeasurementService(MeasurementRepository measurementRepository, StationService stationService,
                              WarningLevelCalculator calculator, MeasurementBroadcaster broadcaster) {
        this.measurementRepository = measurementRepository;
        this.stationService = stationService;
        this.calculator = calculator;
        this.broadcaster = broadcaster;
    }

    /** Speichert eine Messung. Die Warnstufe wird HIER am Server berechnet. Danach bekommen alle Abos die Messung. */
    public Measurement save(Measurement measurement) {
        Station station = stationService.getStation(measurement.stationId());
        WarningLevel level = calculator.calculate(station, measurement.waterLevel());
        Measurement saved = measurement.withWarningLevel(level);
        measurementRepository.save(saved);
        station.setStatus(saved.status());
        broadcaster.publish(saved);
        return saved;
    }

    public Measurement getLatest(String stationId) {
        stationService.getStation(stationId);   // NotFound, wenn es die Station nicht gibt
        return measurementRepository.findLatest(stationId)
                .orElseThrow(() -> new NotFoundException("Für Station " + stationId + " gibt es noch keine Messung"));
    }

    /** Fuer REST: Parameter als Text. */
    public List<Measurement> getHistory(String stationId, String from, String to, Integer limit, String warningLevel) {
        return getHistory(stationId, QueryParams.parseTime("from", from), QueryParams.parseTime("to", to),
                limit, QueryParams.parseWarningLevel(warningLevel));
    }

    /** Historische Messwerte, neueste zuerst. Alle Filter optional (null = nicht filtern, limit null = 100). */
    public List<Measurement> getHistory(String stationId, Instant from, Instant to, Integer limit, WarningLevel level) {
        stationService.getStation(stationId);
        QueryParams.checkRange(from, to);
        int maxResults = QueryParams.checkLimit(limit);

        List<Measurement> all = measurementRepository.findByStation(stationId);
        Collections.reverse(all);   // neueste zuerst

        List<Measurement> result = new ArrayList<>();
        for (Measurement m : all) {
            if (isInRange(m, from, to) && (level == null || m.warningLevel() == level)) {
                result.add(m);
                if (result.size() == maxResults) {
                    break;
                }
            }
        }
        return result;
    }

    public Statistics getStatistics(String stationId, String from, String to) {
        stationService.getStation(stationId);
        Instant fromTime = QueryParams.parseTime("from", from);
        Instant toTime = QueryParams.parseTime("to", to);
        QueryParams.checkRange(fromTime, toTime);

        int count = 0;
        double min = Double.MAX_VALUE;
        double max = 0;
        double sumWaterLevel = 0;
        double sumFlowRate = 0;
        double sumRainfall = 0;
        int warnings = 0;
        int criticals = 0;

        for (Measurement m : measurementRepository.findByStation(stationId)) {
            if (!isInRange(m, fromTime, toTime)) {
                continue;
            }
            count++;
            min = Math.min(min, m.waterLevel());
            max = Math.max(max, m.waterLevel());
            sumWaterLevel += m.waterLevel();
            sumFlowRate += m.flowRate();
            sumRainfall += m.rainfall();
            if (m.warningLevel() == WarningLevel.WARNING || m.warningLevel() == WarningLevel.CRITICAL) {
                warnings++;
            }
            if (m.warningLevel() == WarningLevel.CRITICAL) {
                criticals++;
            }
        }

        if (count == 0) {
            return new Statistics(stationId, 0, null, null, null, null, 0, 0, 0);
        }
        return new Statistics(stationId, count, min, max, round(sumWaterLevel / count),
                round(sumFlowRate / count), round(sumRainfall), warnings, criticals);
    }

    /**
     * Aktuelle Warnungen: die letzte Messung jeder Station, wenn deren Warnstufe WARNING oder CRITICAL ist
     * und die Messung nicht veraltet ist. CRITICAL zuerst.
     */
    public List<Measurement> getAlertMeasurements(String river, WarningLevel filter) {
        List<Measurement> alerts = new ArrayList<>();
        for (Station station : stationService.getStations(river, null, (WarningLevel) null)) {
            WarningLevel level = station.getCurrentWarningLevel();   // ist UNKNOWN, wenn veraltet
            boolean isWarning = level == WarningLevel.WARNING || level == WarningLevel.CRITICAL;
            if (!isWarning || (filter != null && level != filter)) {
                continue;
            }
            measurementRepository.findLatest(station.getId()).ifPresent(alerts::add);
        }
        alerts.sort(Comparator.comparing((Measurement m) -> m.warningLevel() != WarningLevel.CRITICAL));
        return alerts;
    }

    /** Fuer REST: Warnungen als Alert-DTO. */
    public List<Alert> getAlerts(String warningLevel, String river) {
        List<Alert> alerts = new ArrayList<>();
        for (Measurement m : getAlertMeasurements(river, QueryParams.parseWarningLevel(warningLevel))) {
            Station station = stationService.getStation(m.stationId());
            alerts.add(new Alert(station.getId(), station.getName(), station.getRiver(),
                    m.warningLevel(), m.waterLevel(), m.timestamp()));
        }
        return alerts;
    }

    private boolean isInRange(Measurement m, Instant from, Instant to) {
        return (from == null || !m.timestamp().isBefore(from))
                && (to == null || !m.timestamp().isAfter(to));
    }

    private double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}

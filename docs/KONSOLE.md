# Konsolen-Mitschnitte

Echte Ausgaben des Python-Clients gegen den laufenden Server (`.\gradlew.bat bootRun`), aufgenommen am 14.12.2026.
Die Zeiten sind in UTC, die Messwerte kommen aus der Simulation und sind bei jedem Lauf anders.

## Stationen (ListStations, GetStation)

`--active false` liefert nur die inaktive Station. Ohne `--active` kommen alle 5 (Presence von `is_active`).

```text
> python client/flood_client.py stations
ST-001  Donaubrücke Linz (Donau)
  Position:    48.3069, 14.2858
  Pegel cm:    normal 350 / Warnung 550 / kritisch 700
  Abfluss:     normal 1500 m³/s
  aktiv:       ja, Status ONLINE, Warnstufe NORMAL
ST-002  Reichsbrücke Wien (Donau)
  Position:    48.2296, 16.4100
  Pegel cm:    normal 300 / Warnung 500 / kritisch 650
  Abfluss:     normal 1900 m³/s
  aktiv:       ja, Status ONLINE, Warnstufe NORMAL
ST-003  Staatsbrücke Salzburg (Salzach)
  Position:    47.8017, 13.0464
  Pegel cm:    normal 250 / Warnung 290 / kritisch 340
  Abfluss:     normal 180 m³/s
  aktiv:       ja, Status ONLINE, Warnstufe NORMAL
ST-004  Innbrücke Innsbruck (Inn)
  Position:    47.2692, 11.3933
  Pegel cm:    normal 220 / Warnung 260 / kritisch 310
  Abfluss:     normal 160 m³/s
  aktiv:       ja, Status ONLINE, Warnstufe NORMAL
ST-005  Hauptbrücke Graz (Mur)
  Position:    47.0717, 15.4342
  Pegel cm:    normal 200 / Warnung 300 / kritisch 380
  Abfluss:     normal 120 m³/s
  aktiv:       nein, Status OFFLINE, Warnstufe UNKNOWN

> python client/flood_client.py stations --active false
ST-005  Hauptbrücke Graz (Mur)
  Position:    47.0717, 15.4342
  Pegel cm:    normal 200 / Warnung 300 / kritisch 380
  Abfluss:     normal 120 m³/s
  aktiv:       nein, Status OFFLINE, Warnstufe UNKNOWN

> python client/flood_client.py stations --river Donau --active true
ST-001  Donaubrücke Linz (Donau)
  Position:    48.3069, 14.2858
  Pegel cm:    normal 350 / Warnung 550 / kritisch 700
  Abfluss:     normal 1500 m³/s
  aktiv:       ja, Status ONLINE, Warnstufe NORMAL
ST-002  Reichsbrücke Wien (Donau)
  Position:    48.2296, 16.4100
  Pegel cm:    normal 300 / Warnung 500 / kritisch 650
  Abfluss:     normal 1900 m³/s
  aktiv:       ja, Status ONLINE, Warnstufe NORMAL

> python client/flood_client.py station ST-003
ST-003  Staatsbrücke Salzburg (Salzach)
  Position:    47.8017, 13.0464
  Pegel cm:    normal 250 / Warnung 290 / kritisch 340
  Abfluss:     normal 180 m³/s
  aktiv:       ja, Status ONLINE, Warnstufe NORMAL
```

## Messungen (GetLatestMeasurement, ListMeasurements)

Die Historie aus der Startphase hat eine Messung alle 10 Minuten, danach kommt alle 10 s eine neue.

```text
> python client/flood_client.py latest ST-002
Station  Zeitpunkt                Pegel cm  Abfluss m³/s  Regen mm/h  Akku %  Status       Warnstufe
ST-002   2026-12-14 18:31:40 UTC     329.3        2205.2         7.5      75  ONLINE       NORMAL
(1 Messung)

> python client/flood_client.py history ST-001 --from 2026-12-14T17:51:00Z --to 2026-12-14T18:21:00Z
Station  Zeitpunkt                Pegel cm  Abfluss m³/s  Regen mm/h  Akku %  Status       Warnstufe
ST-001   2026-12-14 18:20:00 UTC     364.8        1603.0         0.0      74  ONLINE       NORMAL
ST-001   2026-12-14 18:10:00 UTC     367.0        1618.4         0.0      75  ONLINE       NORMAL
ST-001   2026-12-14 18:00:00 UTC     367.1        1618.9         0.0      76  ONLINE       NORMAL
(3 Messungen)

> python client/flood_client.py history ST-003 --limit 3 --warning-level NORMAL
Station  Zeitpunkt                Pegel cm  Abfluss m³/s  Regen mm/h  Akku %  Status       Warnstufe
ST-003   2026-12-14 18:31:40 UTC     248.0         177.7         0.0      73  ONLINE       NORMAL
ST-003   2026-12-14 18:31:30 UTC     247.0         176.6         0.0      73  ONLINE       NORMAL
ST-003   2026-12-14 18:31:20 UTC     247.3         176.9         0.0      74  ONLINE       NORMAL
(3 Messungen)
```

## Fehlerfälle

`alerts --warning-level NORMAL` lehnt schon der Client ab. Der Server würde mit `INVALID_ARGUMENT` antworten (Test `listAlerts`).

```text
> python client/flood_client.py station ST-999
Fehler NOT_FOUND: Station ST-999 wurde nicht gefunden

> python client/flood_client.py latest ""
Fehler INVALID_ARGUMENT: Feld 'station_id' fehlt oder ist leer

> python client/flood_client.py history ST-001 --limit 5000
Fehler INVALID_ARGUMENT: Ungültiges limit: 5000 (erlaubt: 1 bis 1000)

> python client/flood_client.py history ST-001 --from 2026-12-14T18:21:00Z --to 2026-12-14T17:51:00Z
Fehler INVALID_ARGUMENT: Ungültiger Zeitraum: 'from' liegt nach 'to'

> python client/flood_client.py alerts --warning-level NORMAL
usage: flood_client.py alerts [-h] [--river RIVER]
                              [--warning-level {WARNING,CRITICAL}]
flood_client.py alerts: error: argument --warning-level: invalid choice: 'NORMAL' (choose from WARNING, CRITICAL)

> python client/flood_client.py --target localhost:9999 stations
Fehler UNAVAILABLE: Server nicht erreichbar - läuft er und stimmt --target?
```

## Live-Abo (SubscribeMeasurements)

Nach 3 Messungen bricht der Client das Abo ab. Das zweite Abo endet durch die Deadline (ST-004 war gerade nicht kritisch).

```text
> python client/flood_client.py subscribe ST-001 --count 3
Abo für ST-001 gestartet (Ende mit Strg+C) ...
Station  Zeitpunkt                Pegel cm  Abfluss m³/s  Regen mm/h  Akku %  Status       Warnstufe
ST-001   2026-12-14 18:31:50 UTC     392.6        1802.8         4.9      70  ONLINE       NORMAL
ST-001   2026-12-14 18:32:00 UTC     393.5        1809.2         3.4      69  ONLINE       NORMAL
ST-001   2026-12-14 18:32:10 UTC     392.8        1803.8         2.4      69  ONLINE       NORMAL
Abo beendet nach 3 Messungen (der Server läuft weiter).

> python client/flood_client.py subscribe ST-004 --warning-level CRITICAL --deadline 5
Abo für ST-004 gestartet (Ende mit Strg+C) ...
Station  Zeitpunkt                Pegel cm  Abfluss m³/s  Regen mm/h  Akku %  Status       Warnstufe
Deadline von 5.0 s erreicht.
Abo beendet nach 0 Messungen (der Server läuft weiter).
```

## Warnungen (Server mit viel Starkregen)

Normalerweise gibt es selten Warnungen. Für die Vorführung wurde der Server mit
`.\gradlew.bat bootRun --args="--simulation.heavy-rain-probability=0.3 --simulation.interval=3000"` gestartet.

```text
> python client/flood_client.py alerts
CRITICAL  Staatsbrücke Salzburg (Salzach)
  ST-003   2026-12-14 18:34:16 UTC     531.6         601.8        38.8      74  ONLINE       CRITICAL
CRITICAL  Innbrücke Innsbruck (Inn)
  ST-004   2026-12-14 18:34:16 UTC     535.0         663.2        49.3      61  ONLINE       CRITICAL
WARNING   Donaubrücke Linz (Donau)
  ST-001   2026-12-14 18:34:16 UTC     619.8        3743.0         4.5      62  ONLINE       WARNING
WARNING   Reichsbrücke Wien (Donau)
  ST-002   2026-12-14 18:34:16 UTC     537.0        4823.3        36.0      77  ONLINE       WARNING

> python client/flood_client.py subscribe ST-003 --warning-level CRITICAL --count 2
Abo für ST-003 gestartet (Ende mit Strg+C) ...
Station  Zeitpunkt                Pegel cm  Abfluss m³/s  Regen mm/h  Akku %  Status       Warnstufe
ST-003   2026-12-14 18:34:28 UTC     508.4         560.4         9.3      73  ONLINE       CRITICAL
ST-003   2026-12-14 18:34:31 UTC     498.2         542.5         6.5      73  ONLINE       CRITICAL
Abo beendet nach 2 Messungen (der Server läuft weiter).
```

## Server wird während eines Abos beendet

```text
> python client/flood_client.py subscribe ST-001
Abo für ST-001 gestartet (Ende mit Strg+C) ...
Station  Zeitpunkt                Pegel cm  Abfluss m³/s  Regen mm/h  Akku %  Status       Warnstufe
ST-001   2026-12-14 18:34:34 UTC     629.9        3840.9        25.3      60  ONLINE       WARNING
Fehler UNAVAILABLE: Server nicht erreichbar - läuft er und stimmt --target?
```

## Aufräumen am Server

Server-Log beim Abo mit `--count 3` und bei einem Client, dessen Prozess hart beendet wurde (ST-002):

```text
INFO ... c.e.f.grpc.MeasurementSubscription : Abo für ST-001 gestartet, aktive Abos: 1
INFO ... c.e.f.grpc.MeasurementSubscription : Abo für ST-001 beendet, aktive Abos: 0
INFO ... c.e.f.grpc.MeasurementSubscription : Abo für ST-002 gestartet, aktive Abos: 1
INFO ... c.e.f.grpc.MeasurementSubscription : Abo für ST-002 beendet, aktive Abos: 0
```

## Abwärtskompatible Vertragsänderung

Ein Client mit den **alten** Python-Stubs (v1.0, ohne `mean_flow_rate`) ruft den **neuen** Server (v1.1) auf:

```text
> python old_client_check.py old_stubs
alter Client kennt mean_flow_rate: False
Antwort: ST-001 Donaubrücke Linz Warnwert 550.0
unbekannte Felder werden ignoriert -> Aufruf funktioniert

> python client/flood_client.py station ST-001        (neuer Client)
ST-001  Donaubrücke Linz (Donau)
  Position:    48.3069, 14.2858
  Pegel cm:    normal 350 / Warnung 550 / kritisch 700
  Abfluss:     normal 1500 m³/s
  aktiv:       ja, Status ONLINE, Warnstufe NORMAL
```

## Server Reflection

Abfrage der Reflection mit `grpcio-reflection` (Python). grpcurl und Postman benutzen dieselbe Schnittstelle:

```text
Services: ['grpc.reflection.v1alpha.ServerReflection', 'grpc.reflection.v1.ServerReflection', 'floodmonitor.v1.FloodMonitorService']
Methoden: ['ListStations', 'GetStation', 'GetLatestMeasurement', 'ListMeasurements', 'ListAlerts', 'SubscribeMeasurements']
```

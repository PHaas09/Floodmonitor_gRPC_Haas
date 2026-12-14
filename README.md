# FloodMonitor gRPC – Hochwasser-Frühwarnsystem (DEZSYS_GK72_FLOODMONITOR_GRPC)

Erweiterung des REST-Projekts aus GK7.1 ([Floodmonitor_Haas](https://github.com/PHaas09/Floodmonitor_Haas))
um eine **gRPC-Schnittstelle**. Simulation, Repositories und Warnstufen-Berechnung werden wiederverwendet,
nur die Kommunikation kommt neu dazu. Ein **Python-Client** ruft Stationen, Messungen und Warnungen
über generierte Stubs ab und kann neue Messungen **live per Server-Streaming** abonnieren.

| Dokument | Inhalt |
|---|---|
| [`src/main/proto/flood_monitor.proto`](src/main/proto/flood_monitor.proto) | gRPC-Vertrag (`floodmonitor.v1`) |
| [`docs/CHEATSHEET.md`](docs/CHEATSHEET.md) | Antworten auf die Fragen mit Quellen |
| [`docs/KONSOLE.md`](docs/KONSOLE.md) | Konsolen-Mitschnitte der Client-Aufrufe |
| [`docs/PROTOKOLL.md`](docs/PROTOKOLL.md) | Arbeitsschritte, Probleme und Reflexion |
| [`docs/KI-PROMPTS.md`](docs/KI-PROMPTS.md) | verwendete KI-Prompts |

## Voraussetzungen

- JDK 17 oder neuer (getestet mit JDK 25). Gradle muss nicht installiert sein, der Wrapper lädt es.
- Python 3.10 oder neuer (getestet mit 3.12) mit `grpcio` und `grpcio-tools`

## Starten

### Server (REST und gRPC)

```powershell
.\gradlew.bat bootRun          # Windows
./gradlew bootRun              # Linux / macOS
```

Der Server startet die Simulation, die REST-API auf Port **8080** und den gRPC-Server auf Port **9090**.
Im Log steht dann `gRPC-Server läuft auf 0.0.0.0:9090`.

### Python-Client

```powershell
pip install -r client/requirements.txt
python client/flood_client.py demo             # zeigt alle Aufrufe nacheinander
```

Beim ersten Start erzeugt der Client die Python-Stubs (`client/generated/`) automatisch aus der
`.proto`-Datei. Man muss `protoc` also nicht selbst aufrufen.

| Befehl | Aufruf |
|---|---|
| `stations [--river Donau] [--active true\|false] [--warning-level WARNING]` | `ListStations` |
| `station ST-001` | `GetStation` |
| `latest ST-001` | `GetLatestMeasurement` |
| `history ST-001 [--from 2026-12-14T08:00:00Z] [--to ...] [--limit 20] [--warning-level CRITICAL]` | `ListMeasurements` |
| `alerts [--river Salzach] [--warning-level CRITICAL]` | `ListAlerts` |
| `subscribe ST-001 [--warning-level CRITICAL] [--count 5] [--deadline 30]` | `SubscribeMeasurements` (Stream) |
| `demo` | alle Unary-Aufrufe auf einem Channel, Fehlerfälle und ein kurzes Abo |

Globale Optionen: `--target host:port` (Standard `localhost:9090`, oder Umgebungsvariable
`FLOODMONITOR_GRPC_TARGET`) und `--timeout` (Deadline für Unary-Aufrufe, Standard 5 s).
Ein Abo endet mit **Strg+C**, nach `--count` Messungen oder nach `--deadline` Sekunden. Der Server läuft weiter.

### Tests

```powershell
.\gradlew.bat clean build      # generiert den Protobuf-/gRPC-Code, kompiliert und testet
```

## Konfiguration

Alle Werte stehen in `src/main/resources/application.properties` und lassen sich beim Start überschreiben,
z.B. `.\gradlew.bat bootRun --args="--grpc.server.port=9191 --simulation.interval=2000"`
oder über Umgebungsvariablen (`GRPC_SERVER_PORT=9191`).

| Eigenschaft | Standard | Bedeutung |
|---|---|---|
| `grpc.server.address` | `0.0.0.0` | Adresse, auf der der gRPC-Server lauscht |
| `grpc.server.port` | `9090` | gRPC-Port |
| `grpc.server.enabled` | `true` | in den Tests `false` (dort läuft ein In-Process-Server) |
| `grpc.subscription.queue-capacity` | `100` | max. wartende Messungen pro Abo (siehe Slow-Client) |
| `simulation.interval` | `10000` | ms zwischen zwei simulierten Messungen |
| `simulation.history-hours` | `12` | Messhistorie, die beim Start erzeugt wird |
| `simulation.heavy-rain-probability` | `0.02` | Starkregen-Wahrscheinlichkeit pro Messung (für die Vorführung von Warnungen z.B. `0.3`) |

Es gibt keine Zugangsdaten für gRPC. Das REST-Passwort aus GK7.1 ist nur ein Entwicklungs-Standard
und wird mit `FLOODMONITOR_PASSWORD` überschrieben.

## Architektur

Einfacher Gradle-Build mit klar getrennten Paketen (`com.example.floodmonitor.*`):

| Schicht | Paket / Ordner | Inhalt |
|---|---|---|
| Domain-Modell | `model` | `Station`, `Location`, `Measurement`, `WarningLevel`, `StationStatus` (unverändert aus GK7.1) |
| Repository | `repository` | Stationen und Messungen im Arbeitsspeicher (thread-sicher, `synchronized`) |
| Service | `service` | `StationService`, `MeasurementService`, `WarningLevelCalculator`, `SimulationService`, `MeasurementBroadcaster` |
| gRPC-Vertrag | `src/main/proto`, generiert: `grpc.v1` | `flood_monitor.proto`, daraus beim Build Java-Nachrichten und Stubs |
| Mapper | `mapper` | `GrpcMapper`: Domain ↔ Protobuf |
| gRPC-Implementierung | `grpc` | `FloodMonitorGrpcService`, `MeasurementSubscription` (Stream), `GrpcServer` (Start/Stopp) |
| Fehlerbehandlung | `exception` | `GrpcExceptionInterceptor` (gRPC), `GlobalExceptionHandler` (REST) |
| REST (aus GK7.1) | `controller`, `dto` | bleibt parallel verfügbar |
| Client | `client/` | `flood_client.py` |

```
Python-Client ──gRPC/HTTP2:9090──> GrpcExceptionInterceptor ─> FloodMonitorGrpcService ─┐
Browser/curl ───REST/HTTP:8080───> FloodMonitorController ─────────────────────────────┤
                                                                                         v
                     SimulationService ──save()──> MeasurementService / StationService ──> Repositories
                                                        │
                                                        └─publish()─> MeasurementBroadcaster ─> MeasurementSubscription (je Abo)
```

- Die gRPC-Klasse prüft nur die Eingaben, ruft die **gleichen Services wie REST** auf und wandelt mit dem Mapper um.
  REST und gRPC teilen sich also Logik und Daten.
- Es gibt **einen** Simulator (`@Scheduled`). Ein neues Abo meldet sich nur beim `MeasurementBroadcaster` an und
  startet keine eigene Simulation. Alle Clients sehen dieselben Messungen.
- Der gRPC-Server ist ein `SmartLifecycle`-Bean: Spring Boot startet ihn nach dem Kontext und stoppt ihn beim Beenden.
  Dafür wird kein zusätzliches Starter-Projekt gebraucht.

### Code-Generierung

Das Gradle-Plugin `com.google.protobuf` lädt `protoc` und `protoc-gen-grpc-java` als Maven-Artefakte und
erzeugt bei jedem Build aus `src/main/proto` die Klassen in `build/generated/sources/proto/main`.
Generierter Code liegt nicht im Repository. Ein frischer Checkout baut mit `.\gradlew.bat clean build`.

## Datenmodell

**Station** (`floodmonitor.v1.Station`): `id`, `name`, `river`, `location` (`latitude`, `longitude`),
`normal_water_level`, `warning_water_level`, `critical_water_level` (cm), `is_active`, `status`,
`current_warning_level`, seit v1.1 `mean_flow_rate` (m³/s)

**Measurement** (`floodmonitor.v1.Measurement`):

| Feld | Typ | Einheit |
|---|---|---|
| `station_id` | string | – |
| `timestamp` | `google.protobuf.Timestamp` | UTC, Nanosekunden genau |
| `water_level` | double | cm |
| `flow_rate` | double | m³/s |
| `rainfall` | double | mm/h (letzte Stunde) |
| `temperature` | double | °C |
| `battery_level` | int32 | % |
| `status` | `StationStatus` | – |
| `warning_level` | `WarningLevel` | vom Server berechnet |

| ID | Name | Fluss | Normal / Warnung / Kritisch (cm) | aktiv |
|---|---|---|---|---|
| ST-001 | Donaubrücke Linz | Donau | 350 / 550 / 700 | ja |
| ST-002 | Reichsbrücke Wien | Donau | 300 / 500 / 650 | ja |
| ST-003 | Staatsbrücke Salzburg | Salzach | 250 / 290 / 340 | ja |
| ST-004 | Innbrücke Innsbruck | Inn | 220 / 260 / 310 | ja |
| ST-005 | Hauptbrücke Graz | Mur | 200 / 300 / 380 | nein |

## gRPC-Vertrag

Datei `src/main/proto/flood_monitor.proto`: `proto3`, Paket `floodmonitor.v1`,
`java_package = com.example.floodmonitor.grpc.v1`, `java_multiple_files = true`.

| RPC | Art | Filter / Parameter |
|---|---|---|
| `ListStations` | Unary | `river`, `is_active`, `warning_level` (alle optional) |
| `GetStation` | Unary | `station_id` (Pflicht) |
| `GetLatestMeasurement` | Unary | `station_id` (Pflicht) |
| `ListMeasurements` | Unary | `station_id` (Pflicht), `from_time`, `to_time`, `limit`, `warning_level` |
| `ListAlerts` | Unary | `river`, `warning_level` (nur `WARNING` oder `CRITICAL`) |
| `SubscribeMeasurements` | Server-Streaming | `station_id` (Pflicht), `warning_level` (optional) |

**Feld-Presence:** Wo „nicht angegeben“ etwas anderes bedeutet als der Standardwert, ist das Feld `optional`
oder eine Nachricht:

- `optional bool is_active`: nicht gesetzt = alle Stationen, `false` = nur inaktive
- `optional int32 limit`: nicht gesetzt = 100, `0` = ungültig
- `optional string river`: nicht gesetzt = alle Flüsse, `""` = ungültig
- `from_time` / `to_time` sind `Timestamp`-Nachrichten und haben dadurch immer Presence (`hasFromTime()`)
- Enums brauchen kein `optional`: `WARNING_LEVEL_UNSPECIFIED` (0) bedeutet „nicht filtern“

`from` und `to` heißen im Vertrag `from_time` und `to_time`, weil `from` in Python ein Schlüsselwort ist.

**Alert** = die letzte Messung einer Station, wenn ihre Warnstufe `WARNING` oder `CRITICAL` ist und sie nicht
veraltet ist (`station_name`, `river`, `measurement`). `CRITICAL` kommt zuerst.

## Mapping- und Enum-Konventionen

- Domain-Klassen (`model`) und generierte Klassen (`grpc.v1`) sind getrennt und heißen gleich. Umgewandelt wird nur
  im `GrpcMapper`, die Services kennen kein Protobuf.
- Enum-Werte im Vertrag haben ein Präfix und einen expliziten Nullwert:
  `NORMAL` ↔ `WARNING_LEVEL_NORMAL`, `ONLINE` ↔ `STATION_STATUS_ONLINE` usw.
- `*_UNSPECIFIED` (0) ↔ `null` in Java: „kein Wert angegeben“. Das ist etwas anderes als `WARNING_LEVEL_UNKNOWN`,
  denn UNKNOWN ist ein echter Zustand (keine aktuelle, gültige Messung).
- Unbekannte Enum-Zahlen (`UNRECOGNIZED`, z.B. von einem neueren Client) → `INVALID_ARGUMENT`.
- `Instant` ↔ `google.protobuf.Timestamp` (Sekunden und Nanosekunden, verlustfrei). Ungültige Timestamps
  (Nanos außerhalb 0–999 999 999, Jahr außerhalb 1–9999) → `INVALID_ARGUMENT`.
- Feldnamen im Vertrag in `snake_case` (Protobuf-Style), in Java/Python werden daraus `getStationId()` bzw. `station_id`.

## Simulation und Warnregeln

Die Simulation aus GK7.1 wird unverändert wiederverwendet (`SimulationService`). Alle `simulation.interval` ms
bekommt jede aktive Station eine neue Messung, die auf der vorherigen aufbaut:

1. **Regen** geht pro Messung auf 70 % zurück, unter 0,5 mm/h hört er auf. Mit 2 % Wahrscheinlichkeit beginnt
   Starkregen (+15 bis +40 mm/h).
2. **Wasserstand**: `neu = alt + Regen · 0,5 − (alt − Normalwert) · 0,05 + Rauschen`, höchstens ±15 cm pro Messung, nie negativ.
3. **Durchfluss**: `meanFlowRate · (Wasserstand / Normalwert)^1,6`
4. **Akku** sinkt langsam (0–100 %). Bei ≤ 10 % → `MAINTENANCE`, wird geladen, ab 80 % wieder `ONLINE`.
5. Deaktivierte oder `OFFLINE`-Stationen bekommen keine Messungen.

Neu ist nur `MeasurementService.save()`: Nach dem Speichern wird die Messung an den `MeasurementBroadcaster`
übergeben, der sie an alle laufenden Abos verteilt.

| Bedingung | Warnstufe |
|---|---|
| Wasserstand < Warnwert | `NORMAL` |
| Warnwert ≤ Wasserstand < kritischer Wert | `WARNING` |
| Wasserstand ≥ kritischer Wert | `CRITICAL` |
| keine Messung, ungültiger Wert, Station inaktiv/offline oder Messung **veraltet** | `UNKNOWN` |

**Veraltet** ist eine Messung, die älter als **5 Minuten** ist (genau 5 Minuten gilt noch als aktuell). Bei einem
Intervall von 10 s sind das 30 fehlende Messungen. Die Warnstufe berechnet nur der Server, ein Client kann sie
nicht setzen (Anfragen haben kein Feld dafür). Zusätzliche Regeln für Regen oder Anstieg gibt es nicht.
Die Grenzen werden in `WarningLevelCalculatorTest` (mit fester Uhr) und `FloodMonitorGrpcTest` getestet.

## Fehlerbehandlung

Fehler werden in den Services als Exception geworfen und im **`GrpcExceptionInterceptor`** zentral in einen
gRPC-Status umgewandelt (Gegenstück zum `GlobalExceptionHandler` bei REST). Der Client bekommt nur eine kurze
Beschreibung, Stacktraces landen nur im Server-Log.

| Situation | Status |
|---|---|
| Erfolg | `OK` |
| fehlende `station_id`, `from_time` nach `to_time`, `limit` nicht in 1–1000, leerer `river`, ungültige Warnstufe | `INVALID_ARGUMENT` |
| Station unbekannt, noch keine Messung | `NOT_FOUND` |
| Deadline des Clients abgelaufen | `DEADLINE_EXCEEDED` (setzt gRPC selbst) |
| Client bricht ab | `CANCELLED` (setzt gRPC selbst) |
| Server nicht erreichbar oder fährt herunter | `UNAVAILABLE` |
| Abo-Client zu langsam | `RESOURCE_EXHAUSTED` |
| unerwarteter Fehler | `INTERNAL` („Interner Serverfehler“) |

Authentifizierung ist für gRPC nicht umgesetzt (optional), deshalb gibt es kein `UNAUTHENTICATED`/`PERMISSION_DENIED`.

## Deadlines, Abbruch und Aufräumen

- **Deadlines:** Jeder Unary-Aufruf des Python-Clients hat eine Deadline (`--timeout`, Standard 5 s). Das Abo hat
  optional eine Deadline (`--deadline`) und kann jederzeit abgebrochen werden (Strg+C, `--count`).
- **Abbruch:** Bricht der Client ab oder läuft seine Deadline ab, ruft gRPC am Server den `onCancelHandler` auf.
  Die `MeasurementSubscription` meldet sich dann beim Broadcaster ab und leert ihre Queue. Das gilt auch, wenn der
  Client-Prozess einfach beendet wird (Verbindung weg). Im Server-Log steht dann
  `Abo für ST-001 beendet, aktive Abos: 0`.
- **Regeln beim Streamen:** Erst wird die Anfrage geprüft, dann das Abo angemeldet. Fehler kommen also, bevor etwas
  gesendet wird. Es gibt nur neue Messungen, keine Historie. Nach dem Ende (`closed`) wird nie mehr `onNext()`
  aufgerufen, und es gibt entweder `onError()` oder gar nichts (bei Abbruch hat gRPC den Aufruf schon beendet).
  Alle Methoden sind `synchronized`, damit der Simulations-Thread und die gRPC-Threads den Observer nie gleichzeitig benutzen.
- **Slow-Client-Strategie:** Gesendet wird nur, solange `isReady()` true ist (HTTP/2-Flusskontrolle). Sonst kommt
  die Messung in eine **begrenzte Queue** (`grpc.subscription.queue-capacity`, Standard 100). Wird der Client wieder
  bereit, leert der `onReadyHandler` die Queue. Ist sie voll, wird das Abo mit `RESOURCE_EXHAUSTED` beendet. So
  puffert der Server nie unbegrenzt.
- **Server-Stopp:** `shutdown()` nimmt keine neuen Aufrufe mehr an. Laufende Streams enden nie von selbst, deshalb
  wird nach 2 s `shutdownNow()` aufgerufen, und die Clients bekommen `UNAVAILABLE`.
- **Client:** Pro Programmlauf gibt es einen Channel, der für alle Aufrufe wiederverwendet wird. Er wird mit
  `with ... as channel` (bzw. `async with`) beim Beenden sauber geschlossen.

## Beispiele

Vollständige Mitschnitte stehen in [`docs/KONSOLE.md`](docs/KONSOLE.md).

```text
> python client/flood_client.py history ST-001 --limit 3
Station  Zeitpunkt                Pegel cm  Abfluss m³/s  Regen mm/h  Akku %  Status       Warnstufe
ST-001   2026-12-14 18:25:09 UTC     356.1        1542.2         0.0      80  ONLINE       NORMAL
ST-001   2026-12-14 18:25:07 UTC     356.5        1544.7         0.0      80  ONLINE       NORMAL
ST-001   2026-12-14 18:25:05 UTC     356.0        1541.5         0.0      80  ONLINE       NORMAL
(3 Messungen)

> python client/flood_client.py subscribe ST-001 --count 3
Abo für ST-001 gestartet (Ende mit Strg+C) ...
Station  Zeitpunkt                Pegel cm  Abfluss m³/s  Regen mm/h  Akku %  Status       Warnstufe
ST-001   2026-12-14 18:25:19 UTC     356.8        1547.2         0.0      79  ONLINE       NORMAL
ST-001   2026-12-14 18:25:21 UTC     354.9        1533.4         0.0      78  ONLINE       NORMAL
ST-001   2026-12-14 18:25:23 UTC     355.8        1540.2         0.0      78  ONLINE       NORMAL
Abo beendet nach 3 Messungen (der Server läuft weiter).

> python client/flood_client.py station ST-999
Fehler NOT_FOUND: Station ST-999 wurde nicht gefunden
```

### Inspektion mit grpcurl oder Postman

Der Server bietet **Server Reflection** an (v1 und v1alpha). Tools wie `grpcurl` oder Postman können die Services
deshalb ohne `.proto`-Datei anzeigen und aufrufen. Geprüft wurde die Reflection mit `grpcio-reflection`
(Ausgabe in `docs/KONSOLE.md`). grpcurl muss extra installiert werden
([github.com/fullstorydev/grpcurl](https://github.com/fullstorydev/grpcurl)):

```bash
grpcurl -plaintext localhost:9090 list
grpcurl -plaintext localhost:9090 describe floodmonitor.v1.FloodMonitorService
grpcurl -plaintext -d '{"station_id": "ST-001"}' localhost:9090 floodmonitor.v1.FloodMonitorService/GetLatestMeasurement
```

In Postman: *New → gRPC*, URL `localhost:9090`, „Using server reflection“ wählen.

## Abwärtskompatible Vertragsänderung

In Version 1.1 bekam `Station` das neue Feld `double mean_flow_rate = 11;` (Commit „Vertrag v1.1“).
Das ist abwärtskompatibel, weil

- keine bestehende Feldnummer geändert oder wiederverwendet wurde,
- ein alter Client das unbekannte Feld 11 einfach überliest,
- ein neuer Client von einem alten Server den Standardwert `0` bekommt.

Nachgewiesen wird das in `ContractCompatibilityTest`: Mit `src/test/proto/station_v1_0.proto` (die Station
**vor** der Änderung) wird geprüft, dass beide Versionen die Bytes der jeweils anderen lesen können.
Außerdem wurde ein Python-Client mit den alten v1.0-Stubs gegen den neuen Server getestet (siehe `docs/KONSOLE.md`).

**Nicht** kompatibel wären z.B.: Feldnummer oder Typ ändern, ein Feld löschen und die Nummer neu vergeben
(dafür `reserved`), Enum-Werte umnummerieren, ein RPC umbenennen. Solche Änderungen kämen in ein neues Paket `floodmonitor.v2`.

## Vergleich mit der REST-Implementierung (GK7.1)

| | REST (GK7.1) | gRPC (GK7.2) |
|---|---|---|
| Vertrag | OpenAPI, aus dem Code erzeugt (springdoc) | `.proto`, daraus wird der Code erzeugt (Contract First) |
| Datenformat | JSON oder XML (Text, `Accept`-Header) | Protocol Buffers (binär) |
| Transport | HTTP/1.1, Ressourcen + Verben (`GET /stations/{id}`) | HTTP/2, Methodenaufrufe (`GetStation`) |
| Client | `curl`, Browser, `fetch` – keine Generierung nötig | generierte Stubs (Java, Python, …), typisiert |
| Live-Daten | Webclient fragt alle 10 s neu an (Polling) | Server-Streaming: Server schickt jede neue Messung sofort |
| Fehler | HTTP-Status + `ApiError`-JSON | gRPC-Status + Beschreibung |
| Leere/fehlende Werte | `null` bzw. Parameter weglassen | `optional`/Presence, `*_UNSPECIFIED` |
| Zeit | ISO-8601-String | `google.protobuf.Timestamp` |
| Browser | direkt nutzbar | braucht gRPC-Web + Proxy |
| Debuggen | Text im Browser lesbar | braucht Tools (grpcurl, Postman, Reflection) |

Für dieses Projekt passt gRPC besser zum **Live-Abo** (keine unnötigen Abfragen, eine offene HTTP/2-Verbindung)
und zur typisierten Anbindung des Python-Clients. Für den Webclient und schnelles Testen mit `curl` bleibt REST
praktischer. Beide Schnittstellen laufen deshalb parallel und nutzen dieselben Services und Daten.
Die Geschwindigkeit wurde nicht gemessen. Bei so kleinen Datenmengen und lokalem Netz ist der Unterschied
kaum spürbar (siehe Frage 13 im Cheatsheet).

## Tests

`.\gradlew.bat clean build` führt 48 Tests aus. Die gRPC-Tests laufen über einen **In-Process-Server** und die
**generierten Stubs** (blockierend und asynchron), die Simulation ist ausgeschaltet, Messungen werden gezielt angelegt.

| Anforderung | Test |
|---|---|
| alle Stationen | `FloodMonitorGrpcTest.listAllStations` |
| bestehende Station | `getExistingStation` |
| unbekannte Station → `NOT_FOUND` | `unknownStationIsNotFound` |
| letzte Messung | `getLatestMeasurement` |
| Zeitraum-Filter | `filterMeasurementsByPeriod` |
| `from` nach `to` → `INVALID_ARGUMENT` | `fromAfterToIsInvalid` |
| `is_active` weggelassen ≠ `false` | `omittedIsActiveDiffersFromFalse` |
| NORMAL/WARNING/CRITICAL mit Grenzen | `warningLevelsIncludingBoundaries`, `WarningLevelCalculatorTest` |
| Standard-Limit, ungültiges Limit | `defaultLimitAndAllowedRange` |
| leere Liste ohne Treffer | `noMatchingMeasurementsGiveEmptyList` |
| mehrere neue Messungen im Abo | `subscriptionDeliversNewMeasurements` |
| andere Stationen/Warnstufen ausgefiltert | `subscriptionFiltersStationAndWarningLevel` |
| Abo nach Abbruch entfernt | `cancelRemovesSubscription` |
| `DEADLINE_EXCEEDED` bei verzögerter Anfrage | `delayedRequestExceedsDeadline`, `subscriptionEndsWithDeadline` |
| Zeitstempel und Enums beim Mapping | `GrpcMapperTest` |
| zusätzlich | Warnungen (`listAlerts`), langsamer Client (`slowClientIsDisconnected`), Vertragsänderung (`ContractCompatibilityTest`), REST-Tests aus GK7.1 |

## Quellen

Siehe [`docs/CHEATSHEET.md`](docs/CHEATSHEET.md#quellen).

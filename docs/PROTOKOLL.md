# Protokoll – Arbeitsschritte, Probleme und Reflexion

## 1. Aufgabe und Quellen lesen

- Aufgabenstellung GK7.2 auf Moodle, HelloWorld-Beispiel [DEZSYS_GK_HELLOWORLD_GRPC](https://github.com/ThomasMicheler/DEZSYS_GK_HELLOWORLD_GRPC)
  (Gradle-Plugin `com.google.protobuf`, Server mit `ServerBuilder`, Python-Client mit `grpc_tools.protoc`)
- Folien T7.3.2 „Technologien“ (RPC, Stubs, Marshalling) und T7.3.5 „REST & JSON“ für den Vergleich
- gRPC- und Protobuf-Dokumentation (siehe Quellen im Cheatsheet)

## 2. Projekt anlegen

- Ausgangsbasis: das REST-Projekt aus GK7.1 (`Floodmonitor_Haas`) in ein neues Repository kopiert, erster Commit
  ohne Änderungen. REST bleibt parallel verfügbar.
- **Problem:** Der Gradle-Wrapper 8.14.3 läuft nicht mit JDK 25 (wird erst ab Gradle 9.1 unterstützt).
  **Lösung:** Wrapper auf Gradle 9.7.1, Spring Boot auf 3.5.16 (unterstützt Gradle 9), `options.release = 17`,
  damit der Code weiterhin auf JDK 17 läuft. Danach liefen die REST-Tests aus GK7.1 wieder.

## 3. Code-Generierung im Build

- `build.gradle`: Plugin `com.google.protobuf` 0.9.6, `protoc` 3.25.9 und `protoc-gen-grpc-java` 1.86.0 als
  Maven-Artefakte, Abhängigkeiten `grpc-netty-shaded`, `grpc-protobuf`, `grpc-stub`, `grpc-services`, für Tests `grpc-inprocess`.
- Die generierten Klassen liegen in `build/generated/sources/proto/main/java` und `.../grpc`. Gesucht wurde
  zuerst in `build/generated/source/proto` (ohne „s“), wo ältere Plugin-Versionen sie ablegen.
- `protoc` muss nicht installiert sein. Ein frischer Checkout baut mit `.\gradlew.bat clean build`.

## 4. Vertrag `flood_monitor.proto`

- Paket `floodmonitor.v1`, Enums mit Präfix und `*_UNSPECIFIED = 0`, `google.protobuf.Timestamp` für Zeiten
- Presence: `optional bool is_active`, `optional int32 limit`, `optional string river`
- **Problem:** `from` ist in Python ein Schlüsselwort (`request.from` geht nicht).
  **Lösung:** Felder heißen `from_time` und `to_time`.

## 5. Services wiederverwenden

- `StationService` und `MeasurementService` bekamen typisierte Überladungen (Instant, WarningLevel statt Strings).
  Die String-Versionen für REST rufen diese auf, so gibt es die Logik nur einmal.
- **Problem:** Nach der Überladung war `getStations(river, null, null)` mehrdeutig (Compilerfehler).
  **Lösung:** `(WarningLevel) null`.
- `getAlertMeasurements()` liefert die letzte Messung jeder Station mit WARNING/CRITICAL. REST baut daraus weiter
  sein `Alert`-DTO, gRPC seine `Alert`-Nachricht.
- `MeasurementBroadcaster`: `MeasurementService.save()` verteilt jede neue Messung an alle Abos. Die Simulation
  wurde nicht verändert.
- `WarningLevelCalculator` bekommt eine `Clock`, damit das Veralten nach 5 Minuten mit fester Zeit getestet werden kann.
- Die Felder `status` und `currentWarningLevel` der Station sind jetzt `volatile`, weil Simulations-Thread und
  gRPC-Threads gleichzeitig darauf zugreifen.

## 6. gRPC-Service, Mapper, Fehlerbehandlung

- `GrpcMapper`: Domain ↔ Protobuf. **Problem:** Domain- und Protobuf-Klassen heißen gleich (`Station`, `Measurement`, …).
  **Lösung:** Im Mapper stehen die Domain-Klassen mit vollem Paketnamen, im Service wird `var` verwendet.
- `FloodMonitorGrpcService` prüft nur Eingaben und ruft die Services auf.
- `GrpcExceptionInterceptor`: fängt Exceptions in `onHalfClose()` (dort ruft gRPC bei Unary- und
  Server-Streaming-Methoden die Service-Methode auf) und schließt den Aufruf mit `INVALID_ARGUMENT`, `NOT_FOUND`
  oder `INTERNAL`.
- `GrpcServer` als `SmartLifecycle`: startet mit Spring Boot, Adresse und Port aus `application.properties`.

## 7. Server-Streaming

- `MeasurementSubscription` pro Abo: begrenzte Queue, Senden nur bei `isReady()`, `onReadyHandler` leert die Queue,
  `onCancelHandler` meldet ab, alle Methoden `synchronized`, Flag `closed` gegen `onNext()` nach dem Ende.
- Langsamer Client: Queue voll → `RESOURCE_EXHAUSTED`.
- Log-Ausgaben beim Starten und Beenden eines Abos, damit man das Aufräumen bei der Vorführung sieht.

## 8. Tests

- `FloodMonitorGrpcTest`: In-Process-Server mit Service + Interceptor, Aufrufe über die generierten Stubs.
  Simulation aus, Messungen werden im Test angelegt.
- Langsamer Client: Mit `disableAutoRequestWithInitial(0)` fordert der Test-Client keine Nachrichten an. Der Server
  ist dann nicht `ready`, die Queue (im Test Kapazität 3) läuft voll.
- Verzögerte Anfrage: Ein Test-Interceptor wartet 500 ms, der Client hat 100 ms Deadline → `DEADLINE_EXCEEDED`.
- **Problem:** Die REST-Tests aus GK7.1 haben ungewollt den echten gRPC-Server auf Port 9090 gestartet (im Log stand
  „gRPC-Server gestoppt“). Läuft parallel die Anwendung, würden die Tests scheitern.
  **Lösung:** `grpc.server.enabled=false` auch in `FloodMonitorApiTest`.

## 9. Python-Client

- `pip install grpcio grpcio-tools`. Der Client erzeugt die Stubs beim Start selbst mit `grpc_tools.protoc`, wenn
  sie fehlen oder die `.proto` neuer ist.
- **Problem:** `protoc` findet `google/protobuf/timestamp.proto` nicht.
  **Lösung:** Den `_proto`-Ordner aus dem Paket `grpc_tools` als zusätzlichen Include-Pfad angeben.
- Unary: blockierender Stub, ein Channel pro Programmlauf, `timeout=` als Deadline.
  Abo: `grpc.aio` (asynchroner Stub), Ende mit Strg+C, `--count` oder `--deadline`.
- **Problem:** Im `demo`-Befehl standen die Fehlermeldungen (stderr) an der falschen Stelle, wenn man die Ausgabe
  umleitet. **Lösung:** In der Demo werden Fehler auf stdout ausgegeben.
- Strg+C ließ sich aus der Git-Bash nicht simulieren (`timeout -s INT` erreicht ein Windows-Programm nicht).
  Getestet wurden `--count`, `--deadline` und ein hart beendeter Client-Prozess. In allen Fällen meldet das
  Server-Log „Abo … beendet, aktive Abos: 0“.

## 10. Vertragsänderung v1.1

- Neues Feld `Station.mean_flow_rate = 11`, Test `ContractCompatibilityTest` mit der alten Nachricht in
  `src/test/proto/station_v1_0.proto`.
- Zusätzlich wurde ein Python-Client mit den vorher erzeugten v1.0-Stubs gegen den neuen Server getestet. Er
  funktioniert weiter (siehe `KONSOLE.md`).

## 11. Inspektion und Vorführung

- Server Reflection (`ProtoReflectionServiceV1`) eingebaut. **Problem:** Der Python-Reflection-Client
  (`grpcio-reflection`) fragt nur die alte Version `v1alpha` ab und bekam `UNIMPLEMENTED`.
  **Lösung:** Beide Versionen registrieren.
- Neue Einstellung `simulation.heavy-rain-probability` (Standard 0.02). Mit 0.3 gibt es schnell Warnungen und man
  kann `alerts` vorführen.

## Reflexion

- Am meisten Arbeit war das **Streaming**, nicht die Unary-Aufrufe. Man muss an Threads (Simulation gegen
  gRPC-Threads), Abbruch, Deadlines und langsame Clients denken. In REST gab es diese Fragen nicht, weil jede
  Anfrage sofort fertig war.
- Weil die Logik in GK7.1 schon in Services getrennt war, musste für gRPC kaum etwas daran geändert werden. Neu war
  vor allem der Mapper.
- **Presence** war neu: In JSON ist ein fehlender Parameter einfach `null`, in proto3 braucht man dafür `optional`.
- Die Integrationstests mit dem In-Process-Server sind schnell und brauchen keinen freien Port.
- Offen bzw. nicht umgesetzt: Authentifizierung für gRPC, Client-/bidirektionales Streaming, gRPC-Web für den
  Browser und ein Benchmark REST gegen gRPC.

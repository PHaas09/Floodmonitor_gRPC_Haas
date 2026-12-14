# Cheatsheet gRPC – Antworten auf die Fragen

Quellenangaben in eckigen Klammern, Liste [unten](#quellen).

## 1. Was ist gRPC, und wie unterscheidet sich das Kommunikationsmodell von der REST-Schnittstelle aus GK7.1?

- **gRPC** ist ein Open-Source-Framework für **Remote Procedure Calls**. Der Client ruft eine Methode am Server auf,
  als wäre sie lokal [1][2]. Der Service wird in einer `.proto`-Datei beschrieben, und daraus werden Client-Stubs
  und Server-Basisklassen für viele Sprachen generiert (hier Java-Server, Python-Client) [1].
- Grundidee wie bei klassischem RPC (Folie 5 „Remote Procedure Call“ [21]): Der Client-Stub verpackt (marshalt) den
  Aufruf in eine Nachricht, diese geht übers Netz, und der Server-Stub packt sie aus und ruft die echte Methode auf.
- **Unterschiede zu REST** [21][22]:

| REST (GK7.1) | gRPC (GK7.2) |
|---|---|
| ressourcenorientiert: URIs + HTTP-Verben (`GET /api/v1/stations/ST-001`) | methodenorientiert: `GetStation(GetStationRequest)` |
| Vertrag optional (OpenAPI hier aus dem Code erzeugt) | Vertrag zuerst (`.proto`), Code wird daraus erzeugt |
| Text: JSON/XML, Format über `Accept`-Header | binär: Protocol Buffers |
| HTTP/1.1, eine Anfrage → eine Antwort | HTTP/2, zusätzlich Streaming in beide Richtungen |
| Live-Daten nur per Polling (Webclient alle 10 s) | Server-Streaming: `SubscribeMeasurements` |
| direkt mit Browser/curl nutzbar, HTTP-Caching | braucht generierte Stubs oder Tools, kein HTTP-Caching |

## 2. Welche Rolle spielt HTTP/2 bei gRPC?

HTTP/2 ist das **Transportprotokoll** von gRPC [3][4]:

- Jeder RPC ist ein **HTTP/2-Stream**: `POST /floodmonitor.v1.FloodMonitorService/GetStation`,
  `content-type: application/grpc`. Die Nachrichten werden längenpräfixiert im Body übertragen [3].
- **Multiplexing:** Viele gleichzeitige Aufrufe und Streams teilen sich **eine** TCP-Verbindung [4].
- **Binäres Framing und Header-Kompression (HPACK)** sparen Overhead [4].
- **Lange Streams** sind möglich (Server-Streaming, bidirektional), weil ein Stream offen bleiben und beliebig viele
  Nachrichten transportieren kann [4].
- **Flusskontrolle:** Ein Empfänger kann einen Sender bremsen. Das nutzt die Slow-Client-Strategie des Projekts
  über `isReady()` [15].
- **Trailer:** Status (`grpc-status`, `grpc-message`) wird am Ende des Streams in den HTTP/2-Trailern gesendet [3].
- Deadlines werden als Header `grpc-timeout` an den Server weitergegeben [3].

## 3. Was sind Protocol Buffers, und wozu dient eine `.proto`-Datei?

- **Protocol Buffers** sind ein sprach- und plattformneutrales Format, um strukturierte Daten zu **serialisieren**.
  Es ist binär, kompakt und schnell zu parsen und lässt sich erweitern, ohne alte Programme zu brechen [5].
- Eine **`.proto`-Datei** ist der **Vertrag**: Sie definiert Nachrichten (Felder mit Typ, Name und **Feldnummer**),
  Enums und Services mit ihren RPCs [6]. Der Compiler `protoc` erzeugt daraus Code für jede Sprache [5].
- Im Projekt: `src/main/proto/flood_monitor.proto` mit `syntax = "proto3"`, Paket `floodmonitor.v1`, Optionen für
  Java (`java_package`, `java_multiple_files`) und Import von `google/protobuf/timestamp.proto`.

## 4. Welche Teile des Java-Codes werden generiert, welche muss man selbst schreiben?

**Generiert** (beim Gradle-Build durch `protoc` + Plugin `protoc-gen-grpc-java`) [10][11]:

- für jede Nachricht und jedes Enum eine Klasse (`Station`, `ListStationsRequest`, `WarningLevel`, …) mit
  Builder, Gettern, `has…()` für Presence-Felder, `parseFrom()`/`toByteArray()`
- `FloodMonitorServiceGrpc` mit
  - `FloodMonitorServiceImplBase`: abstrakte Server-Basisklasse, jede Methode antwortet standardmäßig mit `UNIMPLEMENTED`
  - Client-Stubs: `FloodMonitorServiceStub` (asynchron), `…BlockingStub`, `…FutureStub`
  - `MethodDescriptor`s und `ServiceDescriptor`

**Selbst geschrieben:**

- Service-Implementierung (`FloodMonitorGrpcService extends …ImplBase`): Methoden überschreiben, Eingaben prüfen,
  `onNext()`/`onCompleted()` aufrufen
- Server starten/stoppen (`GrpcServer` mit `NettyServerBuilder`)
- Mapper Domain ↔ Protobuf, Fachlogik (Services), Fehlerbehandlung (Interceptor)
- Client: Channel öffnen, Stub erzeugen, Aufrufe mit Deadline, Ausgabe

## 5. Wie unterscheiden sich Unary-, Server-Streaming-, Client-Streaming- und bidirektionale RPCs?

| Art | Anfrage | Antwort | Beispiel |
|---|---|---|---|
| **Unary** | eine Nachricht | eine Nachricht | `GetStation` – wie ein normaler Funktionsaufruf |
| **Server-Streaming** | eine Nachricht | Strom von Nachrichten | `SubscribeMeasurements` – neue Messungen, bis abgebrochen wird |
| **Client-Streaming** | Strom von Nachrichten | eine Nachricht | (nicht umgesetzt) z.B. Station lädt viele Messungen hoch, Server antwortet mit Zusammenfassung |
| **Bidirektional** | Strom | Strom | (nicht umgesetzt) z.B. Chat; beide Ströme sind unabhängig, die Reihenfolge innerhalb eines Stroms bleibt erhalten |

In der `.proto` erkennt man Streams am Schlüsselwort `stream` vor dem Typ [2][10].

## 6. Warum müssen Feldnummern stabil bleiben?

Im Binärformat stehen **keine Feldnamen**, sondern nur die **Feldnummer** (+ Wire-Typ) [6]. Ein Empfänger erkennt ein
Feld also nur an der Nummer. Ändert man die Nummer, liest ein alter Client die Daten falsch oder gar nicht. Eine
wiederverwendete Nummer kann sogar mit dem falschen Typ interpretiert werden [8]. Deshalb:

- Nummern nie ändern, gelöschte Nummern und Namen mit `reserved` sperren [6][8]
- neue Felder nur mit neuen Nummern (im Projekt: `mean_flow_rate = 11`, siehe `ContractCompatibilityTest`)

## 7. Was ist der Unterschied zwischen einem weggelassenen Skalarfeld und einem Feld mit Standardwert? Wie kann man Presence abbilden?

- Normale proto3-Skalarfelder haben **implizite Presence**: Der Standardwert (`0`, `""`, `false`) wird **nicht
  übertragen**. Der Empfänger kann „nicht gesetzt“ und „auf den Standardwert gesetzt“ **nicht unterscheiden** [7].
- Beispiel im Projekt: Bei `bool is_active` wäre „Filter weglassen“ dasselbe wie `is_active = false`. Man könnte also
  nicht mehr nach inaktiven Stationen filtern.
- Möglichkeiten für **explizite Presence** [7]:
  - Schlüsselwort **`optional`** → `hasIsActive()` in Java, `HasField("is_active")` in Python (im Projekt bei
    `is_active`, `limit`, `river`)
  - **Nachrichtentypen** haben immer Presence (im Projekt `google.protobuf.Timestamp from_time`)
  - Wrapper-Typen wie `google.protobuf.BoolValue` oder `oneof`
  - bei Enums ein Nullwert `*_UNSPECIFIED`, der „nicht angegeben“ bedeutet [9]

## 8. Wie unterscheiden sich gRPC-Statuscodes von HTTP-Statuscodes?

- gRPC hat **eigene Statuscodes** (0 `OK` bis 16 `UNAUTHENTICATED`), die für RPCs gedacht sind [12]. Sie stehen im
  Trailer `grpc-status`, die Beschreibung in `grpc-message` [3].
- Die HTTP-Antwort ist bei gRPC normalerweise **`200 OK`**, auch wenn der Aufruf fehlschlägt. Der eigentliche
  Erfolg steht im gRPC-Status [3].
- Einige Codes gibt es in HTTP nicht direkt: `DEADLINE_EXCEEDED`, `CANCELLED`, `RESOURCE_EXHAUSTED`, `UNAVAILABLE`
  (wiederholbar) [12]. Grobe Entsprechungen: `INVALID_ARGUMENT` ≈ 400, `NOT_FOUND` ≈ 404,
  `UNAUTHENTICATED` ≈ 401, `PERMISSION_DENIED` ≈ 403, `UNAVAILABLE` ≈ 503, `INTERNAL` ≈ 500 [12][24].
- Manche Codes erzeugt nur die gRPC-Bibliothek (z.B. `DEADLINE_EXCEEDED`, `UNAVAILABLE` bei Verbindungsproblemen),
  andere setzt die Anwendung (`NOT_FOUND`, `INVALID_ARGUMENT`) [12].

## 9. Was sind Deadlines und Cancellation, und warum sind sie bei langen Streams wichtig?

- **Deadline:** Zeitpunkt, bis zu dem der Client auf das Ergebnis wartet. Danach bricht gRPC den Aufruf mit
  `DEADLINE_EXCEEDED` ab, auch am Server [13]. Standardmäßig gibt es **keine** Deadline, ein Aufruf kann also ewig
  hängen. Deshalb soll man immer eine setzen [13].
- **Cancellation:** Client oder Server können einen Aufruf jederzeit abbrechen. Die andere Seite erfährt das
  (`CANCELLED`) und soll ihre Arbeit beenden [14].
- **Bei langen Streams** wichtig, weil ein Abo sonst nie endet: Der Server hält Speicher (Queue), einen Eintrag im
  Broadcaster und eine HTTP/2-Verbindung pro Abo. Ohne Abbruch-Erkennung würden diese Ressourcen nach einem
  Client-Absturz nie freigegeben [14]. Im Projekt meldet der `onCancelHandler` das Abo ab
  (`cancelRemovesSubscription`, `subscriptionEndsWithDeadline`).

## 10. Welche Aufgaben haben Channel, Stub und Server-Interceptor?

- **Channel:** Verbindung zu einem Server (`host:port`). Er verwaltet die HTTP/2-Verbindungen, baut sie bei Bedarf
  neu auf und kann Last verteilen. Das Erzeugen ist teuer, deshalb wird er **wiederverwendet** [2][19].
- **Stub:** generiertes Client-Objekt mit den Methoden des Services. Ein Methodenaufruf wird zu einem RPC über den
  Channel. Es gibt blockierende, asynchrone und Future-Stubs. Am Stub werden auch Deadlines gesetzt [2][10].
- **Server-Interceptor:** wird bei jedem eingehenden Aufruf vor der Service-Methode ausgeführt (wie ein Filter oder
  eine Middleware). Typisch für Logging, Authentifizierung, Metriken oder zentrale Fehlerbehandlung [16]. Im Projekt
  wandelt der `GrpcExceptionInterceptor` Exceptions in gRPC-Status um.

## 11. Warum kann man einen nativen gRPC-Service nicht genauso aus Browser-JavaScript aufrufen wie einen REST-Endpunkt?

- Browser-APIs (`fetch`, `XMLHttpRequest`) geben JavaScript **keine Kontrolle über HTTP/2**: Man kann HTTP/2 nicht
  erzwingen, nicht auf die einzelnen Frames zugreifen und die **Trailer**, in denen der gRPC-Status steht, nicht
  lesen [17][18].
- Deshalb gibt es **gRPC-Web**: ein angepasstes Protokoll, das über normales HTTP funktioniert. Ein **Proxy**
  (z.B. Envoy) übersetzt zwischen gRPC-Web und echtem gRPC. Unterstützt werden nur Unary und Server-Streaming, kein
  Client- oder bidirektionales Streaming [17][18].
- Ein REST-Endpunkt ist dagegen ein normaler HTTP-Request mit JSON, den jeder Browser direkt kann. Darum bleibt im
  Projekt die REST-API für den Webclient bestehen.

## 12. Was muss sich ändern, wenn ein neuer RPC dazukommt?

1. `.proto`: neuen `rpc` und neue Request-/Response-Nachrichten hinzufügen. Bestehende Nachrichten und Nummern nicht ändern.
2. Build (`gradlew build`): Die `ImplBase` bekommt die neue Methode, die Stubs bekommen den neuen Aufruf.
3. `FloodMonitorGrpcService`: Methode überschreiben, Eingaben prüfen und an den Service delegieren. Ohne Override
   antwortet der Server mit `UNIMPLEMENTED` [11].
4. Service-Schicht und Mapper erweitern, falls neue Logik oder Daten gebraucht werden. Die Fehlerbehandlung passt
   automatisch, weil der Interceptor für alle Methoden gilt.
5. Tests: Integrationstest über den Stub.
6. Python-Client: Stubs werden beim nächsten Start neu erzeugt. Dazu kommt ein neuer Befehl.
7. Doku (README, API-Tabelle).

Alte Clients sind nicht betroffen (sie rufen den RPC nicht auf). Ein neuer Client bekommt von einem alten Server `UNIMPLEMENTED`.

## 13. Ist gRPC immer schneller oder besser geeignet als REST? Welche Bedingungen sind beim Messen wichtig?

**Nein.** gRPC hat Vorteile bei [4][19]:

- vielen kleinen, häufigen Aufrufen zwischen Services (binäres Format, eine wiederverwendete HTTP/2-Verbindung, Multiplexing)
- **Streaming** statt Polling (wie beim Live-Abo hier)
- mehreren Sprachen mit typisiertem, generiertem Client

REST ist oft besser oder gleich gut bei:

- Browser-Clients und öffentlichen APIs (kein Proxy nötig, einfach mit curl zu testen) [17]
- Daten, die man gut **cachen** kann (HTTP-Caching bei GET) [22]
- seltenen Aufrufen mit kleinen Daten: Dort dominieren Netzwerk-Latenz und Verarbeitung am Server, nicht das Format

Bei Vergleichen kommt es auf **Arbeitslast und Messbedingungen** an:

- Nachrichtengröße und -struktur, Anzahl gleichzeitiger Aufrufe, Unary oder Streaming
- gleiche Hardware, gleiches Netzwerk (lokal oder echtes Netz), TLS ein/aus, Kompression (gzip bei JSON)
- Verbindungen wiederverwenden (Keep-Alive bei REST, Channel bei gRPC), sonst misst man den Verbindungsaufbau [19]
- JVM aufwärmen, viele Wiederholungen, **Latenz-Perzentile** (p50/p99) und **Durchsatz** getrennt betrachten
- Serialisierungsaufwand auf beiden Seiten (Python-Client ist z.B. langsamer als Java)

In diesem Projekt wurde kein Benchmark gemacht. Bei 5 Stationen und lokalen Aufrufen ist der Unterschied kaum
messbar, der größte Vorteil ist hier das Streaming.

## Quellen

| Nr. | Quelle |
|---|---|
| [1] | gRPC: Introduction to gRPC – https://grpc.io/docs/what-is-grpc/introduction/ |
| [2] | gRPC: Core concepts, architecture and lifecycle – https://grpc.io/docs/what-is-grpc/core-concepts/ |
| [3] | gRPC over HTTP2 (Protokoll-Spezifikation) – https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md |
| [4] | gRPC Blog: gRPC on HTTP/2 – https://grpc.io/blog/grpc-on-http2/ |
| [5] | Protocol Buffers: Overview – https://protobuf.dev/overview/ |
| [6] | Protocol Buffers: Language Guide (proto3) – https://protobuf.dev/programming-guides/proto3/ |
| [7] | Protocol Buffers: Field Presence – https://protobuf.dev/programming-guides/field_presence/ |
| [8] | Protocol Buffers: Proto Best Practices – https://protobuf.dev/best-practices/dos-donts/ |
| [9] | Protocol Buffers: Style Guide (Enums) – https://protobuf.dev/programming-guides/style/ |
| [10] | gRPC: Basics tutorial Java – https://grpc.io/docs/languages/java/basics/ |
| [11] | gRPC: Generated-code reference Java – https://grpc.io/docs/languages/java/generated-code/ |
| [12] | gRPC: Status Codes – https://grpc.io/docs/guides/status-codes/ und https://github.com/grpc/grpc/blob/master/doc/statuscodes.md |
| [13] | gRPC: Deadlines – https://grpc.io/docs/guides/deadlines/ |
| [14] | gRPC: Cancellation – https://grpc.io/docs/guides/cancellation/ |
| [15] | gRPC: Flow Control – https://grpc.io/docs/guides/flow-control/ |
| [16] | gRPC: Interceptors – https://grpc.io/docs/guides/interceptors/ |
| [17] | gRPC-Web: Basics tutorial – https://grpc.io/docs/platforms/web/basics/ |
| [18] | gRPC Blog: The state of gRPC in the browser – https://grpc.io/blog/state-of-grpc-web/ |
| [19] | gRPC: Performance Best Practices – https://grpc.io/docs/guides/performance/ |
| [20] | gRPC Python: Basics tutorial und AsyncIO API – https://grpc.io/docs/languages/python/basics/, https://grpc.github.io/grpc/python/grpc_asyncio.html |
| [21] | Unterrichtsfolien „Technologien Dezentraler Systeme“ (T7.3.2, Th. Micheler), Folie 5 Remote Procedure Call |
| [22] | Unterrichtsfolien „REST & JSON“ (T7.3.5, M. Borko / Th. Micheler), Folien 2–5 |
| [23] | Th. Micheler: DEZSYS_GK_HELLOWORLD_GRPC – https://github.com/ThomasMicheler/DEZSYS_GK_HELLOWORLD_GRPC |
| [24] | MDN: HTTP response status codes – https://developer.mozilla.org/en-US/docs/Web/HTTP/Status |
| [25] | gRPC Java (Repository, Build-Konfiguration) – https://github.com/grpc/grpc-java |

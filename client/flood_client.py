"""
FloodMonitor gRPC-Client (Python, Kommandozeile).

Spricht direkt mit dem gRPC-Server (nicht ueber REST).
  - Unary-Aufrufe:  blockierender Stub auf einem normalen Channel, jeder Aufruf mit Deadline (--timeout)
  - Live-Abo:       asynchroner Stub (grpc.aio), Ende mit Strg+C, --count oder --deadline

Die Python-Stubs werden beim ersten Start automatisch aus src/main/proto/flood_monitor.proto erzeugt.

Beispiele:
  python client/flood_client.py stations
  python client/flood_client.py station ST-001
  python client/flood_client.py history ST-001 --limit 5
  python client/flood_client.py subscribe ST-001 --count 3
  python client/flood_client.py demo
"""
import argparse
import asyncio
import importlib.resources
import os
import sys
from datetime import datetime, timezone
from pathlib import Path

import grpc

HERE = Path(__file__).resolve().parent
PROTO = HERE.parent / "src" / "main" / "proto" / "flood_monitor.proto"
GENERATED = HERE / "generated"


def generate_stubs():
    """Erzeugt flood_monitor_pb2.py und flood_monitor_pb2_grpc.py, wenn sie fehlen oder aelter als die .proto sind."""
    target = GENERATED / "flood_monitor_pb2_grpc.py"
    if not target.exists() or target.stat().st_mtime < PROTO.stat().st_mtime:
        from grpc_tools import protoc
        GENERATED.mkdir(exist_ok=True)
        well_known = importlib.resources.files("grpc_tools") / "_proto"   # google/protobuf/timestamp.proto
        result = protoc.main(["protoc", f"-I{PROTO.parent}", f"-I{well_known}",
                              f"--python_out={GENERATED}", f"--grpc_python_out={GENERATED}", str(PROTO)])
        if result != 0:
            sys.exit("Fehler: Python-Stubs konnten nicht erzeugt werden")
    sys.path.insert(0, str(GENERATED))


generate_stubs()
import flood_monitor_pb2 as pb  # noqa: E402  (erst nach dem Generieren importierbar)
import flood_monitor_pb2_grpc as pb_grpc  # noqa: E402

LEVELS = ["NORMAL", "WARNING", "CRITICAL", "UNKNOWN"]


# ---------- Ausgabe ----------

def level_name(value):
    return pb.WarningLevel.Name(value).removeprefix("WARNING_LEVEL_")


def status_name(value):
    return pb.StationStatus.Name(value).removeprefix("STATION_STATUS_")


def format_time(ts):
    return ts.ToDatetime(tzinfo=timezone.utc).strftime("%Y-%m-%d %H:%M:%S UTC")


MEASUREMENT_HEADER = (f"{'Station':<8} {'Zeitpunkt':<23} {'Pegel cm':>9} {'Abfluss m³/s':>13} "
                      f"{'Regen mm/h':>11} {'Akku %':>7}  {'Status':<12} Warnstufe")


def format_measurement(m):
    return (f"{m.station_id:<8} {format_time(m.timestamp):<23} {m.water_level:>9.1f} {m.flow_rate:>13.1f} "
            f"{m.rainfall:>11.1f} {m.battery_level:>7}  {status_name(m.status):<12} {level_name(m.warning_level)}")


def print_station(s):
    print(f"{s.id}  {s.name} ({s.river})")
    print(f"  Position:    {s.location.latitude:.4f}, {s.location.longitude:.4f}")
    print(f"  Pegel cm:    normal {s.normal_water_level:.0f} / Warnung {s.warning_water_level:.0f}"
          f" / kritisch {s.critical_water_level:.0f}")
    print(f"  Abfluss:     normal {s.mean_flow_rate:.0f} m³/s")
    print(f"  aktiv:       {'ja' if s.is_active else 'nein'}, Status {status_name(s.status)},"
          f" Warnstufe {level_name(s.current_warning_level)}")


def print_measurements(measurements):
    print(MEASUREMENT_HEADER)
    for m in measurements:
        print(format_measurement(m))
    print(f"({len(measurements)} Messung{'' if len(measurements) == 1 else 'en'})")


def print_error(e, file=sys.stderr):
    hints = {
        grpc.StatusCode.UNAVAILABLE: "Server nicht erreichbar - läuft er und stimmt --target?",
        grpc.StatusCode.DEADLINE_EXCEEDED: "Server hat nicht rechtzeitig geantwortet (Deadline abgelaufen)",
    }
    print(f"Fehler {e.code().name}: {hints.get(e.code(), e.details())}", file=file)


# ---------- Eingaben umwandeln ----------

def to_level(name):
    """'CRITICAL' -> WARNING_LEVEL_CRITICAL; None -> UNSPECIFIED (kein Filter)."""
    return pb.WarningLevel.Value("WARNING_LEVEL_" + name) if name else pb.WARNING_LEVEL_UNSPECIFIED


def to_timestamp(text):
    """ISO-8601, z.B. 2026-12-14T08:00:00Z (ohne Zeitzone = UTC)."""
    from google.protobuf.timestamp_pb2 import Timestamp
    dt = datetime.fromisoformat(text)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    ts = Timestamp()
    ts.FromDatetime(dt)
    return ts


def to_bool(text):
    if text.lower() in ("true", "ja", "1"):
        return True
    if text.lower() in ("false", "nein", "0"):
        return False
    raise argparse.ArgumentTypeError("erlaubt: true oder false")


# ---------- Unary-Aufrufe (blockierender Stub) ----------

def run_unary(args, stub):
    t = args.timeout   # Deadline fuer jeden Aufruf
    if args.command == "stations":
        request = pb.ListStationsRequest(warning_level=to_level(args.warning_level))
        if args.river is not None:
            request.river = args.river
        if args.active is not None:
            request.is_active = args.active   # nur gesetzt, wenn angegeben (Presence)
        for s in stub.ListStations(request, timeout=t).stations:
            print_station(s)
    elif args.command == "station":
        print_station(stub.GetStation(pb.GetStationRequest(station_id=args.station_id), timeout=t))
    elif args.command == "latest":
        m = stub.GetLatestMeasurement(pb.GetLatestMeasurementRequest(station_id=args.station_id), timeout=t)
        print_measurements([m])
    elif args.command == "history":
        request = pb.ListMeasurementsRequest(station_id=args.station_id, warning_level=to_level(args.warning_level))
        if args.from_time:
            request.from_time.CopyFrom(to_timestamp(args.from_time))
        if args.to_time:
            request.to_time.CopyFrom(to_timestamp(args.to_time))
        if args.limit is not None:
            request.limit = args.limit
        print_measurements(stub.ListMeasurements(request, timeout=t).measurements)
    elif args.command == "alerts":
        request = pb.ListAlertsRequest(warning_level=to_level(args.warning_level))
        if args.river is not None:
            request.river = args.river
        alerts = stub.ListAlerts(request, timeout=t).alerts
        if not alerts:
            print("Keine aktuellen Warnungen.")
        for a in alerts:
            print(f"{level_name(a.measurement.warning_level):<9} {a.station_name} ({a.river})")
            print("  " + format_measurement(a.measurement))


# ---------- Live-Abo (asynchroner Stub) ----------

async def subscribe(target, station_id, level, count, deadline):
    request = pb.SubscribeMeasurementsRequest(station_id=station_id, warning_level=to_level(level))
    async with grpc.aio.insecure_channel(target) as channel:   # wird beim Verlassen sauber geschlossen
        stub = pb_grpc.FloodMonitorServiceStub(channel)
        call = stub.SubscribeMeasurements(request, timeout=deadline)
        print(f"Abo für {station_id} gestartet (Ende mit Strg+C) ...")
        print(MEASUREMENT_HEADER)
        received = 0
        try:
            async for m in call:
                print(format_measurement(m), flush=True)
                received += 1
                if count and received >= count:
                    call.cancel()   # Abo beenden, der Server läuft weiter
                    break
        except asyncio.CancelledError:   # Strg+C
            call.cancel()
        except grpc.aio.AioRpcError as e:
            if e.code() != grpc.StatusCode.DEADLINE_EXCEEDED:
                raise
            print(f"Deadline von {deadline} s erreicht.")
        print(f"Abo beendet nach {received} Messung{'' if received == 1 else 'en'} (der Server läuft weiter).")


# ---------- Kommandozeile ----------

def build_parser():
    parser = argparse.ArgumentParser(description="FloodMonitor gRPC-Client")
    parser.add_argument("--target", default=os.environ.get("FLOODMONITOR_GRPC_TARGET", "localhost:9090"),
                        help="Adresse des gRPC-Servers (Standard localhost:9090 oder FLOODMONITOR_GRPC_TARGET)")
    parser.add_argument("--timeout", type=float, default=5.0, help="Deadline für Unary-Aufrufe in Sekunden")
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("stations", help="Stationen auflisten")
    p.add_argument("--river")
    p.add_argument("--active", type=to_bool, help="true oder false (weglassen = alle)")
    p.add_argument("--warning-level", choices=LEVELS)

    sub.add_parser("station", help="eine Station anzeigen").add_argument("station_id")
    sub.add_parser("latest", help="letzte Messung einer Station").add_argument("station_id")

    p = sub.add_parser("history", help="historische Messungen")
    p.add_argument("station_id")
    p.add_argument("--from", dest="from_time", help="ISO-8601, z.B. 2026-12-14T08:00:00Z")
    p.add_argument("--to", dest="to_time")
    p.add_argument("--limit", type=int, help="1 bis 1000 (weglassen = 100)")
    p.add_argument("--warning-level", choices=LEVELS)

    p = sub.add_parser("alerts", help="aktuelle Warnungen")
    p.add_argument("--river")
    p.add_argument("--warning-level", choices=["WARNING", "CRITICAL"])

    p = sub.add_parser("subscribe", help="neue Messungen live empfangen")
    p.add_argument("station_id")
    p.add_argument("--warning-level", choices=LEVELS)
    p.add_argument("--count", type=int, help="nach so vielen Messungen abbrechen")
    p.add_argument("--deadline", type=float, help="Abo nach so vielen Sekunden beenden")

    p = sub.add_parser("demo", help="alle Aufrufe nacheinander auf einem Channel zeigen")
    p.add_argument("--station-id", default="ST-001")
    return parser


def run_demo(args):
    """Mehrere Unary-Aufrufe ueber EINEN Channel, danach ein kurzes Live-Abo."""
    with grpc.insecure_channel(args.target) as channel:
        stub = pb_grpc.FloodMonitorServiceStub(channel)
        for title, command in [("Stationen am Inn", ["stations", "--river", "Inn"]),
                               ("inaktive Stationen", ["stations", "--active", "false"]),
                               ("Station", ["station", args.station_id]),
                               ("letzte Messung", ["latest", args.station_id]),
                               ("letzte 5 Messungen", ["history", args.station_id, "--limit", "5"]),
                               ("aktuelle Warnungen", ["alerts"]),
                               ("Fehlerfall: unbekannte Station", ["station", "ST-999"]),
                               ("Fehlerfall: ungültiges limit", ["history", args.station_id, "--limit", "0"])]:
            print(f"\n=== {title} ===")
            try:
                run_unary(build_parser().parse_args(["--target", args.target, *command]), stub)
            except grpc.RpcError as e:
                print_error(e, sys.stdout)   # in der Demo in der richtigen Reihenfolge anzeigen
    print("\n=== Live-Abo (3 Messungen) ===")
    asyncio.run(subscribe(args.target, args.station_id, None, 3, None))


def main():
    args = build_parser().parse_args()
    try:
        if args.command == "demo":
            run_demo(args)
        elif args.command == "subscribe":
            asyncio.run(subscribe(args.target, args.station_id, args.warning_level, args.count, args.deadline))
        else:
            with grpc.insecure_channel(args.target) as channel:   # ein Channel fuer das ganze Programm
                run_unary(args, pb_grpc.FloodMonitorServiceStub(channel))
    except grpc.RpcError as e:
        print_error(e)
        sys.exit(1)
    except KeyboardInterrupt:
        print("\nAbo vom Benutzer beendet (der Server läuft weiter).")


if __name__ == "__main__":
    main()

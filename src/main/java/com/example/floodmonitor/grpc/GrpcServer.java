package com.example.floodmonitor.grpc;

import com.example.floodmonitor.exception.GrpcExceptionInterceptor;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionService;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

/**
 * Startet und stoppt den gRPC-Server zusammen mit Spring Boot.
 * Adresse und Port: grpc.server.address / grpc.server.port (Standard 0.0.0.0:9090).
 */
@Component
public class GrpcServer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GrpcServer.class);

    private final FloodMonitorGrpcService service;
    private final GrpcExceptionInterceptor exceptionInterceptor;
    private final boolean enabled;
    private final String address;
    private final int port;
    private Server server;

    public GrpcServer(FloodMonitorGrpcService service, GrpcExceptionInterceptor exceptionInterceptor,
                      @Value("${grpc.server.enabled:true}") boolean enabled,
                      @Value("${grpc.server.address:0.0.0.0}") String address,
                      @Value("${grpc.server.port:9090}") int port) {
        this.service = service;
        this.exceptionInterceptor = exceptionInterceptor;
        this.enabled = enabled;
        this.address = address;
        this.port = port;
    }

    @Override
    public synchronized void start() {
        if (!enabled) {
            return;   // in den Tests laeuft ein In-Process-Server statt diesem
        }
        try {
            server = NettyServerBuilder.forAddress(new InetSocketAddress(address, port))
                    .addService(ServerInterceptors.intercept(service, exceptionInterceptor))
                    .addService(ProtoReflectionServiceV1.newInstance())   // Server Reflection fuer grpcurl / Postman
                    .addService(ProtoReflectionService.newInstance())     // alte Version v1alpha (manche Tools)
                    .build()
                    .start();
            log.info("gRPC-Server läuft auf {}:{}", address, server.getPort());
        } catch (IOException e) {
            throw new IllegalStateException("gRPC-Server konnte nicht auf " + address + ":" + port
                    + " starten (Port belegt?)", e);
        }
    }

    @Override
    public synchronized void stop() {
        if (server == null) {
            return;
        }
        server.shutdown();   // keine neuen Aufrufe mehr annehmen
        try {
            // laufende Streams enden nie von selbst -> nach kurzer Wartezeit abbrechen (Client bekommt UNAVAILABLE)
            if (!server.awaitTermination(2, TimeUnit.SECONDS)) {
                server.shutdownNow();
            }
        } catch (InterruptedException e) {
            server.shutdownNow();
            Thread.currentThread().interrupt();
        }
        server = null;
        log.info("gRPC-Server gestoppt");
    }

    @Override
    public synchronized boolean isRunning() {
        return server != null;
    }
}

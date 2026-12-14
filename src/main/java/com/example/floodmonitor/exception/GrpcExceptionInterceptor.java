package com.example.floodmonitor.exception;

import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Zentrale Fehlerbehandlung fuer gRPC (Gegenstueck zum GlobalExceptionHandler bei REST).
 * Faengt Exceptions aus den Service-Methoden und beendet den Aufruf mit dem passenden gRPC-Status.
 * Der Client bekommt nur eine kurze Beschreibung, nie einen Stacktrace.
 */
@Component
public class GrpcExceptionInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(GrpcExceptionInterceptor.class);

    /** Exception -> gRPC-Status. */
    public static Status toStatus(Throwable e) {
        if (e instanceof StatusRuntimeException sre) {
            return sre.getStatus();
        }
        if (e instanceof BadRequestException) {
            return Status.INVALID_ARGUMENT.withDescription(e.getMessage());
        }
        if (e instanceof NotFoundException) {
            return Status.NOT_FOUND.withDescription(e.getMessage());
        }
        log.error("Unerwarteter Fehler im gRPC-Service", e);   // Details nur ins Server-Log
        return Status.INTERNAL.withDescription("Interner Serverfehler");
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call, Metadata headers,
                                                                 ServerCallHandler<ReqT, RespT> next) {
        ServerCall.Listener<ReqT> listener = next.startCall(call, headers);
        return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(listener) {
            // Bei Unary- und Server-Streaming-RPCs wird die Service-Methode in onHalfClose aufgerufen
            @Override
            public void onHalfClose() {
                try {
                    super.onHalfClose();
                } catch (RuntimeException e) {
                    call.close(toStatus(e), new Metadata());
                }
            }
        };
    }
}

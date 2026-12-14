package com.example.floodmonitor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

@SpringBootApplication
@EnableScheduling   // noetig fuer @Scheduled in der Simulation
public class FloodMonitorApplication {

    public static void main(String[] args) {
        SpringApplication.run(FloodMonitorApplication.class, args);
    }

    /** Uhr fuer die Warnstufen-Berechnung (in Tests durch eine feste Uhr ersetzbar). */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}

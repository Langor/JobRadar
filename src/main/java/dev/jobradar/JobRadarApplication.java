package dev.jobradar;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@ConfigurationPropertiesScan
public class JobRadarApplication {

    public static void main(String[] args) {
        SpringApplication.run(JobRadarApplication.class, args);
    }

    // The one place the system clock is touched. Every rule receives this bean instead, so tests can pin
    // time and "older than 21 days" stays checkable (invariant 9); the architecture test holds the line.
    // UTC because instants are stored as timestamptz and a zone only matters when something is displayed.
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}

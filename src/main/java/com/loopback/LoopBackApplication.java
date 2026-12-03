package com.loopback;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point. Running main() starts the embedded web server on port 8080.
 *
 * @EnableScheduling lets us run background jobs (expire old requests, run recovery)
 * with the @Scheduled annotation.
 */
@SpringBootApplication
@EnableScheduling
public class LoopBackApplication {

    public static void main(String[] args) {
        SpringApplication.run(LoopBackApplication.class, args);
    }
}

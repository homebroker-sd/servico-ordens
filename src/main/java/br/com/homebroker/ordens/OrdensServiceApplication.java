package br.com.homebroker.ordens;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class OrdensServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrdensServiceApplication.class, args);
    }
}

package br.com.homebroker.ordens;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

@SpringBootApplication
@EnableFeignClients // Habilita os clientes HTTP declarados com @FeignClient.
public class OrdensServiceApplication {
    public static void main(String[] args) { SpringApplication.run(OrdensServiceApplication.class, args); }
}

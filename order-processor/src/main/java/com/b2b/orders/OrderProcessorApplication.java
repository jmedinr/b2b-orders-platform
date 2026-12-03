package com.b2b.orders;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;

/** Kafka auto-configuration is excluded: the Kafka adapter builds every client with its own settings (section 6). */
@SpringBootApplication(exclude = KafkaAutoConfiguration.class)
public class OrderProcessorApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderProcessorApplication.class, args);
    }
}

package com.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication
// Vertical Slice requirement: considerNestedRepositories=true lets Spring Data JPA
// discover package-private repository interfaces declared inside feature outer classes.
@EnableJpaRepositories(basePackages = "com.platform.features", considerNestedRepositories = true)
public class BackendApplication {
    public static void main(String[] args) {
        SpringApplication.run(BackendApplication.class, args);
    }
}

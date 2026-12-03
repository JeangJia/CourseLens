package com.jeang.courselendbackend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class CourseLendBackendApplication {

    public static void main(String[] args) {
        SpringApplication.run(CourseLendBackendApplication.class, args);
    }

}

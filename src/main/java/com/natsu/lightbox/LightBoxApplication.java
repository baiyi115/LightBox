package com.natsu.lightbox;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class LightBoxApplication {

    public static void main(String[] args) {
        SpringApplication.run(LightBoxApplication.class, args);
    }

}


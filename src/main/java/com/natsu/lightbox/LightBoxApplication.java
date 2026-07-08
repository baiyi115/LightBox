package com.natsu.lightbox;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("com.natsu.lightbox.mapper")
public class LightBoxApplication {

    public static void main(String[] args) {
        SpringApplication.run(LightBoxApplication.class, args);
    }

}


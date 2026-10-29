package com.natsu.lightbox.security;

import com.natsu.lightbox.mapper.AuthRevocationMapper;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
public record AuthRevocationCleanup(AuthRevocationMapper mapper) {
    @Scheduled(fixedDelay = 3600000)
    public void purge() {
        mapper.purgeExpired(LocalDateTime.now());
    }
}

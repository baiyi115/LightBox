package com.natsu.lightbox.mapper;

import org.apache.ibatis.annotations.*;

import java.time.LocalDateTime;

public interface AuthRevocationMapper {
    @Insert(
            "INSERT INTO auth_revocation (revocation_key, boundary_ms, expires_at) VALUES (#{key},"
                + " #{boundary}, #{expires}) ON DUPLICATE KEY UPDATE"
                + " boundary_ms=GREATEST(boundary_ms, VALUES(boundary_ms)),"
                + " expires_at=GREATEST(expires_at, VALUES(expires_at))")
    void save(
            @Param("key") String key,
            @Param("boundary") long boundary,
            @Param("expires") LocalDateTime expires);

    @Select(
            "SELECT boundary_ms FROM auth_revocation WHERE revocation_key=#{key} AND expires_at >"
                + " #{now}")
    Long find(@Param("key") String key, @Param("now") LocalDateTime now);

    @Delete("DELETE FROM auth_revocation WHERE expires_at < #{now} LIMIT 1000")
    int purgeExpired(@Param("now") LocalDateTime now);
}

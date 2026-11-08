package com.natsu.lightbox.mapper;

import lombok.Data;

/**
 * One live row of {@code auth_revocation}. Both the per-token blacklist and the
 * per-user revocation boundary live in this table, keyed by a prefix, so one
 * query can answer both questions for a request.
 */
@Data
public class AuthRevocationRow {

    private String revocationKey;
    private Long boundaryMs;
}

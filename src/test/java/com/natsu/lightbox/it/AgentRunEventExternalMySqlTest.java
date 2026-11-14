package com.natsu.lightbox.it;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Opt-in only. URL must name a disposable lightbox_l2_test* schema, never app data. */
@EnabledIfEnvironmentVariable(named = "LIGHTBOX_TEST_MYSQL_URL", matches = ".+")
class AgentRunEventExternalMySqlTest extends AgentRunEventDatabaseContract {
    @Override
    protected String jdbcUrl() {
        return System.getenv("LIGHTBOX_TEST_MYSQL_URL");
    }

    @Override
    protected String username() {
        return System.getenv().getOrDefault("LIGHTBOX_TEST_MYSQL_USER", "root");
    }

    @Override
    protected String password() {
        return System.getenv().getOrDefault("LIGHTBOX_TEST_MYSQL_PASSWORD", "");
    }
}

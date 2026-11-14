package com.natsu.lightbox.it;

import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class AgentRunEventMySqlTest extends AgentRunEventDatabaseContract {
    @Container
    static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>("mysql:8.0.39").withDatabaseName("lightbox_l2_test_docker");

    @Override
    protected String jdbcUrl() {
        return MYSQL.getJdbcUrl();
    }

    @Override
    protected String username() {
        return MYSQL.getUsername();
    }

    @Override
    protected String password() {
        return MYSQL.getPassword();
    }
}

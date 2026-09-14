package com.natsu.lightbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * TEMPORARY red-path probe for the CI pipeline. Deliberately failing; pushed to
 * verify the workflow blocks a failing build, then reverted immediately.
 */
class CiRedPathProbeTest {

    @Test
    void ciRedPathProbeShouldFail() {
        assertThat(true).as("intentional failure to verify CI turns red").isFalse();
    }
}

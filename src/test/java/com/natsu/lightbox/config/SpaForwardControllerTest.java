package com.natsu.lightbox.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SpaForwardControllerTest {

    private final SpaForwardController controller = new SpaForwardController();

    @Test
    void shouldForwardWorkspaceRoutesToIndex() {
        assertThat(controller.index()).isEqualTo("forward:/index.html");
        assertThat(controller.login()).isEqualTo("forward:/index.html");
        assertThat(controller.note()).isEqualTo("forward:/index.html");
        assertThat(controller.share()).isEqualTo("forward:/index.html");
        assertThat(controller.demo()).isEqualTo("forward:/index.html");
        assertThat(controller.admin()).isEqualTo("forward:/index.html");
        assertThat(controller.setup()).isEqualTo("forward:/index.html");
    }
}

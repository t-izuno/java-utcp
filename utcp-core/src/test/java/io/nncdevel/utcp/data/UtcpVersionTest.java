package io.nncdevel.utcp.data;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class UtcpVersionTest {

    @Test
    void specVersionIsSemanticVersion() {
        assertThat(UtcpVersion.SPEC_VERSION).matches("\\d+\\.\\d+\\.\\d+");
    }
}

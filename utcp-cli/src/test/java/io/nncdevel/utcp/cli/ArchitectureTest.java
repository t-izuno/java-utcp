package io.nncdevel.utcp.cli;

import io.nncdevel.utcp.architecture.UtcpArchitecture;
import org.junit.jupiter.api.Test;

class ArchitectureTest {

    @Test
    void followsArchitectureRules() {
        UtcpArchitecture.check("io.nncdevel.utcp.cli");
    }
}

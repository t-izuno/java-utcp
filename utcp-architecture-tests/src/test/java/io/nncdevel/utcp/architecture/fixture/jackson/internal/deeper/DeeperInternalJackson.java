package io.nncdevel.utcp.architecture.fixture.jackson.internal.deeper;

/** Allowed: a subpackage of an internal package is internal too. */
public final class DeeperInternalJackson {
    private final tools.jackson.core.JsonParser parser;

    DeeperInternalJackson(tools.jackson.core.JsonParser parser) {
        this.parser = parser;
    }

    public tools.jackson.core.JsonParser parser() {
        return parser;
    }
}

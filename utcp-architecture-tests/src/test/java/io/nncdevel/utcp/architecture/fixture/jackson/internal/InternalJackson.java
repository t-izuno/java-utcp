package io.nncdevel.utcp.architecture.fixture.jackson.internal;

/** Allowed: internal packages are not public API. */
public final class InternalJackson {
    private final tools.jackson.core.JsonParser parser;

    InternalJackson(tools.jackson.core.JsonParser parser) {
        this.parser = parser;
    }

    public tools.jackson.core.JsonParser parser() {
        return parser;
    }
}

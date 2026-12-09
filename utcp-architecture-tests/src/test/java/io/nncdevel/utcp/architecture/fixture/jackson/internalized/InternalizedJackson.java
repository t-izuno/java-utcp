package io.nncdevel.utcp.architecture.fixture.jackson.internalized;

/** Violation: a package whose name only starts with "internal" is public API. */
public final class InternalizedJackson {
    private final tools.jackson.core.JsonParser parser;

    InternalizedJackson(tools.jackson.core.JsonParser parser) {
        this.parser = parser;
    }

    public tools.jackson.core.JsonParser parser() {
        return parser;
    }
}

package io.nncdevel.utcp.architecture.fixture.jackson;

/** Allowed: a public method of a class that is not public is not public API. */
final class PackagePrivateJackson {
    private final tools.jackson.core.JsonParser parser;

    PackagePrivateJackson(tools.jackson.core.JsonParser parser) {
        this.parser = parser;
    }

    public tools.jackson.core.JsonParser parser() {
        return parser;
    }
}

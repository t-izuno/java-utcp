package io.nncdevel.utcp.impl.fixture;

/** Violation: core depends on a protocol module. */
public final class CoreUsesHttp {
    io.nncdevel.utcp.http.fixture.HttpTransport transport;
}

package io.nncdevel.utcp.http.fixture;

/** Allowed: a protocol module uses spi, security, and openapi. */
public final class HttpTransport {
    io.nncdevel.utcp.spi.fixture.SpiType spi;
    io.nncdevel.utcp.security.fixture.SecurityType security;
    io.nncdevel.utcp.openapi.fixture.OpenApiType openApi;
}

package io.nncdevel.utcp.architecture.fixture.cycle.a;

/** Violation: forms a cycle with package b. */
public final class CycleA {
    io.nncdevel.utcp.architecture.fixture.cycle.b.CycleB other;
}

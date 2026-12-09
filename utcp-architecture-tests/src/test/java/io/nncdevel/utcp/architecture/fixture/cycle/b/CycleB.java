package io.nncdevel.utcp.architecture.fixture.cycle.b;

/** Violation: forms a cycle with package a. */
public final class CycleB {
    io.nncdevel.utcp.architecture.fixture.cycle.a.CycleA other;
}

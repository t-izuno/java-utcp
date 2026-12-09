/**
 * ArchUnit rules shared by every module of java-utcp. Each module runs them from an {@code ArchitectureTest} directly
 * under its root package with {@code ArchTests.in(UtcpArchitectureRules.class)}, scanning only its own classes, so
 * every rule is written to hold when a module sees nothing but itself.
 */
@NullMarked
package io.nncdevel.utcp.architecture;

import org.jspecify.annotations.NullMarked;

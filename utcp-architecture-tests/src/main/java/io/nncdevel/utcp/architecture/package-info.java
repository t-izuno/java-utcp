/**
 * Architecture rules shared by every module of java-utcp, written with ArchUnit. Each module runs them from an
 * {@code ArchitectureTest} directly under its root package by calling
 * {@link io.nncdevel.utcp.architecture.UtcpArchitecture#check(String)} with that package, so no other module depends on
 * ArchUnit. A module sees only its own classes, so every rule is written to hold when a module sees nothing but itself.
 */
@NullMarked
package io.nncdevel.utcp.architecture;

import org.jspecify.annotations.NullMarked;

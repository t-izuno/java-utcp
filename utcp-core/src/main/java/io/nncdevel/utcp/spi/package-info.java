/**
 * Interfaces that plugins implement or use to extend the client: communication protocols, tool repositories, search
 * strategies, post-processors, variable substitution and HTTP client creation; and the rules that several protocol
 * modules must apply alike: manual name normalization ({@link io.nncdevel.utcp.spi.ManualNames}) and message template
 * placeholders ({@link io.nncdevel.utcp.spi.ArgumentPlaceholders}), and the cap on what one call holds in memory
 * ({@link io.nncdevel.utcp.spi.ResponseCap}).
 */
@NullMarked
package io.nncdevel.utcp.spi;

import org.jspecify.annotations.NullMarked;

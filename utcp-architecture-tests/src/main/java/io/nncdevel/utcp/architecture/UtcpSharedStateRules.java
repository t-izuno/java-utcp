package io.nncdevel.utcp.architecture;

import com.tngtech.archunit.lang.ArchRule;
import java.util.List;

/**
 * The shared-state rules of {@link SharedStateRules} applied to the shared instances of java-utcp.
 *
 * <p>
 * The registry, the plugins, and the serializers, factories, codec, and HTTP client factory it holds are shared by
 * every client created from it. Protocols, repositories, search strategies, post-processors, and the variable
 * substitutor are shared by the concurrent calls of a client, including the protocols created per client (MCP,
 * WebSocket), and so is the client itself. An OAuth 2.0 token client is shared by the calls of the protocol that holds
 * it.
 */
public final class UtcpSharedStateRules {

    /** The per-field exception annotation in utcp-core. */
    public static final String SHARED_MUTABLE_STATE = UtcpPackages.ROOT + ".annotation.SharedMutableState";

    /** The types whose implementations are shared instances. */
    public static final List<String> SHARED_TYPES = List.of(UtcpPackages.ROOT + ".spi.CommunicationProtocol",
            UtcpPackages.ROOT + ".spi.ConcurrentToolRepository", UtcpPackages.ROOT + ".spi.ToolSearchStrategy",
            UtcpPackages.ROOT + ".spi.ToolPostProcessor", UtcpPackages.ROOT + ".spi.VariableSubstitutor",
            UtcpPackages.ROOT + ".spi.HttpClientFactory", UtcpPackages.ROOT + ".registry.Serializer",
            UtcpPackages.ROOT + ".registry.UtcpPlugin", UtcpPackages.ROOT + ".registry.ComponentFactory",
            UtcpPackages.ROOT + ".registry.UtcpRegistry", UtcpPackages.ROOT + ".client.UtcpClient",
            UtcpPackages.ROOT + ".json.JsonCodec", UtcpPackages.ROOT + ".security.OAuth2TokenClient");

    private static final SharedStateRules RULES = new SharedStateRules(SHARED_MUTABLE_STATE, SHARED_TYPES,
            SharedStateRules.DEFAULT_CANDIDATE_TYPE_NAMES);

    /** Rejects non-final fields on shared instances unless they carry {@code @SharedMutableState}. */
    public static final ArchRule NON_FINAL_FIELDS_HAVE_EXCEPTION = RULES.nonFinalFieldsHaveException();

    /**
     * Rejects fields of a shared-state candidate type on shared instances unless they carry
     * {@code @SharedMutableState}.
     */
    public static final ArchRule CANDIDATE_TYPE_FIELDS_HAVE_EXCEPTION = RULES.candidateTypeFieldsHaveException();

    /** Rejects {@code @SharedMutableState} with an empty or blank reason. */
    public static final ArchRule EXCEPTION_REASONS_ARE_NOT_BLANK = RULES.exceptionReasonsAreNotBlank();

    private UtcpSharedStateRules() {
    }
}

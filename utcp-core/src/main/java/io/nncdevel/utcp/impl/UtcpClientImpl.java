package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.annotation.SharedMutableState;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpProtocolCloseException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.TrustBoundary;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import io.nncdevel.utcp.spi.ConcurrentToolRepository;
import io.nncdevel.utcp.spi.ManualNames;
import io.nncdevel.utcp.spi.ToolPostProcessor;
import io.nncdevel.utcp.spi.ToolSearchStrategy;
import io.nncdevel.utcp.spi.VariableSubstitutor;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The default {@link UtcpClient}.
 *
 * <p>
 * Behavior beyond the interface contract:
 * <ul>
 * <li>Manual names are normalized by replacing every character that is not a Unicode letter, number or underscore with
 * {@code _}, so that a name is always a valid variable namespace. The same rule applies to the names passed to
 * {@link #deregisterManual(String)}.</li>
 * <li>Variables in a manual call template are substituted before the protocol fetches the manual; variables in a tool
 * call template are substituted on every call, so stored tools keep their references. Fields that the call template
 * type declares literal ({@link io.nncdevel.utcp.registry.Serializer#literalFieldPaths()}) are neither substituted nor
 * reported as required variables.</li>
 * <li>Tool names are prefixed with {@code manual.} unless the protocol already returned them prefixed.</li>
 * <li>A tool may use only the protocols in its manual's {@code allowed_communication_protocols}; when that list is
 * {@code null} or empty, only the manual's own protocol. Other tools are dropped with a warning at registration and
 * rejected with {@link IllegalArgumentException} when called.</li>
 * <li>Protocols registered as shared instances are used as they are; protocols registered as factories are created on
 * first use for this client and closed by {@link #close()}. After {@link #close()}, registering manuals, calling tools,
 * and anything else that needs a protocol created from a factory throw {@link IllegalStateException} instead of
 * creating protocols that nothing would close.</li>
 * <li>For a manual whose {@linkplain RegisterManualResult#discoveryUrl() discovery URL} is not loopback, a tool call
 * whose call template names a loopback endpoint after variable substitution is refused with
 * {@link io.nncdevel.utcp.exception.UtcpSecurityException} before the protocol is asked: the registration check of the
 * protocol sees the variable references only. Endpoints that arguments complete are the protocol's to check.</li>
 * <li>A {@link UtcpException} or {@link UncheckedIOException} thrown by a protocol while fetching a manual is logged
 * and reported as a failed result, as the protocol contract asks protocols to do themselves. Other runtime exceptions
 * are programming errors and propagate.</li>
 * </ul>
 */
public final class UtcpClientImpl implements UtcpClient {

    private static final Logger LOG = LoggerFactory.getLogger(UtcpClientImpl.class);
    private static final char TOOL_NAME_SEPARATOR = '.';
    private static final String ARRAY_SUFFIX = "[]";

    private final Path rootDir;
    private final UtcpClientConfig config;
    private final UtcpRegistry registry;
    private final VariableSubstitutor substitutor;
    private final ConcurrentToolRepository repository;
    private final ToolSearchStrategy searchStrategy;
    @SharedMutableState(reason = "Created once in the constructor as an immutable list (List.copyOf) of stateless "
            + "processors, so concurrent calls read it safely; it holds no per-call or per-user data.")
    private final List<ToolPostProcessor> postProcessors;
    @SharedMutableState(reason = "Protocols created from factories for this client only; a concurrent map because tool calls"
            + " on several threads may create them, and close() releases them.")
    private final Map<String, CommunicationProtocol> ownedProtocols = new ConcurrentHashMap<>();
    @SharedMutableState(reason = "Names of manuals being registered by this client, a concurrent set so that concurrent "
            + "registrations of the same name are rejected.")
    private final Set<String> manualsInRegistration = ConcurrentHashMap.newKeySet();
    @SharedMutableState(reason = "The discovery URL of each manual fetched over the network, by manual name, read on "
            + "every tool call. A concurrent map because registrations and calls run on several threads. An entry is "
            + "written before the manual's tools are saved and dropped only when a manual of the same name is saved "
            + "without one, so a call never sees a remote manual's tools without its URL.")
    private final Map<String, URI> discoveryUrls = new ConcurrentHashMap<>();
    @SharedMutableState(reason = "Set once by close(); protocol creation checks it so that a tool call racing with "
            + "close() cannot leave an unclosed protocol behind.")
    private final AtomicBoolean closed = new AtomicBoolean();

    private UtcpClientImpl(Path rootDir, UtcpClientConfig config, UtcpRegistry registry,
            VariableSubstitutor substitutor) {
        this.rootDir = rootDir;
        this.config = config;
        this.registry = registry;
        this.substitutor = substitutor;
        this.repository = registry.createToolRepository(config.toolRepository());
        this.searchStrategy = registry.createToolSearchStrategy(config.toolSearchStrategy());
        this.postProcessors = List.copyOf(config.postProcessing()
                .stream()
                .map(registry::createToolPostProcessor)
                .toList());
    }

    /**
     * Creates a client with the {@link DefaultVariableSubstitutor}.
     *
     * @param rootDir the directory that relative paths, such as dotenv files, are resolved against
     * @param config the configuration
     * @param registry provides the protocols and the configured components
     * @return the client, with every manual of {@code manual_call_templates} registered
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable cannot be resolved
     * @throws IllegalArgumentException if a manual name is duplicated or a protocol type is unknown
     */
    public static UtcpClientImpl create(Path rootDir, UtcpClientConfig config, UtcpRegistry registry) {
        return create(rootDir, config, registry, new DefaultVariableSubstitutor());
    }

    /**
     * Creates a client.
     *
     * <p>
     * Relative paths of the variable loaders are resolved against {@code rootDir}. Values of the config
     * {@code variables} and of the loaders are used as they are: a {@code $} inside them is not substituted again, so a
     * password such as {@code pa$$word} works. The manuals of {@code manual_call_templates} are registered concurrently
     * on virtual threads. When any registration throws, the manuals registered so far are deregistered, the protocols
     * created for the client are closed, and the first exception is rethrown with later failures suppressed. A manual
     * whose protocol reports a failed result does not fail creation; it is logged and left unregistered.
     *
     * @param rootDir the directory that relative paths, such as dotenv files, are resolved against
     * @param config the configuration
     * @param registry provides the protocols and the configured components
     * @param substitutor replaces variable references
     * @return the client
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable cannot be resolved
     * @throws IllegalArgumentException if a manual name is duplicated or a protocol type is unknown
     */
    public static UtcpClientImpl create(Path rootDir, UtcpClientConfig config, UtcpRegistry registry,
            VariableSubstitutor substitutor) {
        Objects.requireNonNull(rootDir, "rootDir");
        UtcpClientConfig resolved = new UtcpClientConfig(config.variables(), config.loadVariablesFrom().stream().map(
                loader -> loader.resolveAgainst(rootDir)).toList(), config.toolRepository(), config
                        .toolSearchStrategy(),
                config.postProcessing(), config.manualCallTemplates());
        UtcpClientImpl client = new UtcpClientImpl(rootDir, resolved, registry, substitutor);
        client.registerInitialManuals();
        return client;
    }

    private void registerInitialManuals() {
        List<CallTemplate> templates = config.manualCallTemplates();
        List<Outcome> outcomes = registerConcurrently(templates);
        RuntimeException failure = null;
        for (int i = 0; i < outcomes.size(); i++) {
            Throwable thrown = outcomes.get(i).failure();
            RegisterManualResult result = outcomes.get(i).result();
            if (thrown != null) {
                failure = addFailure(failure, thrown);
            } else if (!result.success()) {
                LOG.warn("Manual '{}' could not be registered: {}", templates.get(i).name(), result.errors());
            }
        }
        if (failure != null) {
            rollBack(outcomes, failure);
            throw failure;
        }
    }

    private void rollBack(List<Outcome> outcomes, RuntimeException failure) {
        for (Outcome outcome : outcomes) {
            RegisterManualResult result = outcome.result();
            if (!result.success()) {
                continue;
            }
            try {
                deregisterManual(result.manualCallTemplate().name());
            } catch (RuntimeException e) {
                failure.addSuppressed(e);
            }
        }
        try {
            close();
        } catch (RuntimeException e) {
            failure.addSuppressed(e);
        }
    }

    private static RuntimeException addFailure(@Nullable RuntimeException first, Throwable next) {
        RuntimeException asRuntime;
        if (next instanceof RuntimeException e) {
            asRuntime = e;
        } else {
            asRuntime = new UtcpException("Manual registration failed", next);
        }
        if (first == null) {
            return asRuntime;
        }
        first.addSuppressed(asRuntime);
        return first;
    }

    @Override
    public UtcpClientConfig config() {
        return config;
    }

    @Override
    public Path rootDir() {
        return rootDir;
    }

    @Override
    public RegisterManualResult registerManual(CallTemplate manualCallTemplate) {
        requireOpen();
        String manualName = ManualNames.normalize(manualCallTemplate.name());
        if (!manualsInRegistration.add(manualName)) {
            throw new IllegalArgumentException("Manual '" + manualName + "' is already being registered");
        }
        try {
            if (repository.getManualCallTemplate(manualName).isPresent()) {
                throw new IllegalArgumentException("Manual '" + manualName + "' is already registered");
            }
            Map<String, Object> map = new LinkedHashMap<>(registry.callTemplateToMap(manualCallTemplate));
            map.put("name", manualName);
            CallTemplate template = substituteCallTemplate(manualCallTemplate.callTemplateType(), map, manualName);
            CommunicationProtocol protocol = protocol(template.callTemplateType());
            RegisterManualResult result = fetchManual(protocol, template);
            if (!result.success()) {
                return result;
            }
            List<Tool> tools = allowedTools(template, result.manual().tools(), manualName);
            URI discoveryUrl = result.discoveryUrl();
            RegisterManualResult registered = new RegisterManualResult(template, result.manual().withTools(tools),
                    true, result.errors(), discoveryUrl);
            if (discoveryUrl != null) {
                discoveryUrls.put(manualName, discoveryUrl);
            }
            repository.saveManual(template, registered.manual());
            if (discoveryUrl == null) {
                discoveryUrls.remove(manualName);
            }
            return registered;
        } finally {
            manualsInRegistration.remove(manualName);
        }
    }

    /** Returns the tools whose protocol the manual allows, prefixed with the manual name; logs the others. */
    private List<Tool> allowedTools(CallTemplate template, List<Tool> fetched, String manualName) {
        List<Tool> tools = new ArrayList<>();
        for (Tool tool : fetched) {
            String toolType = tool.toolCallTemplate().callTemplateType();
            if (isAllowed(template, toolType)) {
                tools.add(prefixed(tool, manualName));
            } else {
                LOG.warn("Tool '{}' of manual '{}' uses the protocol '{}', which the manual does not allow; it is"
                        + " not registered", tool.name(), manualName, toolType);
            }
        }
        return tools;
    }

    /**
     * Asks the protocol for the manual. Only the failures a protocol meets while fetching (transport, format, security)
     * become a failed result; any other exception is a bug in the protocol and propagates rather than being reported as
     * if the server had failed.
     */
    private RegisterManualResult fetchManual(CommunicationProtocol protocol, CallTemplate template) {
        try {
            return protocol.registerManual(this, template);
        } catch (UtcpException | UncheckedIOException e) {
            LOG.warn("Protocol '{}' failed to fetch manual '{}'", template.callTemplateType(), template.name(), e);
            return RegisterManualResult.failure(template, List.of(String.valueOf(e)));
        }
    }

    /**
     * Registers the manuals concurrently. An exception from one registration is logged and reported as a failed result
     * for that manual so that the results of the others are not lost.
     *
     * @throws IllegalStateException if the client is closed
     */
    @Override
    public List<RegisterManualResult> registerManuals(List<? extends CallTemplate> manualCallTemplates) {
        requireOpen();
        List<Outcome> outcomes = registerConcurrently(manualCallTemplates);
        List<RegisterManualResult> results = new ArrayList<>(outcomes.size());
        for (int i = 0; i < outcomes.size(); i++) {
            results.add(resultOf(outcomes.get(i), manualCallTemplates.get(i)));
        }
        return results;
    }

    private static RegisterManualResult resultOf(Outcome outcome, CallTemplate template) {
        Throwable failure = outcome.failure();
        if (failure != null) {
            LOG.warn("Manual '{}' could not be registered", template.name(), failure);
        }
        return outcome.result();
    }

    private List<Outcome> registerConcurrently(List<? extends CallTemplate> templates) {
        List<Outcome> outcomes = new ArrayList<>(templates.size());
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<RegisterManualResult>> futures = new ArrayList<>(templates.size());
            for (CallTemplate template : templates) {
                futures.add(executor.submit(() -> registerManual(template)));
            }
            for (int i = 0; i < futures.size(); i++) {
                outcomes.add(await(futures.get(i), templates.get(i)));
            }
        }
        return outcomes;
    }

    private static Outcome await(Future<RegisterManualResult> future, CallTemplate template) {
        try {
            return new Outcome(future.get(), null);
        } catch (ExecutionException e) {
            return Outcome.thrown(template, Objects.requireNonNullElse(e.getCause(), e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return Outcome.thrown(template, e);
        }
    }

    @Override
    public boolean deregisterManual(String manualName) {
        String normalized = ManualNames.normalize(manualName);
        Optional<CallTemplate> template = repository.getManualCallTemplate(normalized);
        if (template.isEmpty()) {
            return false;
        }
        boolean removed = repository.removeManual(normalized);
        // The discovery URL stays: dropping it here would let a call that read a tool just before the removal skip the
        // loopback check. The next registration of the name replaces it.
        protocol(template.get().callTemplateType()).deregisterManual(this, template.get());
        return removed;
    }

    @Override
    public @Nullable Object callTool(String toolName, Map<String, ?> toolArgs) {
        requireOpen();
        PreparedCall call = prepare(toolName);
        Object result = call.protocol().callTool(this, toolName, toolArgs, call.toolCallTemplate());
        return postProcess(call, result);
    }

    @Override
    public ToolStream callToolStreaming(String toolName, Map<String, ?> toolArgs) {
        requireOpen();
        PreparedCall call = prepare(toolName);
        ToolStream stream = call.protocol().callToolStreaming(this, toolName, toolArgs, call.toolCallTemplate());
        if (postProcessors.isEmpty()) {
            return stream;
        }
        return stream.map(value -> postProcess(call, value));
    }

    private @Nullable Object postProcess(PreparedCall call, @Nullable Object result) {
        Object processed = result;
        for (ToolPostProcessor processor : postProcessors) {
            processed = processor.postProcess(this, call.tool(), call.manualCallTemplate(), processed);
        }
        return processed;
    }

    private PreparedCall prepare(String toolName) {
        Tool tool = registeredTool(toolName);
        String manualName = manualNameOf(toolName);
        CallTemplate manualCallTemplate = repository.getManualCallTemplate(manualName).orElseThrow(
                () -> new IllegalArgumentException("Manual '" + manualName + "' of tool '" + toolName
                        + "' is not registered"));
        String toolType = tool.toolCallTemplate().callTemplateType();
        if (!isAllowed(manualCallTemplate, toolType)) {
            throw new IllegalArgumentException("Tool '" + toolName + "' uses the protocol '" + toolType
                    + "', which manual '" + manualName + "' does not allow");
        }
        CallTemplate toolCallTemplate = substituteCallTemplate(toolType, registry.callTemplateToMap(tool
                .toolCallTemplate()), manualName);
        URI discoveryUrl = discoveryUrls.get(manualName);
        if (discoveryUrl != null) {
            TrustBoundary.requireNoLoopbackDeclarations(discoveryUrl, TrustBoundary.declaredEndpoints(registry
                    .callTemplateToMap(toolCallTemplate)), "tool '" + toolName + "' after variable substitution");
        }
        return new PreparedCall(tool, manualCallTemplate, toolCallTemplate, protocol(toolType));
    }

    @Override
    public List<Tool> searchTools(String query, int limit, @Nullable List<String> anyOfTagsRequired) {
        return searchStrategy.searchTools(repository, query, limit, anyOfTagsRequired);
    }

    /**
     * Returns the variables needed to register a manual and call its tools. When the manual call template needs no
     * variables, the manual is fetched from its protocol to inspect the tools, and the protocol is told to release it
     * again; only tools whose protocol the manual allows are considered.
     *
     * @throws UtcpException if the manual cannot be fetched
     */
    @Override
    public List<String> getRequiredVariablesForManualAndTools(CallTemplate manualCallTemplate) {
        String manualName = ManualNames.normalize(manualCallTemplate.name());
        Map<String, Object> map = new LinkedHashMap<>(registry.callTemplateToMap(manualCallTemplate));
        map.put("name", manualName);
        List<String> manualVariables = requiredVariables(manualCallTemplate.callTemplateType(), map, manualName);
        if (!manualVariables.isEmpty()) {
            return manualVariables;
        }
        CallTemplate template = registry.callTemplateFromMap(map);
        CommunicationProtocol protocol = protocol(template.callTemplateType());
        RegisterManualResult result = fetchManual(protocol, template);
        if (!result.success()) {
            throw new UtcpException("Manual '" + manualName + "' could not be fetched: " + result.errors());
        }
        try {
            return toolVariables(template, result.manual().tools(), manualName);
        } finally {
            protocol.deregisterManual(this, template);
        }
    }

    @Override
    public List<String> getRequiredVariablesForRegisteredTool(String toolName) {
        Tool tool = registeredTool(toolName);
        return requiredVariables(tool.toolCallTemplate().callTemplateType(), registry.callTemplateToMap(tool
                .toolCallTemplate()), manualNameOf(toolName));
    }

    /**
     * Closes the protocols this client created from factories. Shared protocol instances are not closed, because other
     * clients use them. Every protocol is asked to close even when an earlier one fails. Closing again does nothing.
     */
    @Override
    public void close() {
        closed.set(true);
        List<CommunicationProtocol> protocols = new ArrayList<>();
        // Removing through computeIfPresent hands each protocol to exactly one of several concurrent close() calls.
        for (String type : List.copyOf(ownedProtocols.keySet())) {
            ownedProtocols.computeIfPresent(type, (key, protocol) -> {
                protocols.add(protocol);
                return null;
            });
        }
        List<RuntimeException> failures = new ArrayList<>();
        for (CommunicationProtocol protocol : protocols) {
            try {
                protocol.close();
            } catch (RuntimeException e) {
                failures.add(e);
            }
        }
        if (!failures.isEmpty()) {
            throw new UtcpProtocolCloseException(failures, protocols.size());
        }
    }

    private Tool registeredTool(String toolName) {
        return repository.getTool(toolName).orElseThrow(() -> new IllegalArgumentException("Tool '" + toolName
                + "' is not registered"));
    }

    /** Substitutes variables in a call template, leaving the literal fields its type declares untouched. */
    private CallTemplate substituteCallTemplate(String type, Map<String, Object> map, String manualName) {
        List<String> literalPaths = registry.callTemplateLiteralFieldPaths(type);
        Object substituted = substitutor.substitute(removeLiteralFields(map, literalPaths), config, manualName);
        if (!(substituted instanceof Map<?, ?> substitutedMap)) {
            throw new IllegalStateException("The variable substitutor returned " + substituted + " for a map");
        }
        return registry.callTemplateFromMap(restoreLiteralFields(stringKeyedCopy(substitutedMap), map, literalPaths));
    }

    /** Returns the variables needed by the tools whose protocol the manual allows. */
    private List<String> toolVariables(CallTemplate template, List<Tool> tools, String manualName) {
        Set<String> variables = new LinkedHashSet<>();
        for (Tool tool : tools) {
            String toolType = tool.toolCallTemplate().callTemplateType();
            if (isAllowed(template, toolType)) {
                variables.addAll(requiredVariables(toolType, registry.callTemplateToMap(tool.toolCallTemplate()),
                        manualName));
            }
        }
        return List.copyOf(variables);
    }

    /** Lists the variables of a call template, without the literal fields its type declares. */
    private List<String> requiredVariables(String type, Map<String, Object> map, String manualName) {
        return substitutor.findRequiredVariables(removeLiteralFields(map, registry.callTemplateLiteralFieldPaths(type)),
                manualName);
    }

    private CommunicationProtocol protocol(String type) {
        Optional<CommunicationProtocol> shared = registry.communicationProtocol(type);
        if (shared.isPresent()) {
            return shared.get();
        }
        Supplier<? extends CommunicationProtocol> factory = registry.communicationProtocolFactory(type).orElseThrow(
                () -> new IllegalArgumentException("No communication protocol is registered for '" + type
                        + "'; registered: " + registry.communicationProtocolTypes()));
        return ownedProtocol(type, factory);
    }

    /**
     * Returns the protocol this client created from a factory, creating it on first use.
     *
     * <p>
     * The factory runs outside the map: {@code computeIfAbsent} would run it under a bin lock of the map, and a factory
     * that blocks (opening a connection, starting a process) would pin the virtual thread to its carrier. When two
     * threads create the protocol at once, the one that loses the race closes its instance.
     */
    private CommunicationProtocol ownedProtocol(String type, Supplier<? extends CommunicationProtocol> factory) {
        CommunicationProtocol existing = ownedProtocols.get(type);
        if (existing != null) {
            return existing;
        }
        requireOpen();
        CommunicationProtocol created = factory.get();
        CommunicationProtocol winner = ownedProtocols.putIfAbsent(type, created);
        if (winner != null) {
            created.close();
            return winner;
        }
        if (closed.get() && ownedProtocols.remove(type, created)) {
            created.close();
            throw closedException();
        }
        return created;
    }

    private void requireOpen() {
        if (closed.get()) {
            throw closedException();
        }
    }

    private static IllegalStateException closedException() {
        return new IllegalStateException("The UTCP client is closed");
    }

    private static boolean isAllowed(CallTemplate manualCallTemplate, String toolType) {
        List<String> allowed = manualCallTemplate.allowedCommunicationProtocols();
        if (allowed == null || allowed.isEmpty()) {
            return manualCallTemplate.callTemplateType().equals(toolType);
        }
        return allowed.contains(toolType);
    }

    private static Tool prefixed(Tool tool, String manualName) {
        String prefix = manualName + TOOL_NAME_SEPARATOR;
        if (tool.name().startsWith(prefix)) {
            return tool;
        }
        return tool.withName(prefix + tool.name());
    }

    private static String manualNameOf(String toolName) {
        int separator = toolName.indexOf(TOOL_NAME_SEPARATOR);
        if (separator < 0) {
            return toolName;
        }
        return toolName.substring(0, separator);
    }

    /**
     * Returns a copy of a call template object without the literal fields at the given paths, so that the substitutor
     * never sees them. Removing the fields, rather than asking the substitutor to skip them, keeps the
     * {@link VariableSubstitutor} interface unchanged for existing implementations. Objects and arrays on the paths are
     * copied; everything else is shared.
     */
    private static Map<String, Object> removeLiteralFields(Map<String, ?> map, List<String> paths) {
        Map<String, Object> result = stringKeyedCopy(map);
        for (String path : paths) {
            result = removeAt(result, pathSegments(path), 0);
        }
        return result;
    }

    /**
     * Returns a copy of {@code target} with the literal fields at the given paths taken from {@code original}. The
     * target must have the shape of {@code removeLiteralFields(original, paths)}: the same arrays with the same lengths
     * on every path.
     *
     * @throws IllegalStateException if an array on a path changed its length
     */
    private static Map<String, Object> restoreLiteralFields(Map<String, ?> target, Map<String, ?> original,
            List<String> paths) {
        Map<String, Object> result = stringKeyedCopy(target);
        for (String path : paths) {
            result = restoreAt(result, original, pathSegments(path), 0);
        }
        return result;
    }

    /** Splits a literal field path at every dot, keeping empty segments. */
    private static String[] pathSegments(String path) {
        List<String> segments = new ArrayList<>();
        int start = 0;
        int dot = path.indexOf('.');
        while (dot >= 0) {
            segments.add(path.substring(start, dot));
            start = dot + 1;
            dot = path.indexOf('.', start);
        }
        segments.add(path.substring(start));
        return segments.toArray(String[]::new);
    }

    private static Map<String, Object> removeAt(Map<?, ?> map, String[] segments, int index) {
        Map<String, Object> copy = stringKeyedCopy(map);
        String key = key(segments[index]);
        if (index == segments.length - 1) {
            copy.remove(key);
            return copy;
        }
        Object child = copy.get(key);
        if (isArray(segments[index]) && child instanceof List<?> list) {
            List<@Nullable Object> elements = new ArrayList<>(list.size());
            list.forEach(element -> elements.add(removeInElement(element, segments, index + 1)));
            copy.put(key, elements);
        } else if (!isArray(segments[index]) && child instanceof Map<?, ?> childMap) {
            copy.put(key, removeAt(childMap, segments, index + 1));
        }
        return copy;
    }

    /** Removes the rest of a path from an array element; an element that is not an object has no such field. */
    private static @Nullable Object removeInElement(@Nullable Object element, String[] segments, int index) {
        if (element instanceof Map<?, ?> map) {
            return removeAt(map, segments, index);
        }
        return element;
    }

    private static Map<String, Object> restoreAt(Map<?, ?> target, Map<?, ?> original, String[] segments, int index) {
        Map<String, Object> copy = stringKeyedCopy(target);
        String key = key(segments[index]);
        if (index == segments.length - 1) {
            if (original.containsKey(key)) {
                copy.put(key, original.get(key));
            }
            return copy;
        }
        Object child = copy.get(key);
        Object originalChild = original.get(key);
        if (isArray(segments[index]) && child instanceof List<?> list && originalChild instanceof List<?> originals) {
            copy.put(key, restoreElements(key, list, originals, segments, index + 1));
        } else if (!isArray(segments[index]) && child instanceof Map<?, ?> childMap
                && originalChild instanceof Map<?, ?> originalMap) {
            copy.put(key, restoreAt(childMap, originalMap, segments, index + 1));
        }
        return copy;
    }

    /**
     * Restores the rest of a path in an array element; only an object that was an object before substitution can hold a
     * literal field.
     */
    private static @Nullable Object restoreInElement(@Nullable Object target, @Nullable Object original,
            String[] segments, int index) {
        if (target instanceof Map<?, ?> targetMap && original instanceof Map<?, ?> originalMap) {
            return restoreAt(targetMap, originalMap, segments, index);
        }
        return target;
    }

    private static List<@Nullable Object> restoreElements(String key, List<?> list, List<?> originals,
            String[] segments, int index) {
        if (list.size() != originals.size()) {
            throw new IllegalStateException("The array '" + key + "' changed its length during substitution");
        }
        List<@Nullable Object> elements = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            elements.add(restoreInElement(list.get(i), originals.get(i), segments, index));
        }
        return elements;
    }

    private static boolean isArray(String segment) {
        return segment.endsWith(ARRAY_SUFFIX);
    }

    private static String key(String segment) {
        if (isArray(segment)) {
            return segment.substring(0, segment.length() - ARRAY_SUFFIX.length());
        }
        return segment;
    }

    private static Map<String, Object> stringKeyedCopy(Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((k, v) -> copy.put(String.valueOf(k), v));
        return copy;
    }

    /**
     * Everything needed to call a tool, checked and substituted.
     *
     * @param tool the registered tool
     * @param manualCallTemplate the call template of the tool's manual
     * @param toolCallTemplate the tool call template with variables substituted
     * @param protocol the protocol that handles the tool call template
     */
    private record PreparedCall(Tool tool, CallTemplate manualCallTemplate, CallTemplate toolCallTemplate,
            CommunicationProtocol protocol) {
    }

    /**
     * The outcome of one registration: the result it returned, or the exception it threw together with the failed
     * result that reports it.
     *
     * @param result the result; a failed result naming the exception when the registration threw
     * @param failure the exception, or {@code null} when a result was returned
     */
    private record Outcome(RegisterManualResult result, @Nullable Throwable failure) {

        /**
         * Returns the outcome of a registration that threw.
         *
         * @param template the manual call template that was being registered
         * @param failure the exception
         * @return the outcome
         */
        static Outcome thrown(CallTemplate template, Throwable failure) {
            return new Outcome(RegisterManualResult.failure(template, List.of(String.valueOf(failure))), failure);
        }
    }
}

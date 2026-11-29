package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.HealthCheckAssistantApplication;
import org.apache.coyote.AbstractProtocol;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.embedded.tomcat.TomcatWebServer;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.net.ConnectException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.NoRouteToHostException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Stage 07B W3 test tool: starts the real application with its embedded Tomcat listening on a real TCP port, for tests
 * that must go through the network stack (never MockMvc). The listener is bound to {@code 127.0.0.1}; the port is chosen
 * by the operating system unless a test asks for a specific one.
 *
 * <p>Offline tests may replace the {@code oraclePlanStoreApiService} bean with one over the H2 test double; the
 * replacement still runs {@link OraclePlanStoreApiConfiguration#requireIsolated} first. Every other bean, the security
 * filter chains and the startup isolation check are the application's own. {@link #close()} stops the server and
 * verifies that the port and the connector threads are released.</p>
 */
final class PlanStoreHttpServer implements AutoCloseable {
    static final String LOOPBACK = "127.0.0.1";
    private static final String SERVICE_BEAN = "oraclePlanStoreApiService";

    private final ConfigurableApplicationContext context;
    private final int port;
    /** Name prefix of this connector's threads (Tomcat names them before an OS-chosen port is known). */
    private final String threadPrefix;

    private PlanStoreHttpServer(ConfigurableApplicationContext context) {
        this.context = context;
        this.port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
        String name = protocol().getName().replace("\"", "");
        this.threadPrefix = name.endsWith("-" + port) && name.contains("-auto-") ? name.substring(0, name.length() - ("-" + port).length()) : name;
    }

    private AbstractProtocol<?> protocol() {
        var tomcat = ((TomcatWebServer) ((ServletWebServerApplicationContext) context).getWebServer()).getTomcat();
        var connectors = tomcat.getService().findConnectors();
        if (connectors.length != 1) throw new IllegalStateException("expected exactly one connector, found " + connectors.length);
        if (connectors[0].getLocalPort() != port) throw new IllegalStateException("connector port differs from the server port");
        return (AbstractProtocol<?>) connectors[0].getProtocolHandler();
    }

    /** Settings shared by every offline launch: plan-store test mode, loopback, demos off, nothing reachable. */
    static Map<String, String> offlineSettings() {
        var settings = new LinkedHashMap<String, String>();
        settings.put("server.address", LOOPBACK);
        settings.put("server.port", "0");
        settings.put("server.forward-headers-strategy", "none");
        settings.put("spring.datasource.url", "jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE");
        settings.put("spring.datasource.password", "unused-test-placeholder");
        settings.put("HC_PLANSTORE_ORACLE_ENABLED", "true");
        settings.put("SCHEDULER_ORACLE_SCHEMA", "HEALTH_CHECK_TEST");
        settings.put("SCHEDULER_ORACLE_URL", "jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE");
        settings.put("SCHEDULER_ORACLE_USERNAME", "SYNTHETIC_READER");
        settings.put("SCHEDULER_ORACLE_PASSWORD", "synthetic-placeholder");
        settings.put("SCHEDULER_ORACLE_WRITER_URL", "jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE");
        settings.put("SCHEDULER_ORACLE_WRITER_USERNAME", "SYNTHETIC_WRITER");
        settings.put("SCHEDULER_ORACLE_WRITER_PASSWORD", "synthetic-placeholder");
        settings.put("V2_SCHEDULER_INTEGRATED_ENABLED", "false");
        settings.put("V2_SCHEDULER_DEMO_ENABLED", "false");
        settings.put("V2_DRAFT_SESSION_WRITE_ENABLED", "false");
        settings.put("spring.main.banner-mode", "off");
        return settings;
    }

    /**
     * Starts the application with profiles {@code v2-local-dev} and {@code scheduler-oracle-test}. Settings are passed as
     * command-line arguments (they outrank the application's YAML). {@code environment} replaces this context's
     * system-environment source (null keeps the real one, for the Oracle run). {@code service} (null keeps the real bean)
     * replaces the API service.
     */
    static PlanStoreHttpServer start(Map<String, String> settings, ApplicationContextInitializer<ConfigurableApplicationContext> environment,
                                     Supplier<OraclePlanStoreApiService> service) {
        var args = settings.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue()).toArray(String[]::new);
        var builder = new SpringApplicationBuilder(HealthCheckAssistantApplication.class)
                .profiles("v2-local-dev", "scheduler-oracle-test")
                .registerShutdownHook(false);
        var initializers = new ArrayList<ApplicationContextInitializer<?>>();
        if (environment != null) initializers.add(environment);
        if (service != null) initializers.add(context -> context.addBeanFactoryPostProcessor(replaceService(service)));
        builder.initializers(initializers.toArray(ApplicationContextInitializer[]::new));
        return new PlanStoreHttpServer(builder.run(args));
    }

    /** Runs after every registry post-processor, so the configuration class's bean definition already exists. */
    private static BeanFactoryPostProcessor replaceService(Supplier<OraclePlanStoreApiService> service) {
        return factory -> {
            var registry = (BeanDefinitionRegistry) factory;
            if (!registry.containsBeanDefinition(SERVICE_BEAN)) return; // the mode is off: nothing to replace
            var environment = factory.getBean(Environment.class);
            registry.removeBeanDefinition(SERVICE_BEAN);
            registry.registerBeanDefinition(SERVICE_BEAN, new RootBeanDefinition(OraclePlanStoreApiService.class, () -> {
                OraclePlanStoreApiConfiguration.requireIsolated(environment);
                return service.get();
            }));
        };
    }

    ConfigurableApplicationContext context() { return context; }

    int port() { return port; }

    /** The address the Tomcat connector is actually bound to (not the configured string). */
    InetAddress boundAddress() { return protocol().getAddress(); }

    /** Live threads of this server's connector. */
    List<String> threads() { return threadsNamed(threadPrefix + "-"); }

    @Override public void close() {
        context.close();
        awaitReleased(port, threadPrefix + "-");
    }

    // ---------------------------------------------------------------- network-level checks (real sockets)

    /** True if a TCP connection to {@code address:port} is accepted. Refused, unreachable or timed out is false. */
    static boolean accepts(InetAddress address, int port) {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), 1_500);
            return true;
        } catch (ConnectException | NoRouteToHostException | SocketTimeoutException refused) {
            return false;
        } catch (IOException other) {
            return false;
        }
    }

    /** Every address of every interface that is up and not loopback (IPv4 and IPv6). */
    static List<InetAddress> otherInterfaceAddresses() {
        var addresses = new ArrayList<InetAddress>();
        try {
            for (var nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (var address : Collections.list(nic.getInetAddresses())) {
                    if (address.isLoopbackAddress()) continue;
                    if (address instanceof Inet6Address v6 && v6.isLinkLocalAddress() && v6.getScopeId() == 0) continue;
                    addresses.add(address);
                }
            }
        } catch (SocketException e) {
            throw new IllegalStateException("cannot list network interfaces", e);
        }
        return addresses;
    }

    /** Live threads of a Tomcat connector configured with this fixed port (named after the bound address and port). */
    static List<String> connectorThreads(int port) {
        var marker = "-" + port + "-";
        return Thread.getAllStackTraces().keySet().stream().filter(Thread::isAlive).map(Thread::getName)
                .filter(name -> name.startsWith("http-nio-") && name.contains(marker)).toList();
    }

    static List<String> threadsNamed(String prefix) {
        return Thread.getAllStackTraces().keySet().stream().filter(Thread::isAlive).map(Thread::getName)
                .filter(name -> name.startsWith(prefix)).toList();
    }

    /**
     * Waits until nothing accepts on the loopback port, no connector thread is left and the port can be bound again;
     * fails otherwise.
     */
    static void awaitReleased(int port) { awaitReleased(port, null); }

    static void awaitReleased(int port, String threadPrefix) {
        long deadline = System.nanoTime() + 10_000_000_000L;
        String why;
        do {
            why = null;
            if (accepts(loopback(), port)) why = "still accepting connections";
            else if (!connectorThreads(port).isEmpty()) why = "connector threads alive: " + connectorThreads(port);
            else if (threadPrefix != null && !threadsNamed(threadPrefix).isEmpty()) why = "connector threads alive: " + threadsNamed(threadPrefix);
            else if (!bindable(port)) why = "port cannot be bound again";
            if (why == null) return;
            try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
        } while (System.nanoTime() < deadline);
        throw new IllegalStateException("port " + port + " was not released: " + why);
    }

    static boolean bindable(int port) {
        try (var probe = new ServerSocket()) {
            probe.setReuseAddress(true); // as Tomcat does: TIME_WAIT from closed connections is not "in use"
            probe.bind(new InetSocketAddress(loopback(), port));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** A loopback port that is free right now (the probe socket is closed before returning). */
    static int freePort() {
        try (var probe = new ServerSocket(0, 1, loopback())) {
            return probe.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static InetAddress loopback() {
        try {
            return InetAddress.getByAddress(new byte[] {127, 0, 0, 1});
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}

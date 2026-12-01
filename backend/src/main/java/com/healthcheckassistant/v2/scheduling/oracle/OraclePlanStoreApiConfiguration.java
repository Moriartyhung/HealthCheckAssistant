package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.security.V2DraftSessionSettings;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLNonTransientConnectionException;

import java.util.Locale;
import java.util.Set;

/**
 * Stage 07B W1: the only place an {@link OraclePlanStore} is created at runtime, and only for the isolated test owner.
 *
 * <p>Requires profile {@value #PROFILE} <b>and</b> {@code HC_PLANSTORE_ORACLE_ENABLED=true}; without both, nothing here
 * exists. Startup is refused when the synthetic demos are enabled in the same process, when the production scheduling
 * profile is active, or when the writer settings are missing, not Thin JDBC, a privileged/owner/reader account, or the
 * same account as the reader.</p>
 *
 * <p>The writer {@link DriverManagerDataSource} and its transaction manager are private to the store and are not beans;
 * creating them opens no connection. The only store-related bean is {@link OraclePlanStoreApiService}, which is not a
 * {@code PlanStore}.</p>
 *
 * <p>W2 isolation from {@code HEALTH_CHECK}: in this mode the application {@link DataSource} (V1 and every V2
 * {@code JdbcTemplate}, including the draft-session writer) is replaced by one that refuses every connection, so no other
 * code in the process can reach {@code HEALTH_CHECK} whatever {@code spring.datasource} says. After startup the context
 * is checked: exactly that DataSource, no synthetic demo service, draft-session writes disabled; otherwise startup
 * fails. Startup also requires a literal loopback bind with forwarded headers disabled.</p>
 */
@Configuration(proxyBeanMethods = false)
@Profile(OraclePlanStoreApiConfiguration.PROFILE)
@ConditionalOnProperty(name = OraclePlanStoreApiConfiguration.ENABLE, havingValue = "true")
class OraclePlanStoreApiConfiguration {
    static final String PROFILE = "scheduler-oracle-test";
    static final String ENABLE = "HC_PLANSTORE_ORACLE_ENABLED";
    static final String WRITER_URL = "SCHEDULER_ORACLE_WRITER_URL";
    static final String WRITER_USERNAME = "SCHEDULER_ORACLE_WRITER_USERNAME";
    static final String WRITER_PASSWORD = "SCHEDULER_ORACLE_WRITER_PASSWORD";
    /** Accounts that must never write through this API: SYS, owners and the Stage 06 reader. */
    private static final Set<String> FORBIDDEN_WRITERS = Set.of("SYS", "SYSTEM", "HEALTH_CHECK", "HEALTH_CHECK_TEST",
            "HC_SCHED_TEST_RO");
    /** Switches of other features that hold state or write; none may share a process with the Oracle store. */
    private static final Set<String> DEMO_SWITCHES = Set.of("V2_SCHEDULER_INTEGRATED_ENABLED", "V2_SCHEDULER_DEMO_ENABLED",
            "V2_DRAFT_SESSION_WRITE_ENABLED");
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "::1", "[::1]");

    /** Replaces the application DataSource in this mode: V1 and every V2 JdbcTemplate can no longer reach any schema. */
    @Bean
    DataSource planStoreIsolatedDataSource() {
        return new IsolatedDataSource();
    }

    static final class IsolatedDataSource extends AbstractDataSource {
        @Override public Connection getConnection() throws SQLNonTransientConnectionException {
            throw new SQLNonTransientConnectionException("The application DataSource is disabled in the plan-store test mode");
        }
        @Override public Connection getConnection(String username, String password) throws SQLNonTransientConnectionException {
            return getConnection();
        }
    }

    /** Fails startup unless the process provably cannot write HEALTH_CHECK through any other path. */
    @Bean
    static SmartInitializingSingleton planStoreIsolationCheck(ListableBeanFactory beans) {
        return () -> {
            var dataSources = beans.getBeansOfType(DataSource.class);
            if (dataSources.size() != 1 || !(dataSources.values().iterator().next() instanceof IsolatedDataSource)) {
                throw new IllegalStateException("The plan-store test mode requires the isolated application DataSource only");
            }
            if (beans.containsBeanDefinition("integratedDemoService") || beans.containsBeanDefinition("integratedDemoDataSource")) {
                throw new IllegalStateException("The plan-store API cannot run with the synthetic scheduling demo");
            }
            for (var draft : beans.getBeansOfType(V2DraftSessionSettings.class).values()) {
                if (draft.enabled()) throw new IllegalStateException("The plan-store API cannot run with draft-session writes");
            }
        };
    }

    @Bean
    OraclePlanStoreApiService oraclePlanStoreApiService(Environment environment) {
        requireIsolated(environment);
        var schema = OracleSchedulingSchema.forEnvironment(PROFILE, environment.getProperty("SCHEDULER_ORACLE_SCHEMA"));
        String url = required(environment, WRITER_URL);
        String username = required(environment, WRITER_USERNAME);
        String password = required(environment, WRITER_PASSWORD);
        if (!url.startsWith("jdbc:oracle:thin:@")) throw new IllegalArgumentException("Plan-store writer requires a Thin JDBC URL");
        String writer = username.strip().toUpperCase(Locale.ROOT);
        String reader = environment.getProperty("SCHEDULER_ORACLE_USERNAME", "").strip().toUpperCase(Locale.ROOT);
        if (FORBIDDEN_WRITERS.contains(writer) || writer.equals(reader)) {
            throw new IllegalArgumentException("Plan-store writer must be a dedicated test writer account");
        }
        var dataSource = new DriverManagerDataSource(url, username, password);
        var transactions = new DataSourceTransactionManager(dataSource);
        var store = OraclePlanStore.forTestOwner(dataSource, transactions, PROFILE, schema.name());
        return new OraclePlanStoreApiService(store, new PlanStoreDirectory.Oracle(new JdbcTemplate(dataSource), schema));
    }

    /** Mutual exclusion with the synthetic demos, draft-session writes and the production profile; loopback bind only. */
    static void requireIsolated(Environment environment) {
        if (environment.acceptsProfiles(Profiles.of("scheduler-oracle-production"))) {
            throw new IllegalStateException("The plan-store API is limited to the isolated test environment");
        }
        if (!LOOPBACK.contains(environment.getProperty("server.address", ""))
                || !"none".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy", ""))) {
            throw new IllegalStateException("The plan-store API requires a literal loopback bind with forwarded headers disabled");
        }
        for (var key : DEMO_SWITCHES) {
            if ("true".equalsIgnoreCase(environment.getProperty(key, "false").strip())) {
                throw new IllegalStateException("The plan-store API cannot run with the synthetic demos or draft-session writes");
            }
        }
    }

    private static String required(Environment environment, String key) {
        String value = environment.getProperty(key);
        // Never echo a configured value.
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing plan-store setting " + key);
        return value;
    }
}

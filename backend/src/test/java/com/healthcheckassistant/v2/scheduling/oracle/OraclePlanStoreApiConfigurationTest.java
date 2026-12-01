package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Stage 07B W1 bean activation. Offline: the writer URL points at a closed local port and must never be dialled,
 * because building the store opens no connection.
 */
class OraclePlanStoreApiConfigurationTest {
    private static final String[] WRITER = {"SCHEDULER_ORACLE_SCHEMA=HEALTH_CHECK_TEST",
            "SCHEDULER_ORACLE_WRITER_URL=jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE",
            "SCHEDULER_ORACLE_WRITER_USERNAME=SYNTHETIC_WRITER", "SCHEDULER_ORACLE_WRITER_PASSWORD=synthetic-placeholder",
            "SCHEDULER_ORACLE_USERNAME=SYNTHETIC_READER", "server.address=127.0.0.1", "server.forward-headers-strategy=none"};

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(OraclePlanStoreApiConfiguration.class, OraclePlanStoreApiController.class);

    private ApplicationContextRunner enabled(String... extra) {
        return runner.withPropertyValues("spring.profiles.active=scheduler-oracle-test", "HC_PLANSTORE_ORACLE_ENABLED=true")
                .withPropertyValues(WRITER).withPropertyValues(extra);
    }

    @Test void nothingExistsByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(OraclePlanStoreApiService.class);
            assertThat(context).doesNotHaveBean(OraclePlanStoreApiController.class);
            assertThat(context).doesNotHaveBean(PlanStore.class);
        });
    }

    @Test void theProfileAloneOrTheSwitchAloneIsNotEnough() {
        runner.withPropertyValues("spring.profiles.active=scheduler-oracle-test").withPropertyValues(WRITER)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(OraclePlanStoreApiService.class)
                        .doesNotHaveBean(OraclePlanStoreApiController.class));
        runner.withPropertyValues("HC_PLANSTORE_ORACLE_ENABLED=true").withPropertyValues(WRITER)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(OraclePlanStoreApiService.class)
                        .doesNotHaveBean(OraclePlanStoreApiController.class));
        runner.withPropertyValues("spring.profiles.active=scheduler-oracle-test", "HC_PLANSTORE_ORACLE_ENABLED=false")
                .withPropertyValues(WRITER)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(OraclePlanStoreApiService.class));
        runner.withPropertyValues("spring.profiles.active=scheduler-oracle-production", "HC_PLANSTORE_ORACLE_ENABLED=true")
                .withPropertyValues(WRITER)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(OraclePlanStoreApiService.class));
    }

    @Test void bothStartTheApiWithoutConnectingAndWithoutAGeneralPlanStore() {
        enabled().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(OraclePlanStoreApiService.class);
            assertThat(context).hasSingleBean(OraclePlanStoreApiController.class);
            // The store, its writer DataSource and its transaction manager stay private: nothing else can inject them.
            assertThat(context).doesNotHaveBean(PlanStore.class);
            assertThat(context).doesNotHaveBean(OraclePlanStore.class);
            assertThat(context).doesNotHaveBean(PlatformTransactionManager.class);
            assertThat(context).doesNotHaveBean(DataSourceTransactionManager.class);
            // The only DataSource bean is the isolated one: the application (V1, V2 JdbcTemplate) cannot reach any schema.
            assertThat(context).hasSingleBean(DataSource.class);
            assertThat(context.getBean(DataSource.class)).isInstanceOf(OraclePlanStoreApiConfiguration.IsolatedDataSource.class);
            assertThatThrownBy(() -> context.getBean(DataSource.class).getConnection()).isInstanceOf(java.sql.SQLException.class);
        });
    }

    @Test void theSyntheticDemosAndTheProductionProfileAreRefused() {
        enabled("V2_SCHEDULER_INTEGRATED_ENABLED=true").run(context -> assertThat(context).hasFailed());
        enabled("V2_SCHEDULER_DEMO_ENABLED=true").run(context -> assertThat(context).hasFailed());
        enabled("V2_SCHEDULER_DEMO_ENABLED=TRUE ").run(context -> assertThat(context).hasFailed());
        enabled("spring.profiles.active=scheduler-oracle-test,scheduler-oracle-production")
                .run(context -> assertThat(context).hasFailed());
        enabled("V2_DRAFT_SESSION_WRITE_ENABLED=true").run(context -> assertThat(context).hasFailed());
        enabled("V2_SCHEDULER_INTEGRATED_ENABLED=false", "V2_SCHEDULER_DEMO_ENABLED=false")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(OraclePlanStoreApiService.class));
    }

    @Test void onlyALiteralLoopbackBindWithoutForwardedHeadersIsAccepted() {
        for (var address : new String[] {"", "0.0.0.0", "192.168.1.10", "localhost"}) {
            enabled("server.address=" + address).run(context -> assertThat(context).as(address).hasFailed());
        }
        enabled("server.forward-headers-strategy=native").run(context -> assertThat(context).hasFailed());
        enabled("server.forward-headers-strategy=").run(context -> assertThat(context).hasFailed());
        enabled("server.address=::1").run(context -> assertThat(context).hasNotFailed());
    }

    @Test void anotherDataSourceOrTheDemoInTheSameContextFailsStartup() {
        enabled().withBean("integratedDemoDataSource", DataSource.class, OraclePlanStoreApiConfiguration.IsolatedDataSource::new)
                .run(context -> assertThat(context).hasFailed());
        enabled().withBean("otherDataSource", DataSource.class, () -> new org.springframework.jdbc.datasource.SimpleDriverDataSource())
                .run(context -> assertThat(context).hasFailed());
    }

    @Test void writerSettingsAreRequiredAndRestricted() {
        enabled("SCHEDULER_ORACLE_WRITER_URL=").run(context -> assertThat(context).hasFailed());
        enabled("SCHEDULER_ORACLE_WRITER_USERNAME=").run(context -> assertThat(context).hasFailed());
        enabled("SCHEDULER_ORACLE_WRITER_PASSWORD=").run(context -> assertThat(context).hasFailed());
        enabled("SCHEDULER_ORACLE_WRITER_URL=jdbc:h2:mem:not-oracle").run(context -> assertThat(context).hasFailed());
        enabled("SCHEDULER_ORACLE_SCHEMA=HEALTH_CHECK").run(context -> assertThat(context).hasFailed());
        enabled("SCHEDULER_ORACLE_SCHEMA=").run(context -> assertThat(context).hasFailed());
        for (var account : new String[] {"SYS", "system", "HEALTH_CHECK", "health_check_test", "HC_SCHED_TEST_RO", " SYNTHETIC_READER"}) {
            enabled("SCHEDULER_ORACLE_WRITER_USERNAME=" + account)
                    .run(context -> assertThat(context).as(account).hasFailed());
        }
    }

    @Test void startupFailuresNeverEchoTheSecret() {
        enabled("SCHEDULER_ORACLE_WRITER_USERNAME=SYS").run(context -> {
            assertThat(context).hasFailed();
            for (Throwable cause = context.getStartupFailure(); cause != null; cause = cause.getCause()) {
                assertThat(String.valueOf(cause.getMessage())).doesNotContain("synthetic-placeholder");
            }
        });
    }
}

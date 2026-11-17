package com.healthcheckassistant.v2.scheduling.oracle;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class OracleSchedulingConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(OracleSchedulingConfiguration.class);

    @Test void inactiveUnlessExplicitlyEnabled() {
        runner.run(context -> assertThat(context).doesNotHaveBean(OracleSchedulingReadRepository.class));
    }

    @Test void startupRejectsMissingSchemaAndWrongOwner() {
        runner.withPropertyValues("spring.profiles.active=scheduler-oracle-test")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("spring.profiles.active=scheduler-oracle-test",
                "SCHEDULER_ORACLE_SCHEMA=HEALTH_CHECK")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test void startupRejectsBothProfiles() {
        runner.withPropertyValues("spring.profiles.active=scheduler-oracle-test,scheduler-oracle-production")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test void explicitTestSettingsStartWithoutConnecting() {
        runner.withPropertyValues("spring.profiles.active=scheduler-oracle-test",
                "SCHEDULER_ORACLE_SCHEMA=HEALTH_CHECK_TEST", "SCHEDULER_ORACLE_URL=jdbc:oracle:thin:@synthetic",
                "SCHEDULER_ORACLE_USERNAME=SYNTHETIC_READER", "SCHEDULER_ORACLE_PASSWORD=synthetic-placeholder")
                .run(context -> {
                    var repo = context.getBean(OracleSchedulingReadRepository.class);
                    var version = new OracleSchedulingReadRepository.Version("5", "7", "9", "11", "13", "3");
                    assertThat(repo.read("101", version).status()).isEqualTo("ACCESS_DENIED");
                });
    }
}

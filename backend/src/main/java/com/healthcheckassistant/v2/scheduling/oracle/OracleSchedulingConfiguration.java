package com.healthcheckassistant.v2.scheduling.oracle;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Configuration(proxyBeanMethods = false)
@Profile({"scheduler-oracle-test", "scheduler-oracle-production"})
class OracleSchedulingConfiguration {
    @Bean
    OracleSchedulingReadRepository oracleSchedulingReadRepository(Environment environment) {
        boolean test = environment.acceptsProfiles(Profiles.of("scheduler-oracle-test"));
        boolean production = environment.acceptsProfiles(Profiles.of("scheduler-oracle-production"));
        if (test == production || (production && environment.acceptsProfiles(Profiles.of("v2-local-dev", "test")))) {
            throw new IllegalArgumentException("Conflicting scheduling Oracle profiles");
        }
        var schema = OracleSchedulingSchema.forEnvironment(test ? "scheduler-oracle-test" : "scheduler-oracle-production",
                environment.getProperty("SCHEDULER_ORACLE_SCHEMA"));
        return new OracleSchedulingReadRepository(schedulingDataSource(environment), schema);
    }

    DriverManagerDataSource schedulingDataSource(Environment environment) {
        String url = required(environment, "SCHEDULER_ORACLE_URL");
        if (!url.startsWith("jdbc:oracle:thin:@")) {
            throw new IllegalArgumentException("Scheduling Oracle requires a Thin JDBC URL");
        }
        return new DriverManagerDataSource(url, required(environment, "SCHEDULER_ORACLE_USERNAME"),
                required(environment, "SCHEDULER_ORACLE_PASSWORD"));
    }

    private static String required(Environment environment, String key) {
        String value = environment.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing scheduling Oracle setting " + key);
        }
        return value;
    }
}

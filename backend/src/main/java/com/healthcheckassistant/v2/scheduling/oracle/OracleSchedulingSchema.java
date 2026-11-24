package com.healthcheckassistant.v2.scheduling.oracle;

/** Only these configured owners can qualify scheduling SQL identifiers. */
enum OracleSchedulingSchema {
    HEALTH_CHECK, HEALTH_CHECK_TEST;

    static OracleSchedulingSchema forEnvironment(String profile, String schema) {
        var expected = switch (profile) {
            case "scheduler-oracle-test" -> HEALTH_CHECK_TEST;
            case "scheduler-oracle-production" -> HEALTH_CHECK;
            default -> throw new IllegalArgumentException("Invalid scheduling Oracle profile");
        };
        if (!expected.name().equals(schema)) {
            throw new IllegalArgumentException("Scheduling Oracle schema missing or incompatible with profile");
        }
        return expected;
    }

    String qualify(String sql) {
        return sql.replace("@OWNER@.", name() + ".");
    }
}

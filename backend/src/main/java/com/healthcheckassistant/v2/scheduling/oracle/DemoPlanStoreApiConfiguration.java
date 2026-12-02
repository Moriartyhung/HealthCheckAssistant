package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.scheduling.demo.IntegratedDemoPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import com.healthcheckassistant.v2.security.PlanStoreApiMode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * V2.1 A2: the plan-store API (P1–P4) in the synthetic demo mode of {@link PlanStoreApiMode} (profile
 * {@code v2-local-dev}, the integrated demo, {@code V2_DEMO_PLANSTORE_ENABLED=true}, Oracle switch off).
 *
 * <p>The same {@link OraclePlanStoreApiService} and controller as the Oracle test mode, over the integrated demo's state
 * ({@link IntegratedDemoPlanStore}) instead of Oracle: no DataSource, no JDBC, results stay {@code SYNTHETIC}. The
 * Oracle wiring ({@link OraclePlanStoreApiConfiguration}) is untouched and the two modes exclude each other.
 */
@Configuration(proxyBeanMethods = false)
@Conditional(PlanStoreApiMode.Demo.class)
class DemoPlanStoreApiConfiguration {

    @Bean
    OraclePlanStoreApiService demoPlanStoreApiService(IntegratedDemoPlanStore demo) {
        return new OraclePlanStoreApiService(demo, new DemoDirectory(demo));
    }

    /** Session and task facts from the demo fixture; actual times from the demo's simulated timeline. */
    static final class DemoDirectory implements PlanStoreDirectory {
        private final IntegratedDemoPlanStore demo;

        DemoDirectory(IntegratedDemoPlanStore demo) { this.demo = Objects.requireNonNull(demo); }

        @Override
        public Optional<SessionClock> session(String sessionId) {
            return demo.sessionId().equals(sessionId)
                    ? Optional.of(new SessionClock(demo.startsAt(), OffsetDateTime.now())) : Optional.empty();
        }

        @Override
        public Optional<String> sessionOfTask(String taskId) { return demo.sessionOfTask(taskId); }

        @Override
        public OptionalInt simulatedActualSec(String sessionId, PlanStore.Slot slot, boolean start) {
            return demo.simulatedActualSec(sessionId, slot, start);
        }
    }
}

package com.healthcheckassistant.v2.scheduling.demo;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static com.healthcheckassistant.v2.scheduling.demo.SchedulingAnalyticsSelection.Source.*;

class SchedulingAnalyticsSelectionTest {
    @Test void selectsOnlyVerifiedCandidatesByTheRequestedMinimum() {
        assertEquals(GENERAL_DISPATCH, SchedulingAnalyticsSelection.choose(10L, 11L));
        assertEquals(CP_SAT, SchedulingAnalyticsSelection.choose(10L, 9L));
        assertEquals(CP_SAT, SchedulingAnalyticsSelection.choose(10L, 10L));
        assertEquals(GENERAL_DISPATCH, SchedulingAnalyticsSelection.choose(10L, null));
        assertEquals(CP_SAT, SchedulingAnalyticsSelection.choose(null, 10L));
        assertEquals(NONE, SchedulingAnalyticsSelection.choose(null, null));
    }
}

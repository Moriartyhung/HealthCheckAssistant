package com.healthcheckassistant.v2.scheduling.contract;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** The Java and Python sides of hc-scheduler-dynamic/0.1 must declare the same explicit ceilings. */
class DynamicContractLimitsTest {
    @Test
    void javaAndPythonCeilingsMatch() throws Exception {
        String python = Files.readString(Path.of("../scheduler-offline/dynamic_contract.py"));
        assertEquals(DynamicReplanFlow.MAX_BYTES, constant(python, "MAX_BYTES"));
        assertEquals(DynamicReplanFlow.MAX_VISITS, constant(python, "MAX_VISITS"));
        assertEquals(DynamicReplanFlow.MAX_TASKS, constant(python, "MAX_TASKS"));
        assertEquals(DynamicReplanFlow.MAX_CANDIDATES, constant(python, "MAX_CANDIDATES"));
        assertEquals(DynamicReplanFlow.MAX_WALL_TIME_SEC, constant(python, "MAX_WALL_TIME_SEC"));
        assertEquals(2_000_000, DynamicReplanFlow.MAX_BYTES);
        assertEquals(30, DynamicReplanFlow.MAX_WALL_TIME_SEC);
    }

    @Test
    void oversizedDraftIsRejectedBeforePreparation() {
        var refusal = assertThrows(RuntimeException.class,
                () -> DynamicReplanFlow.prepare(new byte[DynamicReplanFlow.MAX_BYTES + 1]));
        assertTrue(refusal.getClass().getSimpleName().contains("Refusal") || refusal instanceof SchedulerContractException,
                refusal.toString());
    }

    private static int constant(String source, String name) {
        var match = Pattern.compile("(?m)^" + name + " = ([0-9_]+)$").matcher(source);
        assertTrue(match.find(), name);
        return Integer.parseInt(match.group(1).replace("_", ""));
    }
}

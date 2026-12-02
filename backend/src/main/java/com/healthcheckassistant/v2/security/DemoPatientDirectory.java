package com.healthcheckassistant.v2.security;

/** V2.1 U1: which synthetic patient ids exist in the running integrated demo (supplied by the demo, not by security). */
@FunctionalInterface
public interface DemoPatientDirectory {
    boolean exists(String patientId);
}

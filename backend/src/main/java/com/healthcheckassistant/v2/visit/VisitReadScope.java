package com.healthcheckassistant.v2.visit;

import java.util.*;

/** Immutable grants for exact (session, patient) pairs, supplied only by a trusted identity adapter. */
public record VisitReadScope(String subject, Map<String,Set<String>> patientsBySession) {
    public VisitReadScope {
        if(subject==null || subject.isBlank() || subject.codePoints().anyMatch(Character::isISOControl)
                || patientsBySession==null || patientsBySession.isEmpty()) throw invalid();
        var copy=new TreeMap<String,Set<String>>();
        int count=0;
        for(var entry:patientsBySession.entrySet()) {
            if(entry.getKey()==null || !entry.getKey().matches("[1-9][0-9]{0,18}")
                    || entry.getValue()==null || entry.getValue().isEmpty()) throw invalid();
            var patients=new TreeSet<String>();
            for(String patient:entry.getValue()) {
                if(patient==null || patient.isBlank() || !patient.equals(patient.strip())
                        || patient.codePointCount(0,patient.length())>20 || patient.codePoints().anyMatch(Character::isISOControl)) throw invalid();
                patients.add(patient);
            }
            count+=patients.size();
            if(count>256) throw invalid(); // Bounded IN lists and bind count; never truncate a grant.
            copy.put(entry.getKey(),Collections.unmodifiableSet(patients));
        }
        patientsBySession=Collections.unmodifiableMap(copy);
    }
    public Set<String> patients(String sessionId) { return patientsBySession.getOrDefault(sessionId,Set.of()); }
    public boolean allows(String sessionId,String patientId) { return patients(sessionId).contains(patientId); }
    @Override public String toString() { return "VisitReadScope[redacted]"; }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid visit read scope"); }
}

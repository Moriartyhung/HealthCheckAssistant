package com.healthcheckassistant.v2.visit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class VisitReadScopeTest {
    @Test void grantsArePairsNeverACartesianProductAndCannotBeMutated() {
        var patients=new HashSet<>(Set.of("SYNTHETIC-A"));
        var grants=new HashMap<String,Set<String>>();grants.put("1",patients);grants.put("2",Set.of("SYNTHETIC-B"));
        var scope=new VisitReadScope("reader",grants);
        patients.add("SYNTHETIC-B"); grants.clear();
        assertThat(scope.allows("1","SYNTHETIC-A")).isTrue();
        assertThat(scope.allows("1","SYNTHETIC-B")).isFalse();
        assertThat(scope.allows("2","SYNTHETIC-A")).isFalse();
        assertThat(scope.allows("3","SYNTHETIC-A")).isFalse();
        assertThatThrownBy(()->scope.patientsBySession().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(()->scope.patients("1").add("SYNTHETIC-B")).isInstanceOf(UnsupportedOperationException.class);
        assertThat(scope.toString()).doesNotContain("SYNTHETIC-A","reader");
    }
    @Test void emptyOrOversizedScopesFailClosed() {
        assertThatThrownBy(()->new VisitReadScope("reader",Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->new VisitReadScope("reader",Map.of("1",Set.of()))).isInstanceOf(IllegalArgumentException.class);
        var large=new HashSet<String>();for(int i=0;i<257;i++) large.add("SYNTH-"+i);
        assertThatThrownBy(()->new VisitReadScope("reader",Map.of("1",large))).isInstanceOf(IllegalArgumentException.class);
    }
    @ParameterizedTest @ValueSource(strings={""," ","01","0","-1","1 OR 1=1","10000000000000000000"})
    void malformedSessionGrantRejected(String session) {
        assertThatThrownBy(()->new VisitReadScope("reader",Map.of(session,Set.of("SYNTHETIC-A")))).isInstanceOf(IllegalArgumentException.class);
    }
    @ParameterizedTest @ValueSource(strings={""," "," leading","trailing ","SYNTH\nX","123456789012345678901"})
    void malformedPatientGrantRejected(String patient) {
        assertThatThrownBy(()->new VisitReadScope("reader",Map.of("1",Set.of(patient)))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void patientIdentifiersAreOpaqueNotNumericAndDefaultResolverNeverGrants() {
        var scope=new VisitReadScope("reader",Map.of("1",Set.of("SYNTHETIC-A")));
        assertThat(scope.allows("1","SYNTHETIC-A")).isTrue();
        assertThat(new DenyAllVisitScopeResolver().resolve(()->"reader")).isEmpty();
    }
}

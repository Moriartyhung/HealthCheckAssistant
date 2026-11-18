package com.healthcheckassistant.v2.scheduling.oracle;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OracleSchedulingFixtureTest {
    @Test
    void readsTheAcceptedManifestWithoutContactingOracle() throws Exception {
        var fixtures = OracleSchedulingFixture.load();
        assertThat(fixtures.keySet()).containsExactly("MAIN_AB", "MAIN_ABC", "GAP_A");
        var main = fixtures.get("MAIN_AB");
        assertThat(main.projections()).hasSize(12);
        assertThat(main.version().stateRev()).isEqualTo("9");
        assertThat(main.aliases()).containsEntry("SYN02F4C-P01", "synthetic-subject-1");
        assertThat(fixtures.get("GAP_A").projections().get("VISITS").sha256()).isNull();
    }

    @Test
    void hashesInManifestOrderWithExplicitNullsAndScaleZeroNumbers() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("COUNT", BigDecimal.valueOf(7));
        row.put("NAME", "abc");
        row.put("MISSING", null);
        var order = List.of("NAME", "MISSING", "COUNT");
        assertThat(OracleSchedulingFixture.digest(List.of(row), order))
                .isEqualTo("A8FB049FB062E6238F4CD056848DD8FDBA40A512564678DCD91AAF0B41C83A56");
        assertThat(OracleSchedulingFixture.digest(List.of(), order)).isNull();
        assertThatThrownBy(() -> OracleSchedulingFixture.digest(List.of(row), List.of("ABSENT")))
                .isInstanceOf(AssertionError.class);
        row.put("COUNT", new BigDecimal("7.0"));
        assertThatThrownBy(() -> OracleSchedulingFixture.digest(List.of(row), order))
                .isInstanceOf(AssertionError.class);
    }
}

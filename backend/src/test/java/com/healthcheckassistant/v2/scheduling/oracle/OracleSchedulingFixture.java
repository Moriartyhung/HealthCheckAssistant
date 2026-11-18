package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

final class OracleSchedulingFixture {
    private static final Path EXPECTED = Path.of("../docs/v2/phase-02b/health-check-test/synthetic-scheduling/expected.json");
    private static final String SOURCE_DIGEST =
            "737C815094E645489502A26D63740C5BD2B2A123F20FE5EBC09CDC3BC6FD3957";
    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSxxx", Locale.ROOT);
    static final List<String> INCOMPLETE = List.of("FORMAL_SOURCE_APPROVAL_UNVERIFIED",
            "DEMAND_AND_SELECTION_EVIDENCE_MISSING", "RULE_EXPANSION_AND_OBSERVATION_POLICY_UNVERIFIED");

    record Projection(int count, String sha256, List<String> fields) {}
    record Scenario(String sessionId, OracleSchedulingReadRepository.Version version,
                    Map<String, String> aliases, Map<String, Projection> projections) {}

    private OracleSchedulingFixture() {}

    static Map<String, Scenario> load() throws IOException {
        var manifest = new ObjectMapper().readTree(EXPECTED.toFile());
        assertThat(manifest.required("batch").textValue()).isEqualTo("SYNTH-02F4C-R1");
        assertThat(manifest.required("sourceDigest").textValue()).isEqualTo(SOURCE_DIGEST);
        var tableCounts = manifest.required("tableCounts");
        assertThat(tableCounts.size()).isEqualTo(28);
        int rows = 0;
        int populated = 0;
        for (var table : tableCounts) {
            int count = table.required("count").intValue();
            rows += count;
            if (count > 0) populated++;
        }
        assertThat(rows).isEqualTo(62);
        assertThat(populated).isEqualTo(22);
        var result = new LinkedHashMap<String, Scenario>();
        manifest.required("scenarios").fields().forEachRemaining(scenario -> {
            var node = scenario.getValue();
            var version = node.required("version");
            var aliases = new LinkedHashMap<String, String>();
            node.required("syntheticAliases").fields().forEachRemaining(alias -> {
                assertThat(alias.getKey()).matches("SYN02F4C-P0[1-3]");
                assertThat(alias.getValue().textValue()).matches("synthetic-subject-[1-3]");
                aliases.put(alias.getKey(), alias.getValue().textValue());
            });
            var projections = new LinkedHashMap<String, Projection>();
            node.required("projections").fields().forEachRemaining(projection -> {
                var item = projection.getValue();
                var fields = new ArrayList<String>();
                item.required("javaFields").forEach(field -> fields.add(field.textValue()));
                projections.put(projection.getKey(), new Projection(item.required("count").intValue(),
                        item.required("javaSha256").textValue(), List.copyOf(fields)));
            });
            result.put(scenario.getKey(), new Scenario(text(node, "sessionId"),
                    new OracleSchedulingReadRepository.Version(text(version, "rulesetId"),
                            text(version, "sessionRowVersion"), text(version, "stateRev"), text(version, "calendarRev"),
                            text(version, "calendarRowVersion"), text(version, "rulesetRowVersion")),
                    Map.copyOf(aliases), Map.copyOf(projections)));
        });
        assertThat(result.keySet()).containsExactly("MAIN_AB", "MAIN_ABC", "GAP_A");
        assertThat(result.get("MAIN_AB").sessionId()).isEqualTo("904400501");
        assertThat(result.get("MAIN_ABC").sessionId()).isEqualTo("904400501");
        assertThat(result.get("GAP_A").sessionId()).isEqualTo("904400502");
        return result;
    }

    static OracleSchedulingReadRepository.Facts assertBaseline(Scenario scenario,
                                                               OracleSchedulingReadRepository.Result result) {
        assertThat(result.status()).isEqualTo("DATA_INCOMPLETE");
        var issues = new ArrayList<>(INCOMPLETE);
        if (scenario.sessionId().equals("904400502")) {
            issues.addAll(List.of("SESSION_WINDOW_MISSING", "SCOPED_VISITS_MISSING", "SCOPED_TASKS_MISSING",
                    "CAPACITY_WINDOWS_MISSING"));
        }
        assertThat(result.issues()).containsExactlyElementsOf(issues);
        var facts = result.facts().orElseThrow();
        assertThat(facts.version()).isEqualTo(scenario.version());
        assertThat(facts.rows().keySet()).containsExactlyInAnyOrder(OracleSchedulingReadRepository.Relation.values());
        assertThat(scenario.projections()).hasSize(12);
        verifyProjection("SESSION", scenario.projections().get("SESSION"), List.of(facts.session()),
                OracleSchedulingLiveIT.HEADER);
        for (var relation : OracleSchedulingReadRepository.Relation.values()) {
            verifyProjection(relation.name(), scenario.projections().get(relation.name()), facts.rows().get(relation),
                    OracleSchedulingLiveIT.PROJECTIONS.get(relation));
        }
        for (var visit : facts.rows().get(OracleSchedulingReadRepository.Relation.VISITS)) {
            assertThat(visit).doesNotContainKey("PATIENT_ID");
            assertThat(scenario.aliases().values()).contains((String) visit.get("SUBJECT_REF"));
        }
        return facts;
    }

    private static void verifyProjection(String name, Projection projection, List<Map<String, Object>> rows,
                                         String metadataContract) {
        assertThat(rows).as(name + " count").hasSize(projection.count());
        var types = new HashMap<String, String>();
        for (var field : metadataContract.strip().split("\\s+")) {
            var parts = field.split(":");
            types.put(parts[0], parts.length == 1 ? "TEXT" : parts[1]);
        }
        if (name.equals("VISITS")) {
            types.remove("PATIENT_ID");
            types.put("SUBJECT_REF", "TEXT");
        }
        assertThat(types.keySet()).containsExactlyInAnyOrderElementsOf(projection.fields());
        for (var row : rows) {
            assertThat(row.keySet()).as(name + " fields").containsExactlyInAnyOrderElementsOf(projection.fields());
            row.forEach((field, value) -> {
                if (value == null) return;
                if (types.get(field).equals("N")) {
                    assertThat(value).as(field).isInstanceOfSatisfying(BigDecimal.class,
                            number -> assertThat(number.scale()).isZero());
                } else {
                    assertThat(value).as(field).isInstanceOfSatisfying(String.class, string -> {
                        if (field.endsWith("_AT")) {
                            assertThat(OffsetDateTime.parse(string).format(TIMESTAMP)).as(field + " offset/precision")
                                    .isEqualTo(string);
                        }
                        if (types.get(field).equals("C")) assertThat(string).isIn("Y", "N");
                    });
                }
            });
        }
        assertThat(digest(rows, projection.fields())).as(name + " Java SHA-256").isEqualTo(projection.sha256());
    }

    static String digest(List<Map<String, Object>> rows, List<String> fields) {
        if (rows.isEmpty()) return null;
        var hashes = new ArrayList<String>();
        for (var row : rows) {
            var packet = new StringBuilder();
            for (var field : fields) {
                assertThat(row.containsKey(field)).as(field + " exists").isTrue();
                var value = row.get(field);
                if (value == null) {
                    packet.append("-:");
                    continue;
                }
                String text;
                if (value instanceof BigDecimal decimal) {
                    assertThat(decimal.scale()).as(field + " scale").isZero();
                    text = decimal.toPlainString();
                } else {
                    assertThat(value).as(field).isInstanceOf(String.class);
                    text = (String) value;
                }
                packet.append(text.length()).append(':').append(text);
            }
            hashes.add(sha256(packet.toString()));
        }
        hashes.sort(String::compareTo);
        return sha256(String.join("", hashes));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().withUpperCase().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException cause) {
            throw new IllegalStateException(cause);
        }
    }

    private static String text(JsonNode node, String field) {
        return node.required(field).textValue();
    }
}

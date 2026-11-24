package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.healthcheckassistant.v2.registration.DemandCatalogAccess;
import com.healthcheckassistant.v2.registration.DemandImportHashes;
import com.healthcheckassistant.v2.registration.DemandImportModel.Catalog;
import com.healthcheckassistant.v2.registration.DemandImportModel.Entry;
import com.healthcheckassistant.v2.registration.DemandImportModel.Evidence;
import com.healthcheckassistant.v2.registration.DemandImportModel.Manifest;
import com.healthcheckassistant.v2.registration.RegistrationContext;
import com.healthcheckassistant.v2.registration.RegistrationPolicy;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource.Approval;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Lifecycle;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionDemandWiringTest.Fixture;
import com.healthcheckassistant.v2.scheduling.oracle.OracleTrustedReadAdapter.AuthorityRead;
import com.healthcheckassistant.v2.scheduling.oracle.OracleTrustedReadAdapter.DemandRead;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class OracleTrustedReadAdapterTest {
    private static final String SESSION = "9007199254740993";
    private static final Instant CAPTURE = Instant.parse("2026-11-21T00:00:40Z");
    private static final String BATCH = "synthetic-demand";
    private static final String RAW = "a".repeat(64);

    @Test void bindsTheApprovedCatalogAndSelectionsToTheGatedReader() throws Exception {
        var scenario = new Scenario();
        var projection = scenario.read();
        assertTrue(projection.demandsReconciled());
        assertEquals(1, scenario.fixture.transactions);
        assertEquals(2, scenario.authorityReads);
        var draft = projection.applyTo(scenario.fixture.draft());
        assertEquals("NOT_SELECTED", draft.at("/payload/facts/tasks/2/selectionDecision").asText());
        assertEquals("ACTUAL", draft.at("/payload/facts/fixedOccupancies/0/lockKind").asText());
    }

    @Test void missingAuthorityAndUnauthorizedPrincipalNeverReachJdbc() {
        var absent = new Scenario();
        absent.before = current -> null;
        reject(absent, "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        assertEquals(0, absent.fixture.transactions);

        var denied = new Scenario();
        denied.fixture.allow = false;
        reject(denied, "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        assertEquals(0, denied.authorityReads);
        assertEquals(0, denied.fixture.transactions);
    }

    @Test void syntheticAuthorityCannotOpenTheFormalPath() {
        var scenario = new Scenario();
        var refused = assertThrows(SchedulerContractException.class,
                () -> scenario.adapter().read(scenario.fixture.principal, SESSION, Mode.FORMAL));
        assertEquals("ACCESS_DENIED", refused.status());
        assertEquals(0, scenario.authorityReads);
        assertEquals(0, scenario.fixture.transactions);
    }

    @Test void crossSessionAndUnverifiedIssuerFailBeforeJdbc() {
        var scenario = new Scenario();
        var failure = assertThrows(SchedulerContractException.class,
                () -> scenario.adapter().read(scenario.fixture.principal, "999", Mode.SYNTHETIC));
        assertEquals("ACCESS_DENIED", failure.status());
        assertEquals(0, scenario.authorityReads);

        var wrongIssuer = new Scenario();
        wrongIssuer.before = read -> withDemandProof(read, prior -> new SourceEvidence(prior.proof(),
                new Authority("SYN-WRONG-ISSUER", "SYN-WRONG-ROLE"), prior.synthetic(), prior.scope(),
                prior.digest(), prior.dependencies(), prior.coverage(), prior.lifecycle(), prior.sourceRef(),
                prior.approvalRef()));
        reject(wrongIssuer, "ACCESS_DENIED", "SOURCE_AUTHORITY_MISMATCH");
        assertEquals(0, wrongIssuer.fixture.transactions);
    }

    @Test void missingEntryAndSelectionEvidenceFailClosed() {
        var absent = new Scenario();
        absent.before = current -> new AuthorityRead(current.execution(), null);
        reject(absent, "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");

        var missingEntry = new Scenario();
        missingEntry.entries = Map.of();
        reject(missingEntry, "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");

        var missingSelection = new Scenario();
        missingSelection.decisions = Map.of();
        reject(missingSelection, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
    }

    @Test void refusesAnEntryOrSelectionMapOutsideTheGrant() {
        var extraEntry = new Scenario();
        var entries = new HashMap<>(extraEntry.entries);
        entries.put("SYN-OUTSIDE", new OracleDemandSelectionReconciler.EntryRef(BATCH, 2));
        extraEntry.entries = entries;
        reject(extraEntry, "ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");

        var extraSelection = new Scenario();
        var decisions = new HashMap<>(extraSelection.decisions);
        decisions.put("SYN-OUTSIDE", List.of());
        extraSelection.decisions = decisions;
        reject(extraSelection, "ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");
    }

    @Test void rejectsCatalogPayloadOrApprovalThatIncludesOutOfScopePatients() {
        var extraApproval = new Scenario();
        extraApproval.before = read -> {
            var original = read.demands();
            var evidence = original.approval();
            var expanded = new HashSet<>(evidence.patientIds());
            expanded.add("SYN-OUTSIDE");
            var approval = new Evidence(evidence.context(), expanded, evidence.patientMasterVerified(),
                    evidence.manifestId(), evidence.revision(), evidence.supersedesRevision(),
                    evidence.dataSha256(), evidence.sourceDocumentRef());
            return new AuthorityRead(read.execution(), new DemandRead(original.catalog(), approval,
                    original.entries(), original.decisionsBySubject()));
        };
        extraApproval.after = extraApproval.before;
        reject(extraApproval, "ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");

        var extraRow = new Scenario();
        extraRow.before = read -> {
            var original = read.demands();
            var catalog = original.catalog().catalog();
            var entries = new HashMap<>(catalog.entries());
            var ref = "demand:" + BATCH + "/r1/entry-0002";
            var requirements = extraRow.fixture.checklist;
            entries.put(ref, new Entry(ref, "SYN-OUTSIDE", "1",
                    DemandImportHashes.entryHash(catalog.manifest(), "SYN-OUTSIDE", "1", requirements),
                    requirements, List.of()));
            var hash = DemandImportHashes.catalogHash(catalog.manifest(), catalog.metadataRawHash(),
                    catalog.csvRawHash(), catalog.policyHash(), entries);
            var extended = new Catalog(catalog.manifest(), catalog.metadataRawHash(), catalog.csvRawHash(),
                    catalog.policyHash(), hash, entries);
            var view = new DemandCatalogAccess.View(extended, DemandCatalogAccess.Status.APPROVED, "1", hash);
            return new AuthorityRead(read.execution(), new DemandRead(view, original.approval(),
                    original.entries(), original.decisionsBySubject()));
        };
        reject(extraRow, "ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");
    }

    @Test void revocationOfTheGrantWinsOverDemandDrift() {
        var scenario = new Scenario();
        scenario.fixture.onExecutionRead = () -> scenario.fixture.grantRevision = "2";
        scenario.after = current -> new AuthorityRead(current.execution(), null);
        reject(scenario, "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
    }

    @Test void catalogRevocationAndSameRevisionGenerationDriftNeverReleaseAProjection() {
        var revokedBefore = new Scenario();
        revokedBefore.status = DemandCatalogAccess.Status.REVOKED;
        reject(revokedBefore, "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");

        var revokedAfter = new Scenario();
        revokedAfter.fixture.onExecutionRead = () -> revokedAfter.status = DemandCatalogAccess.Status.REVOKED;
        reject(revokedAfter, "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");

        var drift = new Scenario();
        drift.fixture.onExecutionRead = () -> drift.generation = "2";
        reject(drift, "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
    }

    @Test void refusesRevokedSelectionEvidenceAfterTheRead() {
        var scenario = new Scenario();
        scenario.after = read -> withDemandProof(read, prior -> new SourceEvidence(
                new com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource.Evidence(
                        prior.proof().revision(), Approval.REVOKED, prior.proof().validFrom(), prior.proof().expiresAt()),
                prior.authority(), prior.synthetic(), prior.scope(), prior.digest(), prior.dependencies(),
                prior.coverage(), new Lifecycle(prior.lifecycle().ref(), "2", "SYN-DECISION-REVOKED"),
                prior.sourceRef(), prior.approvalRef()));
        reject(scenario, "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        assertEquals(1, scenario.fixture.transactions);
        assertEquals(2, scenario.authorityReads);
    }

    @Test void refusesWrongDecisionVersionAndDetectsDecisionChangesEvenWithTheSameManifest() {
        var wrongVersion = new Scenario();
        var changed = new ArrayList<>(wrongVersion.fixture.decisions);
        var decision = changed.get(2);
        changed.set(2, new OracleDemandSelectionReconciler.Decision(decision.requirement(), decision.taskId(),
                decision.decision(), decision.evidenceRef(), "2"));
        wrongVersion.decisions = Map.of(wrongVersion.subject, changed);
        reject(wrongVersion, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");

        var drift = new Scenario();
        // Retained backing list mutation after the initial read must not mutate the pinned snapshot.
        drift.fixture.onExecutionRead = () -> drift.fixture.decisions.remove(2);
        reject(drift, "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
    }

    @Test void acceptsTheSameDecisionsWhenTheAuthorityChangesRowOrder() {
        var scenario = new Scenario();
        scenario.after = read -> {
            var demands = read.demands();
            var reordered = new ArrayList<>(demands.decisionsBySubject().get(scenario.subject));
            java.util.Collections.reverse(reordered);
            return new AuthorityRead(read.execution(), new DemandRead(demands.catalog(), demands.approval(),
                    demands.entries(), Map.of(scenario.subject, reordered)));
        };
        assertTrue(scenario.read().demandsReconciled());
    }

    @Test void sourceFailureIsRedactedAndFailsClosed() {
        var scenario = new Scenario();
        scenario.before = current -> { throw new IllegalStateException("synthetic private detail"); };
        var failure = reject(scenario, "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        assertFalse(failure.toString().contains("synthetic private detail"));
        assertEquals(0, scenario.fixture.transactions);
    }

    private static SchedulerContractException reject(Scenario scenario, String status, String code) {
        var failure = assertThrows(SchedulerContractException.class, scenario::read);
        assertEquals(status, failure.status());
        assertEquals(code, failure.code());
        return failure;
    }

    private static AuthorityRead withDemandProof(AuthorityRead read, UnaryOperator<SourceEvidence> change) {
        var execution = read.execution();
        var manifest = execution.manifest();
        var sources = new HashMap<>(manifest.sources());
        sources.computeIfPresent("demands", (kind, proof) -> change.apply(proof));
        var updated = new com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Manifest(
                manifest.grant(), manifest.snapshotHash(), manifest.inputHash(), sources);
        return new AuthorityRead(new OracleExecutionSnapshotService.ReadEvidence(updated, execution.oracleVersion(),
                execution.aliases(), execution.estimates(), execution.terminations()), read.demands());
    }

    private static final class Scenario {
        final Fixture fixture = new Fixture();
        final String subject;
        final Evidence approval;
        final Catalog catalog;
        Map<String, OracleDemandSelectionReconciler.EntryRef> entries;
        Map<String, List<OracleDemandSelectionReconciler.Decision>> decisions;
        DemandCatalogAccess.Status status = DemandCatalogAccess.Status.APPROVED;
        String generation = "1";
        UnaryOperator<AuthorityRead> before = UnaryOperator.identity();
        UnaryOperator<AuthorityRead> after = UnaryOperator.identity();
        int authorityReads;

        Scenario() {
            var read = fixture.evidence(fixture.principal, OracleExecutionSnapshotService.PURPOSE, SESSION).orElseThrow();
            var alias = read.aliases().entrySet().iterator().next();
            var patient = alias.getKey();
            subject = alias.getValue();
            var policy = new RegistrationPolicy("SYN-POLICY", RegistrationPolicy.FirstLast.EXPLICIT_REQUIREMENTS_ONLY,
                    Map.of("SYN-A", Set.of("GENERAL"), "SYN-B", Set.of("GENERAL")), Set.of(), Set.of("WALK"));
            var context = new RegistrationContext(SESSION, "5", "SYN-R3", "APPROVED", "LIVE",
                    "OPEN", "3", "7", "9", "1", StandardCharsets.UTF_8,
                    List.of(new RegistrationContext.ExamDefinition("5", "8", "SYN-A", "EXAM", "NORMAL"),
                            new RegistrationContext.ExamDefinition("5", "9", "SYN-B", "EXAM", "NORMAL")), List.of(), policy);
            var manifest = new Manifest(1, BATCH, "1", null, SESSION, "5", "SYN-R3", "3",
                    policy.reference(), "SYN-CATALOG", "demands.csv", RAW);
            var ref = "demand:" + BATCH + "/r1/entry-0001";
            var rows = Map.of(ref, new Entry(ref, patient, "1",
                    DemandImportHashes.entryHash(manifest, patient, "1", fixture.checklist), fixture.checklist, List.of()));
            var policyHash = DemandImportHashes.policyHash(policy);
            catalog = new Catalog(manifest, RAW, RAW, policyHash,
                    DemandImportHashes.catalogHash(manifest, RAW, RAW, policyHash, rows), rows);
            approval = new Evidence(context, Set.of(patient), true, BATCH, "1", null, RAW, manifest.sourceDocumentRef());
            entries = fixture.entries;
            decisions = Map.of(subject, fixture.decisions);
            var commitment = JsonNodeFactory.instance.objectNode().put("catalogHash", catalog.catalogHash());
            var choices = commitment.putArray("choices");
            for (var choice : fixture.decisions) {
                choices.addObject().put("taskId", choice.taskId()).put("decision", choice.decision())
                        .put("evidenceRef", choice.evidenceRef()).put("revision", choice.revision());
            }
            fixture.demandDigest = SchedulerContractHashes.hash(commitment);
        }

        Optional<AuthorityRead> current(Principal principal, String purpose, String session) {
            ++authorityReads;
            var execution = fixture.evidence(principal, purpose, session).orElseThrow();
            var read = new AuthorityRead(execution, new DemandRead(
                    new DemandCatalogAccess.View(catalog, status, generation, catalog.catalogHash()),
                    approval, entries, decisions));
            return Optional.ofNullable((authorityReads == 1 ? before : after).apply(read));
        }

        OracleTrustedReadAdapter adapter() {
            var read = fixture.evidence(fixture.principal, OracleExecutionSnapshotService.PURPOSE, SESSION).orElseThrow();
            var authorities = new HashMap<String, Authority>();
            read.manifest().sources().forEach((kind, proof) -> authorities.put(kind, proof.authority()));
            return new OracleTrustedReadAdapter(fixture.repository, fixture::scope, this::current,
                    Clock.fixed(CAPTURE, ZoneOffset.UTC), authorities);
        }

        OracleExecutionProjection read() {
            return adapter().read(fixture.principal, SESSION, Mode.SYNTHETIC);
        }
    }
}

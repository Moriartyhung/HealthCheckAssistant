package com.healthcheckassistant.v2.registration;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static com.healthcheckassistant.v2.registration.RegistrationFixtures.*;
import static com.healthcheckassistant.v2.registration.RegistrationIssue.Code.*;
import static com.healthcheckassistant.v2.registration.VisitRegistrationRequest.*;

class RegistrationPlannerTest {
    static void blocked(RegistrationPlanningResult result,RegistrationIssue.Code code) {
        assertThat(result.plan()).isEmpty();
        assertThat(result.blockers()).extracting(RegistrationIssue::code).contains(code);
    }
    @Test void plansOnlyThreeExplicitRequirementsFromTwentyEightDefinitions() {
        var r=run(request(selected()),context());
        assertThat(r.blockers()).isEmpty();assertThat(r.plan()).isPresent();
        var p=r.plan().orElseThrow();
        assertThat(definitions()).hasSize(28);
        assertThat(p.requirements()).extracting(RegistrationPlan.PlannedExam::examCode).containsExactly("FIRST","LAST","A");
        assertThat(p.patientId()).isEqualTo("SYNTHETIC-A");
        assertThat(p.requestKey()).isEqualTo("f4a-intent-001");
        assertThat(p.versions()).isEqualTo(new RegistrationPlan.Versions("7","9","11","2"));
        assertThat(p.source().reference()).isEqualTo(REF);assertThat(p.source().revision()).isEqualTo("1");
        assertThat(p.releaseAt()).isNull();assertThat(p.dueAt()).isNull();
    }
    @Test void duplicateNaturalKeyDoesNotSilentlyMerge() {
        var items=new ArrayList<>(selected());items.add(exam("A"));
        blocked(run(request(items),context()),DUPLICATE_REQUIREMENT);
    }
    @Test void unknownExamCannotBeInventedFromCatalog() {
        var items=new ArrayList<>(selected());items.add(exam("UNRECOGNIZED"));
        blocked(run(request(items),context()),UNKNOWN_EXAM);
    }
    @ParameterizedTest @ValueSource(strings={"","GENERALIZED","unknown","ABDOMINAL"})
    void illegalVariantIsRejected(String variant) {
        var items=new ArrayList<>(selected());items.set(1,new ExamRequirement("A","1",variant,true,null,null));
        blocked(run(request(items),context()),INVALID_VARIANT);
    }
    @Test void absentVariantPolicyIsNotAssumedFromEnum() {
        var p=new RegistrationPolicy("synthetic:policy",RegistrationPolicy.FirstLast.EXPLICIT_REQUIREMENTS_ONLY,Map.of(),Set.of(),Set.of());
        blocked(run(request(selected()),context("OPEN",p,definitions(),rules())),VARIANT_POLICY_UNCONFIRMED);
    }
    @Test void mriUnknownRequiresDecisionRatherThanChoosingAbdomen() {
        var items=new ArrayList<>(selected());items.add(exam("MRI"));
        blocked(run(request(items),context()),VARIANT_DECISION_REQUIRED);
    }
    @Test void knownMriVariantNeedsExplicitSourceAndPolicy() {
        var items=new ArrayList<>(selected());items.add(new ExamRequirement("MRI","1","ABDOMEN",true,null,null));
        var r=run(request(items),context());assertThat(r.blockers()).isEmpty();
        assertThat(r.plan().orElseThrow().requirements()).filteredOn(e->e.examCode().equals("MRI"))
            .extracting(RegistrationPlan.PlannedExam::variantCode).containsExactly("ABDOMEN");
    }
    @Test void enumValueOutsideApplicablePolicyIsRejected() {
        var items=new ArrayList<>(selected());items.set(1,new ExamRequirement("A","1","ABDOMEN",true,null,null));
        blocked(run(request(items),context()),VARIANT_NOT_ALLOWED);
    }
    @Test void missingHardPredecessorBlocksWithoutAddingClinicalExam() {
        blocked(run(request(selected()),withRules(precedence("H1","HARD","13","12",0L,null))),HARD_PREDECESSOR_MISSING);
    }
    @Test void requiredTargetCannotDependOnOnlyOptionalPredecessor() {
        var items=new ArrayList<>(selected());items.add(new ExamRequirement("B","1","UNKNOWN",false,null,null));
        blocked(run(request(items),withRules(precedence("H1","HARD","13","12",0L,null))),HARD_PREDECESSOR_OPTIONAL);
    }
    @Test void selectedHardCycleIsRejected() {
        var items=new ArrayList<>(selected());items.add(exam("B"));
        blocked(run(request(items),withRules(precedence("H1","HARD","13","12",0L,null),
            precedence("H2","HARD","12","13",0L,null))),HARD_RULE_CYCLE);
    }
    @Test void hardLagBoundsMustNotContradict() {
        var items=new ArrayList<>(selected());items.add(exam("B"));
        blocked(run(request(items),withRules(precedence("H1","HARD","13","12",10L,5L))),HARD_RULE_INVALID);
    }
    @Test void multipleHardBoundsWithEmptyIntersectionConflict() {
        var items=new ArrayList<>(selected());items.add(exam("B"));
        blocked(run(request(items),withRules(precedence("H1","HARD","13","12",10L,20L),
            precedence("H2","HARD","13","12",0L,5L))),HARD_RULE_CONFLICT);
    }
    @Test void validHardDependencyIsPreservedWithoutPretendingScheduleIsFeasible() {
        var items=new ArrayList<>(selected());items.add(exam("B"));
        var r=run(request(items),withRules(precedence("H1","HARD","13","12",10L,20L)));
        assertThat(r.blockers()).isEmpty();assertThat(r.plan().orElseThrow().constraints()).hasSize(1);
        assertThat(r.warnings()).extracting(RegistrationIssue::code).contains(TIMING_NOT_EVALUATED);
    }
    @Test void softMissingPredecessorAndSoftConflictingLagNeverBecomeHardBlockers() {
        var r=run(request(selected()),withRules(precedence("S1","SOFT","13","12",10L,0L)));
        assertThat(r.blockers()).isEmpty();
        assertThat(r.warnings()).extracting(RegistrationIssue::code).contains(SOFT_RULE_NOT_ENFORCED);
        assertThat(r.plan().orElseThrow().constraints()).isEmpty();
    }
    @Test void unsupportedHardRuleCannotBeIgnored() {
        var unknown=new RegistrationContext.Rule(RS,"H1","UNSUPPORTED","HARD",null,"12","ANY",null,null,null,null);
        blocked(run(request(selected()),withRules(unknown)),HARD_RULE_UNSUPPORTED);
    }
    @Test void firstLastUnconfirmedIsBlockingEvenWhenRequirementsContainBoth() {
        blocked(run(request(selected()),context("OPEN",RegistrationPolicy.unconfirmed(),definitions(),rules())),
            FIRST_LAST_POLICY_UNCONFIRMED);
    }
    @Test void firstLastAreNeverAutoInserted() {
        blocked(run(request(List.of(exam("A"))),context()),FIRST_LAST_REQUIREMENT_MISSING);
    }
    @Test void firstLastMustBeRequiredAndDefinitionRulesMustAgree() {
        var items=new ArrayList<>(selected());items.set(0,new ExamRequirement("FIRST","1","UNKNOWN",false,null,null));
        blocked(run(request(items),context()),FIRST_LAST_REQUIREMENT_MISSING);
        blocked(run(request(selected()),context("OPEN",policy(),definitions(),List.of())),FIRST_LAST_DEFINITION_INVALID);
    }
    @Test void defaultSourceHasNoRealData() {
        blocked(new RegistrationPlanner().plan(request(selected()),context()),DEMAND_SOURCE_UNAVAILABLE);
    }
    @Test void absentReferenceAndEmptyRequirementsFailExplicitly() {
        var r=request(selected());
        var noRef=new VisitRegistrationRequest(r.requestKey(),r.patientId(),r.occurrenceNo(),"7","9","11","2",null,null,null,null,r.examRequirements());
        blocked(run(noRef,context()),DEMAND_SOURCE_MISSING);
        blocked(run(request(List.of()),context()),EMPTY_REQUIREMENTS);
    }
    @Test void sourceMustMatchExactPatientAndContextVersion() {
        var r=request(selected());
        DemandSource wrong=q->Optional.of(new DemandSource.Snapshot(q.reference(),"1","a".repeat(64),SID,RS,VERSION,"6","SYNTHETIC-B",true,r.examRequirements()));
        blocked(new RegistrationPlanner(wrong).plan(r,context()),DEMAND_SOURCE_MISMATCH);
    }
    @Test void sourceRequirementsCannotBeExpandedOrRequiredFlagAltered() {
        var r=request(selected());
        DemandSource wrong=q->Optional.of(new DemandSource.Snapshot(q.reference(),"1","a".repeat(64),SID,RS,VERSION,"7",r.patientId(),true,List.of(exam("A"))));
        blocked(new RegistrationPlanner(wrong).plan(r,context()),DEMAND_SOURCE_MISMATCH);
    }
    @Test void sourceFailureDoesNotExposeExceptionOrFallbackToRequirements() {
        DemandSource broken=q->{throw new IllegalStateException("private-path-and-secret");};
        var r=new RegistrationPlanner(broken).plan(request(selected()),context());
        blocked(r,DEMAND_SOURCE_UNAVAILABLE);assertThat(r.toString()).doesNotContain("private-path-and-secret");
    }
    @ParameterizedTest @ValueSource(strings={"DRAFT","CLOSED","ARCHIVED","UNRECOGNIZED"})
    void nonOpenSessionNeverProducesRegistrationPlan(String status) {
        blocked(run(request(selected()),context(status,policy(),definitions(),rules())),
            status.equals("DRAFT")?SESSION_DRAFT_REGISTRATION_FORBIDDEN:SESSION_NOT_OPEN);
    }
    @Test void draftRulesetAndArchiveModeCannotPass() {
        var c=context();
        var draft=new RegistrationContext(SID,RS,VERSION,"DRAFT","LIVE","OPEN","7","9","11","2",StandardCharsets.UTF_8,c.definitions(),c.rules(),c.policy());
        blocked(run(request(selected()),draft),RULESET_NOT_APPROVED);
        var archive=new RegistrationContext(SID,RS,VERSION,"APPROVED","ARCHIVE","OPEN","7","9","11","2",StandardCharsets.UTF_8,c.definitions(),c.rules(),c.policy());
        blocked(run(request(selected()),archive),SESSION_NOT_LIVE);
    }
    @ParameterizedTest @ValueSource(strings={"ruleset","session","state","generation"})
    void expectedVersionsMustAllMatch(String field) {
        var r=request(selected());
        var changed=new VisitRegistrationRequest(r.requestKey(),r.patientId(),r.occurrenceNo(),
            field.equals("ruleset")?"8":"7",field.equals("session")?"10":"9",field.equals("state")?"12":"11",
            field.equals("generation")?"3":"2",null,null,null,REF,r.examRequirements());
        blocked(run(changed,context()),CONTEXT_VERSION_CONFLICT);
    }
    @Test void unknownContextAndMissingCatalogAreNotFilledFromRequest() {
        blocked(run(request(selected()),null),CONTEXT_INCOMPLETE);
        blocked(run(request(selected()),context("OPEN",policy(),null,rules())),DEFINITION_DATA_INVALID);
    }
    @Test void invalidWindowsAndNullRequiredHaveTypedBlockers() {
        var items=new ArrayList<>(selected());
        items.set(1,new ExamRequirement("A","1","UNKNOWN",true,"2026-11-08T12:00:00+08:00","2026-11-08T11:00:00+08:00"));
        blocked(run(request(items),context()),INVALID_TIME_WINDOW);
        items.set(1,new ExamRequirement("A","1","UNKNOWN",null,null,null));
        blocked(run(request(items),context()),INVALID_REQUIREMENT);
    }
    @Test void noPlanExistsForInvalidResultAndAllReturnedListsAreImmutable() {
        var r=run(request(selected()),context());assertThat(r.plan()).isPresent();
        var p=r.plan().orElseThrow();
        assertThatThrownBy(()->p.requirements().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(()->p.constraints().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(()->r.blockers().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(()->new RegistrationPlanningResult(Optional.of(p),List.of(new RegistrationIssue(INVALID_REQUEST,"request")),List.of()))
            .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void inputCollectionsAndPolicyAreDefensivelyCopied() {
        var items=new ArrayList<>(selected());var request=request(items);items.clear();
        assertThat(request.examRequirements()).hasSize(3);
        var definitions=new ArrayList<>(definitions());var c=context("OPEN",policy(),definitions,rules());definitions.clear();
        assertThat(c.definitions()).hasSize(28);
        var variants=new HashSet<>(Set.of("UNKNOWN"));
        var map=new HashMap<String,Set<String>>();map.put("A",variants);
        var p=new RegistrationPolicy("synthetic:policy",RegistrationPolicy.FirstLast.EXPLICIT_REQUIREMENTS_ONLY,map,Set.of(),Set.of());
        variants.add("ABDOMEN");map.clear();assertThat(p.allowedVariants().get("A")).containsExactly("UNKNOWN");
        assertThatThrownBy(()->p.allowedVariants().get("A").clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}

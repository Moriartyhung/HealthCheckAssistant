package com.healthcheckassistant.v2.registration;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static com.healthcheckassistant.v2.registration.RegistrationFixtures.*;
import static com.healthcheckassistant.v2.registration.RegistrationPlannerTest.blocked;
import static com.healthcheckassistant.v2.registration.RegistrationIssue.Code.*;
import static com.healthcheckassistant.v2.registration.VisitRegistrationRequest.*;

class RegistrationPlannerBoundaryTest {
    static VisitRegistrationRequest metadata(String key,String patient,String occurrence,String rs,String se,String state,String generation,
            String release,String due,String mobility,List<ExamRequirement> requirements) {
        return new VisitRegistrationRequest(key,patient,occurrence,rs,se,state,generation,release,due,mobility,REF,requirements);
    }
    @ParameterizedTest @ValueSource(strings={"0","01","-1","10000000000","1.0",""})
    void occurrenceIsPositiveNumber10String(String occurrence) {
        blocked(run(metadata("key","SYNTHETIC-A",occurrence,"7","9","11","2",null,null,null,selected()),context()),INVALID_REQUEST);
    }
    @ParameterizedTest @ValueSource(strings={"-1","01","10000000000000000000","1e3",""})
    void revisionHasExactNonnegativeNumber19Syntax(String revision) {
        blocked(run(metadata("key","SYNTHETIC-A","1",revision,"9","11","2",null,null,null,selected()),context()),INVALID_REQUEST);
    }
    @Test void number10MaximumOccurrenceIsNotConvertedToInteger() {
        var request=metadata("key","SYNTHETIC-A","9999999999","7","9","11","2",null,null,null,selected());
        assertThat(run(request,context()).plan().orElseThrow().occurrenceNo()).isEqualTo("9999999999");
    }
    @Test void number19MaximumVersionsArePreservedWithoutLongOverflow() {
        String value="9999999999999999999";
        var request=metadata("key","SYNTHETIC-A","1",value,value,value,value,null,null,null,selected());
        var c=context();
        var large=new RegistrationContext(SID,RS,VERSION,"APPROVED","LIVE","OPEN",value,value,value,value,
            StandardCharsets.UTF_8,c.definitions(),c.rules(),c.policy());
        var planner=new RegistrationPlanner(q->Optional.of(new DemandSource.Snapshot(q.reference(),"1","a".repeat(64),
            q.sessionId(),q.rulesetId(),q.versionCode(),value,q.patientId(),true,request.examRequirements())));
        var p=planner.plan(request,large).plan().orElseThrow();
        assertThat(p.versions().stateRev()).isEqualTo(value);
        assertThat(p.versions().rulesetRowVersion()).isEqualTo(value);
    }
    @Test void byteLengthUsesExplicitCharsetRatherThanUnicodeCharacterCountOrReplacement() {
        blocked(run(metadata("key","受".repeat(7),"1","7","9","11","2",null,null,null,selected()),context()),INVALID_REQUEST);
        var c=context();
        var ascii=new RegistrationContext(SID,RS,VERSION,"APPROVED","LIVE","OPEN","7","9","11","2",
            StandardCharsets.US_ASCII,c.definitions(),c.rules(),c.policy());
        blocked(run(metadata("key","受","1","7","9","11","2",null,null,null,selected()),ascii),INVALID_REQUEST);
        var noCharset=new RegistrationContext(SID,RS,VERSION,"APPROVED","LIVE","OPEN","7","9","11","2",null,c.definitions(),c.rules(),c.policy());
        blocked(run(request(selected()),noCharset),PATIENT_ID_ENCODING_UNCONFIRMED);
    }
    @ParameterizedTest @ValueSource(strings={"2026-11-08T12:00:00","2026-11-08T12:00:00.1234567Z","not-a-time"})
    void offsetAndMicrosecondPrecisionAreRequired(String time) {
        var items=new ArrayList<>(selected());items.set(1,new ExamRequirement("A","1","UNKNOWN",true,time,null));
        blocked(run(request(items),context()),INVALID_TIME_WINDOW);
    }
    @Test void equivalentSourceTimeInstantsAndDifferentOrderMatchWithoutInventingNullTimes() {
        var items=new ArrayList<>(selected());items.set(1,new ExamRequirement("A","1","UNKNOWN",true,"2026-11-08T12:00:00+08:00",null));
        var request=request(items);
        var original=new ArrayList<>(items);original.set(1,new ExamRequirement("A","1","UNKNOWN",true,"2026-11-08T04:00:00Z",null));
        Collections.reverse(original);
        DemandSource source=q->Optional.of(new DemandSource.Snapshot(q.reference(),"1","a".repeat(64),SID,RS,VERSION,"7",request.patientId(),true,original));
        var p=new RegistrationPlanner(source).plan(request,context()).plan().orElseThrow();
        assertThat(p.requirements()).filteredOn(row->row.examCode().equals("A")).allSatisfy(row->{
            assertThat(row.earliestStartAt()).isEqualTo(OffsetDateTime.parse("2026-11-08T04:00:00Z"));
            assertThat(row.latestEndAt()).isNull();
        });
    }
    @Test void visitTimeRangeAndUnconfirmedMobilityBlock() {
        blocked(run(metadata("key","SYNTHETIC-A","1","7","9","11","2","2026-11-08T12:00:00Z","2026-11-08T11:00:00Z",null,selected()),context()),INVALID_TIME_WINDOW);
        blocked(run(metadata("key","SYNTHETIC-A","1","7","9","11","2",null,null,"UNCONFIRMED",selected()),context()),MOBILITY_POLICY_UNCONFIRMED);
    }
    @ParameterizedTest @ValueSource(strings={"reference","session","ruleset","version","rsRevision","patient"})
    void allSourceBindingsAreChecked(String field) {
        var request=request(selected());
        DemandSource wrong=q->Optional.of(new DemandSource.Snapshot(field.equals("reference")?"synthetic:other":q.reference(),
            "1","a".repeat(64),field.equals("session")?"3":SID,field.equals("ruleset")?"3":RS,field.equals("version")?"other":VERSION,
            field.equals("rsRevision")?"8":"7",field.equals("patient")?"SYNTHETIC-B":request.patientId(),true,request.examRequirements()));
        blocked(new RegistrationPlanner(wrong).plan(request,context()),DEMAND_SOURCE_MISMATCH);
    }
    @ParameterizedTest @ValueSource(strings={"unconfirmed","hash","revision","nullRequirements","duplicate"})
    void malformedSourceCannotProducePlan(String field) {
        var request=request(selected());var requirements=new ArrayList<>(selected());
        if(field.equals("duplicate")) requirements.add(exam("A"));
        DemandSource wrong=q->Optional.of(new DemandSource.Snapshot(q.reference(),field.equals("revision")?"0":"1",
            field.equals("hash")?"missing":"a".repeat(64),SID,RS,VERSION,"7",request.patientId(),!field.equals("unconfirmed"),
            field.equals("nullRequirements")?null:requirements));
        blocked(new RegistrationPlanner(wrong).plan(request,context()),DEMAND_SOURCE_INVALID);
    }
    @Test void missingOrBrokenSourceAndInvalidInputsDoNotCauseNullPointerOrHiddenSideEffects() {
        blocked(new RegistrationPlanner(q->null).plan(request(selected()),context()),DEMAND_SOURCE_UNAVAILABLE);
        blocked(new RegistrationPlanner().plan(null,context()),INVALID_REQUEST);
        var calls=new AtomicInteger();
        var planner=new RegistrationPlanner(q->{calls.incrementAndGet();return Optional.empty();});
        blocked(planner.plan(request(List.of()),context()),EMPTY_REQUIREMENTS);
        assertThat(calls).hasValue(0);
        var items=new ArrayList<ExamRequirement>();items.add(null);
        blocked(run(request(items),context()),INVALID_REQUIREMENT);
    }
    @Test void sourceSnapshotCopiesItsCallerOwnedList() {
        var request=request(selected());var items=new ArrayList<>(selected());
        var snapshot=new DemandSource.Snapshot(REF,"1","a".repeat(64),SID,RS,VERSION,"7",request.patientId(),true,items);
        items.clear();assertThat(snapshot.requirements()).hasSize(3);
        assertThatThrownBy(()->snapshot.requirements().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
    @Test void wrongRulesetDefinitionsAndDuplicateCatalogEntriesBlock() {
        var defs=new ArrayList<>(definitions());defs.set(2,new RegistrationContext.ExamDefinition("3","12","A","EXAM","NORMAL"));
        blocked(run(request(selected()),context("OPEN",policy(),defs,rules())),DEFINITION_DATA_INVALID);
        defs=new ArrayList<>(definitions());defs.add(defs.get(2));
        blocked(run(request(selected()),context("OPEN",policy(),defs,rules())),DEFINITION_DATA_INVALID);
    }
    @Test void nullAndUnsupportedHardRuleDataFailClosed() {
        blocked(run(request(selected()),context("OPEN",policy(),definitions(),null)),HARD_RULE_INVALID);
        var rs=new ArrayList<>(rules());rs.add(null);
        blocked(run(request(selected()),context("OPEN",policy(),definitions(),rs)),HARD_RULE_INVALID);
        blocked(run(request(selected()),withRules(precedence("H1","UNCONFIRMED","13","12",0L,null))),HARD_RULE_INVALID);
    }
    @Test void hardPrecedenceCannotRequireAnotherSelectedExamBeforeFirstOrAfterLast() {
        blocked(run(request(selected()),withRules(precedence("H1","HARD","12","10",0L,null))),HARD_RULE_CONFLICT);
        blocked(run(request(selected()),withRules(precedence("H1","HARD","11","12",0L,null))),HARD_RULE_CONFLICT);
    }
    @Test void repeatedOccurrenceDependencyMappingRequiresPolicyInsteadOfGuessing() {
        var items=new ArrayList<>(selected());items.add(exam("B"));items.add(new ExamRequirement("B","2","UNKNOWN",true,null,null));
        blocked(run(request(items),withRules(precedence("H1","HARD","13","12",0L,null))),PRECEDENCE_OCCURRENCE_POLICY_UNCONFIRMED);
    }
    @Test void requirementLimitRejectsWholeBatch() {
        var items=new ArrayList<ExamRequirement>();
        for(int i=1;i<=257;i++) items.add(new ExamRequirement("A",String.valueOf(i),"UNKNOWN",true,null,null));
        blocked(run(request(items),context()),INVALID_REQUIREMENT);
    }
}

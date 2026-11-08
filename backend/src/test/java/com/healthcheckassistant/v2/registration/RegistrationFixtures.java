package com.healthcheckassistant.v2.registration;

import java.nio.charset.StandardCharsets;
import java.util.*;
import static com.healthcheckassistant.v2.registration.RegistrationContext.*;
import static com.healthcheckassistant.v2.registration.VisitRegistrationRequest.*;

final class RegistrationFixtures {
    static final String SID="9007199254740993", RS="2", VERSION="synthetic-v1", REF="synthetic:manifest-A/rev1";
    static ExamRequirement exam(String code) { return new ExamRequirement(code,"1","UNKNOWN",true,null,null); }
    static List<ExamRequirement> selected() { return List.of(exam("FIRST"),exam("A"),exam("LAST")); }
    static VisitRegistrationRequest request(List<ExamRequirement> items) {
        return new VisitRegistrationRequest("f4a-intent-001","SYNTHETIC-A","1","7","9","11","2",null,null,null,REF,items);
    }
    static RegistrationPolicy policy() {
        var variants=new HashMap<String,Set<String>>();
        variants.put("FIRST",Set.of("UNKNOWN"));variants.put("LAST",Set.of("UNKNOWN"));
        variants.put("A",Set.of("UNKNOWN"));variants.put("B",Set.of("UNKNOWN"));variants.put("MRI",Set.of("GENERAL","ABDOMEN"));
        return new RegistrationPolicy("synthetic:explicit-policy-v1",RegistrationPolicy.FirstLast.EXPLICIT_REQUIREMENTS_ONLY,
            variants,Set.of("MRI"),Set.of());
    }
    static List<ExamDefinition> definitions() {
        var result=new ArrayList<ExamDefinition>();
        result.add(new ExamDefinition(RS,"10","FIRST","SERVICE","FIRST"));
        result.add(new ExamDefinition(RS,"11","LAST","SERVICE","LAST"));
        result.add(new ExamDefinition(RS,"12","A","EXAM","NORMAL"));
        result.add(new ExamDefinition(RS,"13","B","EXAM","NORMAL"));
        result.add(new ExamDefinition(RS,"14","MRI","EXAM","NORMAL"));
        for(int i=15;i<38;i++) result.add(new ExamDefinition(RS,String.valueOf(i),"UNSELECTED-"+i,"EXAM","NORMAL"));
        return result;
    }
    static List<Rule> rules() {
        return List.of(new Rule(RS,"FIRST-RULE","FIRST","HARD",null,"10","ANY",null,null,null,null),
            new Rule(RS,"LAST-RULE","LAST","HARD",null,"11","ANY",null,null,null,null));
    }
    static RegistrationContext context() { return context("OPEN",policy(),definitions(),rules()); }
    static RegistrationContext context(String status,RegistrationPolicy policy,List<ExamDefinition> defs,List<Rule> rules) {
        return new RegistrationContext(SID,RS,VERSION,"APPROVED","LIVE",status,"7","9","11","2",
            StandardCharsets.UTF_8,defs,rules,policy);
    }
    static DemandSource.Snapshot snapshot(DemandSource.Query query,VisitRegistrationRequest request) {
        return new DemandSource.Snapshot(query.reference(),"1","a".repeat(64),query.sessionId(),query.rulesetId(),
            query.versionCode(),"7",request.patientId(),true,request.examRequirements());
    }
    static RegistrationPlanningResult run(VisitRegistrationRequest request,RegistrationContext context) {
        return new RegistrationPlanner(q->Optional.of(snapshot(q,request))).plan(request,context);
    }
    static Rule precedence(String code,String strength,String from,String to,Long min,Long max) {
        return new Rule(RS,code,"PRECEDENCE",strength,from,to,"ANY","END","START",min,max);
    }
    static RegistrationContext withRules(Rule... additions) {
        var all=new ArrayList<>(rules());all.addAll(List.of(additions));return context("OPEN",policy(),definitions(),all);
    }
}

package com.healthcheckassistant.v2.registration;

import java.time.*;
import java.util.*;
import static com.healthcheckassistant.v2.registration.RegistrationIssue.Code.*;

/** Pure lexical normalization shared by submitted and trusted-source requirements; no coercion or guessed defaults. */
final class RegistrationInputValidator {
    static final Set<String> VARIANTS=Set.of("UNKNOWN","GENERAL","ABDOMEN");
    record Key(String examCode,String occurrenceNo) {}
    record Requirement(String examCode,String occurrenceNo,String variantCode,boolean required,
            OffsetDateTime earliestStartAt,OffsetDateTime latestEndAt) {
        Key key() { return new Key(examCode,occurrenceNo); }
    }
    static boolean text(String value,int max) {
        return value!=null && !value.isBlank() && value.equals(value.strip()) && value.codePointCount(0,value.length())<=max
            && value.codePoints().noneMatch(Character::isISOControl);
    }
    static boolean id(String value) { return value!=null && value.matches("[1-9][0-9]{0,18}"); }
    static boolean revision(String value) { return value!=null && value.matches("0|[1-9][0-9]{0,18}"); }
    static boolean occurrence(String value) { return value!=null && value.matches("[1-9][0-9]{0,9}"); }
    static void issue(List<RegistrationIssue> issues,RegistrationIssue.Code code,String field) {
        var issue=new RegistrationIssue(code,field);if(!issues.contains(issue)) issues.add(issue);
    }
    static OffsetDateTime time(String raw,String field,List<RegistrationIssue> issues) {
        if(raw==null) return null;
        try {
            if(raw.length()>40) throw new DateTimeException("Invalid time");
            var parsed=OffsetDateTime.parse(raw);
            var utc=parsed.withOffsetSameInstant(ZoneOffset.UTC);
            if(parsed.getNano()%1000!=0 || parsed.getYear()<1 || parsed.getYear()>9999 || utc.getYear()<1 || utc.getYear()>9999)
                throw new DateTimeException("Invalid precision/range");
            return utc;
        } catch(DateTimeException e) { issue(issues,INVALID_TIME_WINDOW,field);return null; }
    }
    static void ordered(OffsetDateTime start,OffsetDateTime end,String field,List<RegistrationIssue> issues) {
        if(start!=null && end!=null && end.isBefore(start)) issue(issues,INVALID_TIME_WINDOW,field);
    }
    static List<Requirement> requirements(List<VisitRegistrationRequest.ExamRequirement> input,String field,List<RegistrationIssue> issues) {
        if(input==null || input.isEmpty()) { issue(issues,EMPTY_REQUIREMENTS,field);return List.of(); }
        if(input.size()>256) { issue(issues,INVALID_REQUIREMENT,field);return List.of(); }
        var result=new ArrayList<Requirement>();var keys=new HashSet<Key>();
        for(int i=0;i<input.size();i++) {
            var row=input.get(i);String at=field+"["+i+"]";
            if(row==null) { issue(issues,INVALID_REQUIREMENT,at);continue; }
            boolean shape=text(row.examCode(),64) && occurrence(row.occurrenceNo()) && row.required()!=null;
            if(!shape) issue(issues,INVALID_REQUIREMENT,at);
            boolean variant=row.variantCode()!=null && VARIANTS.contains(row.variantCode());
            if(!variant) issue(issues,INVALID_VARIANT,at+".variantCode");
            var early=time(row.earliestStartAt(),at+".earliestStartAt",issues);
            var late=time(row.latestEndAt(),at+".latestEndAt",issues);ordered(early,late,at,issues);
            if(shape && variant) {
                var normalized=new Requirement(row.examCode(),row.occurrenceNo(),row.variantCode(),row.required(),early,late);
                if(!keys.add(normalized.key())) issue(issues,DUPLICATE_REQUIREMENT,at);
                result.add(normalized);
            }
        }
        return List.copyOf(result);
    }
}

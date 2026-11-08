package com.healthcheckassistant.v2.registration;

import java.util.*;
import static com.healthcheckassistant.v2.registration.RegistrationInputValidator.*;
import static com.healthcheckassistant.v2.registration.RegistrationIssue.Code.*;

/** Validates selected-demand relationships only; does not solve timing, allocate stations or promote SOFT advice. */
final class RegistrationRuleValidator {
    private record Bounds(long min,Long max) {}
    static List<RegistrationPlan.HardConstraint> validate(RegistrationContext context,List<Requirement> requirements,
            Map<String,RegistrationContext.ExamDefinition> catalog,List<RegistrationIssue> issues,List<RegistrationIssue> warnings) {
        if(context.rules()==null || context.rules().size()>4096) {
            issue(issues,HARD_RULE_INVALID,"context.rules");return List.of();
        }
        var definitions=new HashMap<String,RegistrationContext.ExamDefinition>();
        catalog.values().forEach(exam->definitions.put(exam.examDefId(),exam));
        var selected=new HashMap<String,List<Requirement>>();
        for(var row:requirements) {
            var definition=catalog.get(row.examCode());
            if(definition!=null) selected.computeIfAbsent(definition.examDefId(),key->new ArrayList<>()).add(row);
        }
        var constraints=new ArrayList<RegistrationPlan.HardConstraint>();
        var seen=new HashSet<String>();var graph=new HashMap<String,Set<String>>();var bounds=new HashMap<String,Bounds>();
        var boundaryRules=new ArrayList<RegistrationContext.Rule>();
        for(int i=0;i<context.rules().size();i++) {
            var rule=context.rules().get(i);String at="context.rules["+i+"]";
            if(rule==null || !text(rule.ruleCode(),64) || !seen.add(rule.ruleCode())) {
                issue(issues,HARD_RULE_INVALID,at);continue;
            }
            if("SOFT".equals(rule.strength())) { issue(warnings,SOFT_RULE_NOT_ENFORCED,at);continue; }
            if(!"HARD".equals(rule.strength()) || !Objects.equals(context.rulesetId(),rule.rulesetId())) {
                issue(issues,HARD_RULE_INVALID,at);continue;
            }
            if(rule.type()==null || !Set.of("PRECEDENCE","FIRST","LAST").contains(rule.type())) {
                issue(issues,HARD_RULE_UNSUPPORTED,at);continue;
            }
            if(!definitions.containsKey(rule.toExamId()) || !"ANY".equals(rule.appliesVariant())) {
                issue(issues,HARD_RULE_INVALID,at);continue;
            }
            if(!"PRECEDENCE".equals(rule.type())) {
                if(rule.fromExamId()!=null || rule.fromAnchor()!=null || rule.toAnchor()!=null
                        || rule.minLagSec()!=null || rule.maxLagSec()!=null) issue(issues,HARD_RULE_INVALID,at);
                else boundaryRules.add(rule);
                continue;
            }
            if(!definitions.containsKey(rule.fromExamId()) || rule.fromExamId().equals(rule.toExamId())
                    || rule.fromAnchor()==null || !Set.of("START","END").contains(rule.fromAnchor())
                    || rule.toAnchor()==null || !Set.of("START","END").contains(rule.toAnchor())
                    || rule.minLagSec()==null || rule.minLagSec()<0 || rule.minLagSec()>9999999999L
                    || (rule.maxLagSec()!=null && (rule.maxLagSec()<rule.minLagSec() || rule.maxLagSec()>9999999999L))) {
                issue(issues,HARD_RULE_INVALID,at);continue;
            }
            var targets=selected.getOrDefault(rule.toExamId(),List.of());
            if(targets.isEmpty()) continue; // Unselected clinical definitions never become new requirements.
            var predecessors=selected.getOrDefault(rule.fromExamId(),List.of());
            if(predecessors.isEmpty()) { issue(issues,HARD_PREDECESSOR_MISSING,at);continue; }
            if(targets.size()!=1 || predecessors.size()!=1) {
                issue(issues,PRECEDENCE_OCCURRENCE_POLICY_UNCONFIRMED,at);continue;
            }
            if("FIRST".equals(definitions.get(rule.toExamId()).flowRole())
                    || "LAST".equals(definitions.get(rule.fromExamId()).flowRole()))
                issue(issues,HARD_RULE_CONFLICT,at);
            if(targets.get(0).required() && !predecessors.get(0).required()) issue(issues,HARD_PREDECESSOR_OPTIONAL,at);
            String key=rule.fromExamId()+"|"+rule.toExamId()+"|"+rule.fromAnchor()+"|"+rule.toAnchor();
            var old=bounds.get(key);
            long min=old==null?rule.minLagSec():Math.max(old.min(),rule.minLagSec());
            Long max=old==null?rule.maxLagSec():minimum(old.max(),rule.maxLagSec());
            if(max!=null && min>max) issue(issues,HARD_RULE_CONFLICT,at);
            bounds.put(key,new Bounds(min,max));
            graph.computeIfAbsent(rule.fromExamId(),unused->new LinkedHashSet<>()).add(rule.toExamId());
            constraints.add(new RegistrationPlan.HardConstraint(rule.ruleCode(),rule.fromExamId(),rule.toExamId(),
                rule.fromAnchor(),rule.toAnchor(),rule.minLagSec(),rule.maxLagSec()));
        }
        for(String role:List.of("FIRST","LAST")) {
            var defs=catalog.values().stream().filter(d->role.equals(d.flowRole())).toList();
            var matching=boundaryRules.stream().filter(r->role.equals(r.type())).toList();
            if(defs.size()!=1 || matching.size()!=1 || !matching.get(0).toExamId().equals(defs.get(0).examDefId()))
                issue(issues,FIRST_LAST_DEFINITION_INVALID,"context."+role);
            else {
                var demand=selected.getOrDefault(defs.get(0).examDefId(),List.of());
                if(demand.size()!=1 || !demand.get(0).required()) issue(issues,FIRST_LAST_REQUIREMENT_MISSING,"examRequirements."+role);
            }
        }
        var colors=new HashMap<String,Integer>();
        for(var node:graph.keySet()) if(cyclic(node,graph,colors)) { issue(issues,HARD_RULE_CYCLE,"context.rules");break; }
        if(!constraints.isEmpty()) issue(warnings,TIMING_NOT_EVALUATED,"constraints");
        return List.copyOf(constraints);
    }
    private static Long minimum(Long a,Long b) { return a==null?b:b==null?a:Math.min(a,b); }
    private static boolean cyclic(String node,Map<String,Set<String>> graph,Map<String,Integer> colors) {
        int color=colors.getOrDefault(node,0);if(color==1) return true;if(color==2) return false;
        colors.put(node,1);
        for(String next:graph.getOrDefault(node,Set.of())) if(cyclic(next,graph,colors)) return true;
        colors.put(node,2);return false;
    }
}

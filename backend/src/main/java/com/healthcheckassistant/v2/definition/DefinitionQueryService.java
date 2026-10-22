package com.healthcheckassistant.v2.definition;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.definition.dto.*;
import com.healthcheckassistant.v2.security.V2Authorization.Access;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Set;
import static com.healthcheckassistant.v2.security.V2Authorization.requirePreview;

@Service
public class DefinitionQueryService {
    private final DefinitionRepository repository;
    public DefinitionQueryService(DefinitionRepository repository) { this.repository = repository; }

    static String code(String value) {
        if (value == null || value.isBlank() || value.codePointCount(0,value.length()) > 64
                || !value.equals(value.strip()) || value.codePoints().anyMatch(Character::isISOControl))
            throw V2ApiException.invalid();
        return value;
    }
    private static String optionalCode(String value) { return value == null ? null : code(value); }
    private static String choice(String value, String... allowed) {
        if (value != null && !Set.of(allowed).contains(value)) throw V2ApiException.invalid();
        return value;
    }
    private static V2ApiException missing() {
        return new V2ApiException(404,"RULESET_NOT_FOUND","找不到規則版本");
    }
    private RulesetSummary parent(String version, Access access) {
        var s = repository.findSummary(code(version)).orElseThrow(DefinitionQueryService::missing);
        requirePreview(access,s.status()); return s;
    }
    private static <T> DefinitionListResponse<T> wrap(RulesetSummary s, List<T> items) {
        return new DefinitionListResponse<>(List.copyOf(items),items.size(),s.versionCode(),s.status(),s.previewOnly());
    }
    public RulesetListResponse listRulesets(String status, Access access) {
        String selected = status == null ? "APPROVED" : choice(status,"DRAFT","APPROVED","RETIRED","ARCHIVE");
        requirePreview(access,selected);
        var items = repository.listRulesets(selected);
        items.forEach(s -> requirePreview(access,s.status()));
        return new RulesetListResponse(List.copyOf(items),items.size());
    }
    public RulesetDetailResponse getRuleset(String version, Access access) {
        parent(version,access);
        var detail = repository.findDetail(version).orElseThrow(DefinitionQueryService::missing);
        requirePreview(access,detail.status()); return detail;
    }
    public DefinitionListResponse<ExamDefinitionResponse> listExamDefinitions(String version,String kind,String role,Access access) {
        choice(kind,"EXAM","SERVICE"); choice(role,"FIRST","NORMAL","LAST");
        var s = parent(version,access); return wrap(s,repository.exams(s.rulesetId(),kind,role));
    }
    public DefinitionListResponse<LocationResponse> listLocations(String version,Access access) {
        var s = parent(version,access); return wrap(s,repository.locations(s.rulesetId()));
    }
    public DefinitionListResponse<CheckpointResponse> listCheckpoints(String version,String location,String known,Access access) {
        optionalCode(location); choice(known,"true","false");
        if (location != null && known != null) throw V2ApiException.invalid();
        var s = parent(version,access);
        return wrap(s,repository.checkpoints(s.rulesetId(),location,known == null ? null : Boolean.valueOf(known)));
    }
    public DefinitionListResponse<OfferingResponse> listOfferings(String version,String exam,String checkpoint,Access access) {
        optionalCode(exam); optionalCode(checkpoint);
        var s = parent(version,access); return wrap(s,repository.offerings(s.rulesetId(),exam,checkpoint));
    }
    public DefinitionListResponse<ExamRuleResponse> listExamRules(String version,String strength,String type,String exam,Access access) {
        choice(strength,"HARD","SOFT"); choice(type,"PRECEDENCE","FIRST","LAST","LOCAL_END_PREF","PRIORITY_PREF"); optionalCode(exam);
        var s = parent(version,access); return wrap(s,repository.rules(s.rulesetId(),strength,type,exam));
    }
    public DefinitionListResponse<TravelTimeResponse> listTravelTimes(String version,String kind,Access access) {
        choice(kind,"HINT","EDGE");
        var s = parent(version,access); return wrap(s,repository.travel(s.rulesetId(),kind));
    }
}

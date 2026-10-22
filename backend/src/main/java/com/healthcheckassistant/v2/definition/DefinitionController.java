package com.healthcheckassistant.v2.definition;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.definition.dto.*;
import com.healthcheckassistant.v2.security.V2Authorization;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import java.util.Set;

@RestController
@RequestMapping("/api/v2/rulesets")
public class DefinitionController {
    private final DefinitionQueryService service;
    private final V2Authorization authorization;
    public DefinitionController(DefinitionQueryService service,V2Authorization authorization) {
        this.service = service; this.authorization = authorization;
    }
    private V2Authorization.Access access(HttpServletRequest request,HttpServletResponse response,String... names) {
        response.setHeader("Cache-Control","no-store");
        var access = authorization.requireRead(request);
        var allowed = Set.of(names);
        request.getParameterMap().forEach((key,values) -> {
            if (!allowed.contains(key) || values.length != 1) throw V2ApiException.invalid();
        });
        return access;
    }
    @GetMapping
    public RulesetListResponse list(@RequestParam(required=false) String status,HttpServletRequest req,HttpServletResponse res) {
        return service.listRulesets(status,access(req,res,"status"));
    }
    @GetMapping("/{versionCode}")
    public RulesetDetailResponse detail(@PathVariable String versionCode,HttpServletRequest req,HttpServletResponse res) {
        return service.getRuleset(versionCode,access(req,res));
    }
    @GetMapping("/{versionCode}/exam-definitions")
    public DefinitionListResponse<ExamDefinitionResponse> exams(@PathVariable String versionCode,
            @RequestParam(required=false) String kind,@RequestParam(required=false) String flowRole,HttpServletRequest req,HttpServletResponse res) {
        return service.listExamDefinitions(versionCode,kind,flowRole,access(req,res,"kind","flowRole"));
    }
    @GetMapping("/{versionCode}/locations")
    public DefinitionListResponse<LocationResponse> locations(@PathVariable String versionCode,HttpServletRequest req,HttpServletResponse res) {
        return service.listLocations(versionCode,access(req,res));
    }
    @GetMapping("/{versionCode}/checkpoints")
    public DefinitionListResponse<CheckpointResponse> checkpoints(@PathVariable String versionCode,
            @RequestParam(required=false) String locationCode,@RequestParam(required=false) String locationKnown,HttpServletRequest req,HttpServletResponse res) {
        return service.listCheckpoints(versionCode,locationCode,locationKnown,access(req,res,"locationCode","locationKnown"));
    }
    @GetMapping("/{versionCode}/offerings")
    public DefinitionListResponse<OfferingResponse> offerings(@PathVariable String versionCode,
            @RequestParam(required=false) String examCode,@RequestParam(required=false) String checkpointCode,HttpServletRequest req,HttpServletResponse res) {
        return service.listOfferings(versionCode,examCode,checkpointCode,access(req,res,"examCode","checkpointCode"));
    }
    @GetMapping("/{versionCode}/exam-rules")
    public DefinitionListResponse<ExamRuleResponse> rules(@PathVariable String versionCode,
            @RequestParam(required=false) String strength,@RequestParam(required=false) String ruleType,
            @RequestParam(required=false) String examCode,HttpServletRequest req,HttpServletResponse res) {
        return service.listExamRules(versionCode,strength,ruleType,examCode,access(req,res,"strength","ruleType","examCode"));
    }
    @GetMapping("/{versionCode}/travel-times")
    public DefinitionListResponse<TravelTimeResponse> travel(@PathVariable String versionCode,
            @RequestParam(required=false) String recordKind,HttpServletRequest req,HttpServletResponse res) {
        return service.listTravelTimes(versionCode,recordKind,access(req,res,"recordKind"));
    }
}

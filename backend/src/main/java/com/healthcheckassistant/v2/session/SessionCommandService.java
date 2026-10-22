package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.SessionPreparationPolicy;
import com.healthcheckassistant.v2.security.V2Authorization.Access;
import com.healthcheckassistant.v2.session.dto.CreateDraftSessionRequest;
import com.healthcheckassistant.v2.session.dto.SessionResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.DateTimeException;
import java.util.Set;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.regex.Pattern;

@Service
public class SessionCommandService {
    private final SessionPreparationPolicy policy;
    private final SessionWriteRepository repository;
    private final SessionQueryService query;
    private static final Pattern CODE_UNIQUE=Pattern.compile("\\((?:\"?HEALTH_CHECK\"?\\.)?\"?U_SE_01\"?\\)",Pattern.CASE_INSENSITIVE);
    public SessionCommandService(SessionPreparationPolicy policy,SessionWriteRepository repository,SessionQueryService query) {
        this.policy=policy;this.repository=repository;this.query=query;
    }
    @Transactional
    public SessionResponse create(CreateDraftSessionRequest request) {
        String actor=policy.requireCreateActor();
        if(request==null) throw V2ApiException.invalid();
        var input=request.validate();
        var parent=repository.lockRuleset(input.versionCode()).orElseThrow(() -> new V2ApiException(404,"RULESET_NOT_FOUND","找不到規則版本"));
        if(!Set.of("DRAFT","APPROVED").contains(parent.status()))
            throw new V2ApiException(422,"RULESET_NOT_AVAILABLE","此規則版本不能建立準備場次");
        if(input.expectedRulesetRowVersion().compareTo(new BigDecimal(parent.rowVersion()))!=0)
            throw new V2ApiException(409,"RULESET_VERSION_CONFLICT","規則版本已變更，請重新查詢");
        if(input.startsAt()!=null) {
            try {
                if(parent.defaultStartLocal()==null || !input.startsAt().atZoneSameInstant(ZoneId.of(input.timezoneRegion())).toLocalTime()
                        .equals(LocalTime.parse(parent.defaultStartLocal()))) throw startMismatch();
            } catch(DateTimeException e) { throw startMismatch(); }
        }
        BigDecimal id=repository.nextId();
        if(id==null || !id.toPlainString().matches("[1-9][0-9]{0,18}")) throw new IllegalStateException("Invalid session sequence value");
        try { repository.insertDraft(id,new BigDecimal(parent.rulesetId()),input,actor); }
        catch(DataIntegrityViolationException exception) {
            if(codeExists(exception)) throw new V2ApiException(409,"SESSION_CODE_EXISTS","場次代碼已存在，請先查詢核對");
            throw exception;
        }
        var result=query.detail(id.toPlainString(),new Access(true,true));
        if(!"LIVE".equals(result.mode()) || !"DRAFT".equals(result.status()) || result.activeCalRev()!=null
                || !"0".equals(result.stateRev()) || !"0".equals(result.rowVersion()))
            throw new IllegalStateException("Invalid draft session readback");
        return result;
    }
    private static V2ApiException startMismatch() { return new V2ApiException(422,"SESSION_START_POLICY_MISMATCH","開始時間不符合規則版本的已知開始政策"); }
    private static boolean codeExists(Throwable error) {
        var seen=Collections.newSetFromMap(new IdentityHashMap<Throwable,Boolean>());
        for(int i=0;error!=null && i<16 && seen.add(error);i++,error=error.getCause()) {
            if(error instanceof SQLException sql && sql.getErrorCode()==1 && sql.getMessage()!=null
                    && CODE_UNIQUE.matcher(sql.getMessage()).find()) return true;
        }
        return false;
    }
}

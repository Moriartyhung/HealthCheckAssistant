package com.healthcheckassistant.v2.visit;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

final class VisitReadFixtures {
    static final String SID="9007199254740993", RS="9007199254740994", VID="9007199254740995", TID="9999999999999999999";
    static final String PATIENT="SYNTHETIC-A";
    static VisitReadScope scope(String subject) {
        return new VisitReadScope(subject,Map.of(SID,Set.of(PATIENT),"2",Set.of("SYNTHETIC-B")));
    }
    static Map<String,Object> values(boolean task,boolean empty) {
        var m=new HashMap<String,Object>();
        m.put("P_SESSION_ID",new BigDecimal(SID)); m.put("P_RULESET_ID",new BigDecimal(RS));
        m.put("P_VERSION_CODE","fixture-rules"); m.put("P_MODE","LIVE"); m.put("P_STATUS","DRAFT"); m.put("P_RULESET_STATUS","DRAFT");
        m.put("TOTAL_COUNT",BigDecimal.valueOf(empty?0:1));
        if(task) {
            m.put("P_VISIT_ID",new BigDecimal(VID)); m.put("P_PATIENT_ID",PATIENT);
            m.put("P_FLOW_MODE","ADVANCED"); m.put("P_VISIT_STATUS","PLANNED");
        }
        if(!empty) {
            m.put("VISIT_ID",new BigDecimal(VID)); m.put("SESSION_ID",new BigDecimal(SID)); m.put("RULESET_ID",new BigDecimal(RS));
            m.put("PATIENT_ID",PATIENT); m.put("OCCURRENCE_NO",new BigDecimal("9999999999"));
            m.put("ROW_VERSION",new BigDecimal("9999999999999999998"));
            m.put("FLOW_MODE","ADVANCED"); m.put("STATUS",task?"PENDING":"PLANNED");
            if(task) {
                m.put("TASK_ID",new BigDecimal(TID)); m.put("EXAM_DEF_ID",new BigDecimal("9007199254740996"));
                m.put("EXAM_CODE","REGISTRATION"); m.put("EXAM_NAME","合成櫃檯");
                m.put("VARIANT_CODE","UNKNOWN"); m.put("REQUIRED","Y"); m.put("SOURCE_KIND","LIVE");
            }
        }
        return m;
    }
    static ResultSet resultSet(Map<String,Object> values) throws Exception {
        var rs=mock(ResultSet.class);
        when(rs.getBigDecimal(anyString())).thenAnswer(c->values.get(c.getArgument(0)));
        when(rs.getString(anyString())).thenAnswer(c->values.get(c.getArgument(0)));
        when(rs.getObject(anyString(),eq(OffsetDateTime.class))).thenAnswer(c->values.get(c.getArgument(0)));
        return rs;
    }
}

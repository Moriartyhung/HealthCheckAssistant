package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.session.dto.CreateDraftSessionRequest;
import com.healthcheckassistant.v2.common.V2ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class CreateDraftSessionRequestTest {
    @Test void trailingJsonCannotBeIgnoredAsASecondCommand() {
        String body="""
            {"sessionCode":"fixture-session","versionCode":"fixture-version","timezoneRegion":"Asia/Taipei","expectedRulesetRowVersion":"0"}
            {"status":"OPEN"}
            """;
        assertThatThrownBy(()->new com.fasterxml.jackson.databind.ObjectMapper().readValue(body,CreateDraftSessionRequest.class))
                .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
    }
    CreateDraftSessionRequest request(String start,String end,String zone,String revision) {
        return new CreateDraftSessionRequest("fixture-session","fixture-version",start,end,zone,revision);
    }
    @Test void nullTimesAndLargeRevisionsAreNotGuessedOrRounded() {
        var result=request(null,null,"Asia/Taipei","9999999999999999999").validate();
        assertThat(result.startsAt()).isNull();assertThat(result.endsAt()).isNull();
        assertThat(result.expectedRulesetRowVersion().toPlainString()).isEqualTo("9999999999999999999");
    }
    @ParameterizedTest @ValueSource(strings={"","-1","01","1.0","10000000000000000000"," 0","1e2"})
    void nonCanonicalOrOversizedRevisionIsRejected(String revision) {
        assertThatThrownBy(()->request(null,null,"Asia/Taipei",revision).validate()).isInstanceOf(V2ApiException.class);
    }
    @ParameterizedTest @ValueSource(strings={"2026-10-20T08:00:00","2026-10-20T08:00:00Z","2026-10-20T08:00:00.1234567+08:00",
            "0000-10-20T08:00:00+08:00","invalid","2026-02-30T08:00:00+08:00"})
    void missingOffsetWrongOffsetPrecisionAndInvalidDatesAreRejected(String time) {
        assertThatThrownBy(()->request(time,null,"Asia/Taipei","0").validate()).isInstanceOf(V2ApiException.class);
    }
    @ParameterizedTest @ValueSource(strings={"UTC+08:00","unknown"," Asia/Taipei","+08:00"})
    void regionMustBeExplicitValidRegionWithoutFallback(String zone) {
        assertThatThrownBy(()->request(null,null,zone,"0").validate()).isInstanceOf(V2ApiException.class);
    }
    @Test void equalAndReversedRangesAreBusinessErrors() {
        for(String end:java.util.List.of("2026-10-20T08:00:00+08:00","2026-10-20T07:59:00+08:00"))
            assertThatThrownBy(()->request("2026-10-20T08:00:00+08:00",end,"Asia/Taipei","0").validate())
                    .isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.status()).isEqualTo(422));
    }
    @Test void unicodeCharLimitAndSessionCodeWhitespaceAreEnforcedWithoutChangingCase() {
        var valid=new CreateDraftSessionRequest("場".repeat(64),"fixture-version",null,null,"Asia/Taipei","0");
        assertThat(valid.validate().sessionCode()).isEqualTo("場".repeat(64));
        for(String code:java.util.List.of("場".repeat(65),"two words"," leading","trailing ","with\ncontrol"))
            assertThatThrownBy(()->new CreateDraftSessionRequest(code,"fixture-version",null,null,"Asia/Taipei","0").validate())
                    .isInstanceOf(V2ApiException.class);
        assertThat(new CreateDraftSessionRequest("AbC","fixture-version",null,null,"Asia/Taipei","0").validate().sessionCode()).isEqualTo("AbC");
    }
}

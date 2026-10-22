package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.V2Authorization.Access;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.*;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SessionQueryServiceTest {
    SessionRepository repository=mock(SessionRepository.class);
    SessionQueryService service=new SessionQueryService(repository,Clock.fixed(Instant.parse("2026-10-19T04:00:00Z"),ZoneId.of("Asia/Taipei")));
    Access preview=new Access(true), reader=new Access(false);
    private void present(SessionSnapshot row) {when(repository.find(row.sessionId())).thenReturn(Optional.of(row));}
    @Test void draftMissingOperatingInputsNeverReportsReady() {
        present(SessionFixtures.draft());var result=service.detail(SessionFixtures.ID,preview);
        assertThat(result.sessionId()).isEqualTo(SessionFixtures.ID);assertThat(result.localDate()).isEqualTo(LocalDate.parse("2026-10-19"));
        var readiness=result.readiness();assertThat(readiness.canOpen()).isFalse();assertThat(readiness.schedulingReady()).isFalse();
        assertThat(readiness.evaluatedAt().toString()).isEqualTo("2026-10-19T12:00+08:00");
        assertThat(readiness.blockers()).extracting(b->b.code()).contains("RULESET_NOT_APPROVED","SESSION_END_MISSING","CALENDAR_UNPUBLISHED","CAPACITY_UNCONFIRMED","DEMAND_UNCONFIRMED","NOT_EVALUATED");
    }
    @Test void publishedCalendarAndPresentCapacityAreNotMistakenForFullOperationalValidation() {
        present(SessionFixtures.row("APPROVED","DRAFT","1","PUBLISHED",true));
        var result=service.readiness(SessionFixtures.ID,preview);
        assertThat(result.blockers()).extracting(b->b.code()).doesNotContain("RULESET_NOT_APPROVED","SESSION_END_MISSING","CALENDAR_UNPUBLISHED","CAPACITY_UNCONFIRMED","DEMAND_UNCONFIRMED","SESSION_START_POLICY_MISMATCH")
                .contains("CAPACITY_NOT_FULLY_EVALUATED","NOT_EVALUATED","WRITE_AUTH_UNAVAILABLE");
        assertThat(result.canOpen()).isFalse();assertThat(result.canExecute()).isFalse();assertThat(result.canSaveDraft()).isFalse();
        assertThat(result.assessmentStatus()).isEqualTo("PARTIALLY_EVALUATED");
    }
    @Test void nullStartAndInvalidZoneStayUnknownRatherThanUsingSystemDate() {
        present(SessionFixtures.times(SessionFixtures.draft(),null,null,"invalid/fixture-zone"));
        var result=service.detail(SessionFixtures.ID,preview);
        assertThat(result.localDate()).isNull();assertThat(result.startsAt()).isNull();
        assertThat(result.readiness().blockers()).extracting(b->b.code()).contains("SESSION_DATE_MISSING","TIME_POLICY_INVALID");
    }
    @Test void localDateUsesSessionRegionAcrossUtcDateBoundary() {
        present(SessionFixtures.times(SessionFixtures.draft(),OffsetDateTime.parse("2026-10-18T17:00:00Z"),null,"Asia/Taipei"));
        assertThat(service.detail(SessionFixtures.ID,preview).localDate()).isEqualTo(LocalDate.parse("2026-10-19"));
    }
    @Test void missingCalendarPublicationAndInvalidTimeRangeAreReported() {
        var row=SessionFixtures.row("APPROVED","DRAFT","1","DRAFT",true);
        present(SessionFixtures.times(row,row.startsAt(),row.startsAt().minusSeconds(1),"Asia/Taipei"));
        assertThat(service.readiness(SessionFixtures.ID,preview).blockers()).extracting(b->b.code()).contains("CALENDAR_UNPUBLISHED","SESSION_TIME_RANGE_INVALID");
    }
    @Test void absentSessionIs404() {
        when(repository.find("1")).thenReturn(Optional.empty());
        assertThatThrownBy(()->service.detail("1",preview)).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.status()).isEqualTo(404));
    }
    @ParameterizedTest @ValueSource(strings={"0","-1","01","10000000000000000000","1 OR 1=1"," 1","1.1"})
    void invalidIdRejectedBeforeQuery(String id) {
        assertThatThrownBy(()->service.readiness(id,preview)).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.status()).isEqualTo(400));verifyNoInteractions(repository);
    }
    @Test void readOnlyRoleCannotReadDraftRulesetOrPreparationSession() {
        present(SessionFixtures.draft());
        assertThatThrownBy(()->service.detail(SessionFixtures.ID,reader)).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.status()).isEqualTo(403));
        present(SessionFixtures.row("APPROVED","DRAFT","1","PUBLISHED",true));
        assertThatThrownBy(()->service.detail(SessionFixtures.ID,reader)).isInstanceOf(V2ApiException.class);
        present(SessionFixtures.row("APPROVED","OPEN","1","PUBLISHED",true));
        assertThat(service.detail(SessionFixtures.ID,reader).status()).isEqualTo("OPEN");
    }
    @Test void defaultsAndReaderScopeArePassedToRepository() {
        when(repository.list(any())).thenReturn(new SessionRepository.Page(List.of(),17));
        var result=service.list(null,null,null,null,null,null,reader);
        assertThat(result.items()).isEmpty();assertThat(result.total()).isEqualTo(17);assertThat(result.size()).isEqualTo(20);
        verify(repository).list(new SessionQuery(null,null,null,null,0,20,false));
    }
    @Test void draftFilterIsForbiddenWithoutPreviewEvenWhenNoData() {
        assertThatThrownBy(()->service.list("DRAFT",null,null,null,null,null,reader)).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.status()).isEqualTo(403));verifyNoInteractions(repository);
    }
    @Test void reversedDateBoundsAre400BeforeAnyQuery() {
        assertThatThrownBy(()->service.list(null,null,"2026-10-20","2026-10-19",null,null,preview)).isInstanceOf(V2ApiException.class);verifyNoInteractions(repository);
    }
}

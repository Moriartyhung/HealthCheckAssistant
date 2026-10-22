package com.healthcheckassistant.v2.definition;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.definition.dto.RulesetSummary;
import com.healthcheckassistant.v2.security.V2Authorization.Access;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DefinitionQueryServiceTest {
    DefinitionRepository repository = mock(DefinitionRepository.class);
    DefinitionQueryService service = new DefinitionQueryService(repository);
    Access preview = new Access(true);
    RulesetSummary draft = new RulesetSummary(TeacherFixture.RID,TeacherFixture.VERSION,"DRAFT","08:00",null,null,true,false,false);

    @Test void defaultQueriesApprovedOnlyEvenWhenItIsEmpty() {
        when(repository.listRulesets("APPROVED")).thenReturn(List.of());
        assertThat(service.listRulesets(null,new Access(false)).items()).isEmpty();
        verify(repository).listRulesets("APPROVED"); verifyNoMoreInteractions(repository);
    }

    @Test void unprivilegedDraftDoesNotQueryChildren() {
        when(repository.findSummary(TeacherFixture.VERSION)).thenReturn(Optional.of(draft));
        assertThatThrownBy(() -> service.listOfferings(TeacherFixture.VERSION,null,null,new Access(false)))
                .isInstanceOfSatisfying(V2ApiException.class,e -> assertThat(e.status()).isEqualTo(403));
        verify(repository,never()).offerings(anyString(),any(),any());
    }

    @Test void childrenUseResolvedNumericVersionKeyAndEmptyCollectionIsValid() {
        when(repository.findSummary(TeacherFixture.VERSION)).thenReturn(Optional.of(draft));
        when(repository.offerings(TeacherFixture.RID,"MRI","501")).thenReturn(List.of());
        var result = service.listOfferings(TeacherFixture.VERSION,"MRI","501",preview);
        assertThat(result.total()).isZero(); assertThat(result.rulesetStatus()).isEqualTo("DRAFT"); assertThat(result.previewOnly()).isTrue();
        verify(repository).offerings(TeacherFixture.RID,"MRI","501");
    }

    @ParameterizedTest @ValueSource(strings={" "," leading","trailing ","bad\ncode"})
    void invalidVersionIsRejectedBeforeQuery(String version) {
        assertThatThrownBy(() -> service.getRuleset(version,preview)).isInstanceOf(V2ApiException.class);
        verifyNoInteractions(repository);
    }

    @Test void overlongAndUnicodeCodeLengthsAreCheckedByCodePoint() {
        assertThatThrownBy(() -> service.getRuleset("a".repeat(65),preview)).isInstanceOf(V2ApiException.class);
        String valid = "測".repeat(64);
        when(repository.findSummary(valid)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getRuleset(valid,preview))
                .isInstanceOfSatisfying(V2ApiException.class,e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test void nonexistentParentDoesNotQueryChildren() {
        when(repository.findSummary("ABSENT")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.listLocations("ABSENT",preview))
                .isInstanceOfSatisfying(V2ApiException.class,e -> assertThat(e.code()).isEqualTo("RULESET_NOT_FOUND"));
        verify(repository,never()).locations(any());
    }
}

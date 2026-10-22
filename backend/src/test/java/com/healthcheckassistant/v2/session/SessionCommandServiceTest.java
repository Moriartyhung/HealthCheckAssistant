package com.healthcheckassistant.v2.session;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.security.SessionPreparationPolicy;
import com.healthcheckassistant.v2.session.dto.CreateDraftSessionRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.math.BigDecimal;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class SessionCommandServiceTest {
    SessionPreparationPolicy policy=mock(SessionPreparationPolicy.class);
    SessionWriteRepository repository=mock(SessionWriteRepository.class);
    SessionRepository reads=mock(SessionRepository.class);
    SessionCommandService service=new SessionCommandService(policy,repository,new SessionQueryService(reads,java.time.Clock.systemUTC()));
    CreateDraftSessionRequest request=new CreateDraftSessionRequest("fixture-session","fixture-version",null,null,"Asia/Taipei","0");
    @BeforeEach void fixture() {
        when(policy.requireCreateActor()).thenReturn("actor-fixture");
        parent("DRAFT","0");
        when(repository.nextId()).thenReturn(new BigDecimal(SessionFixtures.ID));
        when(reads.find(SessionFixtures.ID)).thenReturn(Optional.of(new SessionSnapshot(SessionFixtures.ID,"fixture-session",
                SessionFixtures.RS,"fixture-version","LIVE","DRAFT",null,null,"Asia/Taipei",null,"0","0","DRAFT","08:00",
                null,null,null,0,43,43)));
    }
    void parent(String status,String revision) {
        when(repository.lockRuleset("fixture-version")).thenReturn(Optional.of(new SessionWriteRepository.Ruleset(SessionFixtures.RS,status,revision,"08:00")));
    }
    @Test void validDraftPreservesUnknownsAndNeverApprovesRulesOrOpensSession() {
        var result=service.create(request);
        assertThat(result.mode()).isEqualTo("LIVE");assertThat(result.status()).isEqualTo("DRAFT");
        assertThat(result.activeCalRev()).isNull();assertThat(result.startsAt()).isNull();
        assertThat(result.readiness().rulesetStatus()).isEqualTo("DRAFT");assertThat(result.readiness().canOpen()).isFalse();
        var order=inOrder(policy,repository,reads);
        order.verify(policy).requireCreateActor();order.verify(repository).lockRuleset("fixture-version");
        order.verify(repository).nextId();order.verify(repository).insertDraft(eq(new BigDecimal(SessionFixtures.ID)),eq(new BigDecimal(SessionFixtures.RS)),any(),eq("actor-fixture"));
        order.verify(reads).find(SessionFixtures.ID);order.verifyNoMoreInteractions();
    }
    @Test void missingAuthorizationStopsBeforeAnyRepositorySql() {
        when(policy.requireCreateActor()).thenThrow(new V2ApiException(403,"FORBIDDEN","denied"));
        assertThatThrownBy(()->service.create(request)).isInstanceOf(V2ApiException.class);verifyNoInteractions(repository,reads);
    }
    @Test void missingRulesetIs404WithoutSequenceOrInsert() {
        when(repository.lockRuleset(anyString())).thenReturn(Optional.empty());
        assertThatThrownBy(()->service.create(request)).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.status()).isEqualTo(404));
        verify(repository,never()).nextId();verifyNoInteractions(reads);
    }
    @ParameterizedTest @ValueSource(strings={"RETIRED","ARCHIVE"})
    void retiredAndArchiveParentsAreNotNewPreparationSources(String status) {
        parent(status,"0");
        assertThatThrownBy(()->service.create(request)).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.status()).isEqualTo(422));
        verify(repository,never()).nextId();
    }
    @Test void approvedParentMayAlsoBeReferencedButCreatesOnlyDraft() { parent("APPROVED","0"); assertThat(service.create(request).status()).isEqualTo("DRAFT"); }
    @Test void staleParentRevisionIs409UnderParentLock() {
        parent("DRAFT","1");
        assertThatThrownBy(()->service.create(request)).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.code()).isEqualTo("RULESET_VERSION_CONFLICT"));
        verify(repository,never()).nextId();
    }
    @ParameterizedTest @ValueSource(strings={"ORA-00001: unique constraint (HEALTH_CHECK.U_SE_01) violated","unique constraint (\"HEALTH_CHECK\".\"U_SE_01\") violated"})
    void onlyOracleSessionCodeUniqueViolationBecomes409(String message) {
        doThrow(new DataIntegrityViolationException("fixture",new SQLException(message,"23000",1))).when(repository).insertDraft(any(),any(),any(),any());
        assertThatThrownBy(()->service.create(request)).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.code()).isEqualTo("SESSION_CODE_EXISTS"));
        verifyNoInteractions(reads);
    }
    @ParameterizedTest @ValueSource(strings={"(HEALTH_CHECK.PK_SE)","(HEALTH_CHECK.U_SE_02)","(HEALTH_CHECK.U_SE_010)"})
    void otherIntegrityErrorsAreNotDisguisedAsDuplicateCode(String constraint) {
        var failure=new DataIntegrityViolationException("fixture",new SQLException("unique "+constraint,"23000",1));
        doThrow(failure).when(repository).insertDraft(any(),any(),any(),any());
        assertThatThrownBy(()->service.create(request)).isSameAs(failure);
    }
    @Test void parentKnownStartPolicyIsCheckedBeforeSequence() {
        var late=new CreateDraftSessionRequest("fixture-session","fixture-version","2026-10-20T09:00:00+08:00",null,"Asia/Taipei","0");
        assertThatThrownBy(()->service.create(late)).isInstanceOfSatisfying(V2ApiException.class,e->assertThat(e.code()).isEqualTo("SESSION_START_POLICY_MISMATCH"));
        verify(repository,never()).nextId();
    }
    @Test void malformedInputDoesNotReachParentOrSequence() {
        var invalid=new CreateDraftSessionRequest(" bad","fixture-version",null,null,"Asia/Taipei","0");
        assertThatThrownBy(()->service.create(invalid)).isInstanceOf(V2ApiException.class);verifyNoInteractions(repository,reads);
    }
    private SessionCommandService transactional(Connection connection) throws Exception {
        var source=mock(DataSource.class);when(source.getConnection()).thenReturn(connection);when(connection.getAutoCommit()).thenReturn(true);
        var proxy=new ProxyFactory(service);proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),new AnnotationTransactionAttributeSource()));
        return (SessionCommandService)proxy.getProxy();
    }
    @Test void springTransactionCommitsOnlyAfterSuccessfulReadback() throws Exception {
        var connection=mock(Connection.class);var target=transactional(connection);target.create(request);
        var order=inOrder(repository,reads,connection);order.verify(repository).lockRuleset(any());order.verify(repository).nextId();
        order.verify(repository).insertDraft(any(),any(),any(),any());order.verify(reads).find(any());order.verify(connection).commit();
        verify(connection,never()).rollback();
    }
    @Test void readbackFailureRollsBackInsertedDraftThroughRealTransactionInterceptor() throws Exception {
        var connection=mock(Connection.class);var target=transactional(connection);
        when(reads.find(any())).thenThrow(new IllegalStateException("synthetic readback failure"));
        assertThatThrownBy(()->target.create(request)).isInstanceOf(IllegalStateException.class);
        verify(repository).insertDraft(any(),any(),any(),any());verify(connection).rollback();verify(connection,never()).commit();
    }
    @Test void insertFailureRollsBackAndCannotReturnPartialSuccess() throws Exception {
        var connection=mock(Connection.class);var target=transactional(connection);
        doThrow(new DataIntegrityViolationException("synthetic failure")).when(repository).insertDraft(any(),any(),any(),any());
        assertThatThrownBy(()->target.create(request)).isInstanceOf(DataIntegrityViolationException.class);
        verify(connection).rollback();verify(connection,never()).commit();verifyNoInteractions(reads);
    }
}

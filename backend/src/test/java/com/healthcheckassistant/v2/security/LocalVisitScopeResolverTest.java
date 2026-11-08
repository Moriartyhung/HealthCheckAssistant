package com.healthcheckassistant.v2.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class LocalVisitScopeResolverTest {
    static final String SUBJECT="synthetic-reader";
    static final Clock CLOCK=Clock.fixed(Instant.parse("2026-11-08T00:00:00Z"),ZoneOffset.UTC);
    @TempDir Path directory;
    Path file;
    InMemoryUserDetailsManager users;
    LocalVisitScopeResolver resolver;
    Authentication authentication;
    @BeforeEach void setup() throws Exception {
        file=directory.resolve("grants.json");
        var user=User.withUsername(SUBJECT).password("unused-test-placeholder").roles("V2_READ","V2_VISIT_READ").build();
        users=new InMemoryUserDetailsManager(user);
        authentication=UsernamePasswordAuthenticationToken.authenticated(user,null,user.getAuthorities());
        resolver=new LocalVisitScopeResolver(file,SUBJECT,users,CLOCK);
        write(valid());
    }
    String valid() {
        return """
            {"schemaVersion":1,"subject":"synthetic-reader","expiresAt":"2026-11-08T01:00:00Z",
             "grants":[{"sessionId":"1","patientId":"SYNTHETIC-A"},{"sessionId":"2","patientId":"SYNTHETIC-B"}]}
            """;
    }
    void write(String text) throws Exception { Files.writeString(file,text); }
    ObjectNode root() throws Exception { return (ObjectNode)new ObjectMapper().readTree(valid()); }
    @Test void immutablePairsDoNotFormCrossProduct() {
        var scope=resolver.resolve(authentication).orElseThrow();
        assertThat(scope.allows("1","SYNTHETIC-A")).isTrue();
        assertThat(scope.allows("2","SYNTHETIC-B")).isTrue();
        assertThat(scope.allows("1","SYNTHETIC-B")).isFalse();
        assertThat(scope.allows("2","SYNTHETIC-A")).isFalse();
        assertThatThrownBy(()->scope.patients("1").add("SYNTHETIC-B")).isInstanceOf(UnsupportedOperationException.class);
        assertThat(resolver.toString()).doesNotContain(SUBJECT,file.toString(),"SYNTHETIC-A");
    }
    @Test void noCachedSuccessAfterFileDeletionOrCorruption() throws Exception {
        assertThat(resolver.resolve(authentication)).isPresent();
        Files.delete(file); assertThat(resolver.resolve(authentication)).isEmpty();
        write(valid());assertThat(resolver.resolve(authentication)).isPresent();
        write("{");assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @Test void replacingGrantWithDifferentPairsTakesEffectImmediately() throws Exception {
        write(valid().replace("SYNTHETIC-A","SYNTHETIC-C"));
        var scope=resolver.resolve(authentication).orElseThrow();
        assertThat(scope.allows("1","SYNTHETIC-A")).isFalse();
        assertThat(scope.allows("1","SYNTHETIC-C")).isTrue();
    }
    @Test void nullBareUnauthenticatedAnonymousAndUnboundPrincipalsCannotResolve() {
        assertThat(resolver.resolve(null)).isEmpty();
        assertThat(resolver.resolve(()->SUBJECT)).isEmpty();
        assertThat(resolver.resolve(UsernamePasswordAuthenticationToken.unauthenticated(SUBJECT,"unused"))).isEmpty();
        assertThat(resolver.resolve(new AnonymousAuthenticationToken("unused",SUBJECT,authentication.getAuthorities()))).isEmpty();
        var other=User.withUsername("other").password("unused").roles("V2_READ","V2_VISIT_READ").build();
        assertThat(resolver.resolve(UsernamePasswordAuthenticationToken.authenticated(other,null,other.getAuthorities()))).isEmpty();
    }
    @Test void removedAccountCannotReuseOldAuthentication() {
        users.deleteUser(SUBJECT);assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @Test void disabledAccountCannotReuseOldAuthentication() {
        users.updateUser(User.withUserDetails(users.loadUserByUsername(SUBJECT)).disabled(true).build());
        assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @Test void revokedRoleCannotReuseOldAuthentication() {
        users.updateUser(User.withUserDetails(users.loadUserByUsername(SUBJECT)).roles("V2_READ").build());
        assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"2026-11-07T23:59:59Z","2026-11-08T00:00:00Z","invalid"})
    void expiredBoundaryAndInvalidExpiryDeny(String expiry) throws Exception {
        write(valid().replace("2026-11-08T01:00:00Z",expiry));assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @Test void expiryIsRecheckedWithClockAndNoCachedGrant() {
        var later=new LocalVisitScopeResolver(file,SUBJECT,users,Clock.offset(CLOCK,Duration.ofHours(1)));
        assertThat(resolver.resolve(authentication)).isPresent();assertThat(later.resolve(authentication)).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={
        "\"subject\":\"other\"","\"schemaVersion\":\"1\"","\"schemaVersion\":2",
        "\"expiresAt\":null","\"grants\":[]","\"grants\":null","\"grants\":{}"})
    void wrongTypesSubjectAndSchemaDeny(String replacement) throws Exception {
        var root=root();var patch=(ObjectNode)new ObjectMapper().readTree("{"+replacement+"}");
        patch.fields().forEachRemaining(e->root.set(e.getKey(),e.getValue()));
        write(root.toString());assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @Test void unknownMissingDuplicateAndTrailingJsonDeny() throws Exception {
        write(valid().replace("\"schemaVersion\":1","\"schemaVersion\":1,\"scope\":\"all\""));
        assertThat(resolver.resolve(authentication)).isEmpty();
        write(valid().replace("\"schemaVersion\":1,",""));assertThat(resolver.resolve(authentication)).isEmpty();
        write(valid().replace("\"schemaVersion\":1","\"schemaVersion\":1,\"schemaVersion\":1"));
        assertThat(resolver.resolve(authentication)).isEmpty();
        write(valid()+"{}");assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"*","REAL-PATIENT","SYNTHETIC-","SYNTHETIC-ABCDEFGHIJK","SYNTHETIC-A "})
    void localAdapterCannotGrantRealWildcardOrInvalidPatientIdentifiers(String patient) throws Exception {
        write(valid().replace("SYNTHETIC-A",patient));assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={"0","01","-1","all","10000000000000000000"})
    void invalidSessionGrantDeny(String session) throws Exception {
        write(valid().replace("\"sessionId\":\"1\"","\"sessionId\":\""+session+"\""));
        assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @Test void duplicatePairsAndAdditionalGrantFieldsDeny() throws Exception {
        write(valid().replace("\"sessionId\":\"2\",\"patientId\":\"SYNTHETIC-B\"",
            "\"sessionId\":\"1\",\"patientId\":\"SYNTHETIC-A\""));
        assertThat(resolver.resolve(authentication)).isEmpty();
        write(valid().replace("\"patientId\":\"SYNTHETIC-A\"","\"patientId\":\"SYNTHETIC-A\",\"role\":\"ADMIN\""));
        assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @Test void oversizeFileAndOversizeGrantSetDenyRatherThanTruncate() throws Exception {
        write(" ".repeat(LocalVisitScopeResolver.MAX_BYTES+1));assertThat(resolver.resolve(authentication)).isEmpty();
        var root=root();var array=root.putArray("grants");
        for(int i=1;i<=257;i++) array.addObject().put("sessionId",String.valueOf(i)).put("patientId","SYNTHETIC-A");
        write(root.toString());assertThat(resolver.resolve(authentication)).isEmpty();
    }
    @Test void directoryInsteadOfGrantFileDeny() throws Exception {
        var directoryResolver=new LocalVisitScopeResolver(directory,SUBJECT,users,CLOCK);
        assertThat(directoryResolver.resolve(authentication)).isEmpty();
    }
    @Test void exactPairLimitIsAcceptedWithoutTruncation() throws Exception {
        var root=root();var array=root.putArray("grants");
        for(int i=1;i<=256;i++) array.addObject().put("sessionId",String.valueOf(i)).put("patientId","SYNTHETIC-A");
        write(root.toString());
        var scope=resolver.resolve(authentication).orElseThrow();
        assertThat(scope.patientsBySession()).hasSize(256);
        assertThat(scope.allows("256","SYNTHETIC-A")).isTrue();
    }
}

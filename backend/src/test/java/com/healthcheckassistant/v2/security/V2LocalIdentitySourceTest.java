package com.healthcheckassistant.v2.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import java.util.UUID;
import java.util.Map;
import java.util.HashMap;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.env.StandardEnvironment;
import static org.assertj.core.api.Assertions.*;

class V2LocalIdentitySourceTest {
    String secret = UUID.randomUUID().toString() + UUID.randomUUID();
    private MockEnvironment configured() {
        var env = new MockEnvironment().withProperty("V2_TEST_AUTH_ENABLED","true")
                .withProperty("V2_TEST_USERNAME","test-maintainer").withProperty("V2_TEST_PASSWORD",secret)
                .withProperty("V2_TEST_PERMISSIONS","V2_READ,V2_PREVIEW").withProperty("server.address","127.0.0.1");
        var variables = new HashMap<String,Object>();
        variables.put("V2_TEST_AUTH_ENABLED","true"); variables.put("V2_TEST_USERNAME","test-maintainer");
        variables.put("V2_TEST_PASSWORD",secret); variables.put("V2_TEST_PERMISSIONS","V2_READ,V2_PREVIEW");
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,variables));
        env.setActiveProfiles("v2-local-dev"); return env;
    }
    @SuppressWarnings("unchecked") private void variable(MockEnvironment env,String key,String value) {
        ((Map<String,Object>) env.getPropertySources().get(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME).getSource()).put(key,value);
    }
    @Test void noProfileOrEnableFlagCannotCreateAnyIdentity() {
        var env = configured(); env.setActiveProfiles("production");
        assertThat(V2LocalIdentitySource.load(env,Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()).enabled()).isFalse();
        env.setActiveProfiles("v2-local-dev"); variable(env,"V2_TEST_AUTH_ENABLED","false");
        assertThat(V2LocalIdentitySource.load(env,Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()).enabled()).isFalse();
    }
    @Test void applicationPropertyCannotReplaceMissingEnvironmentEnableFlag() {
        var env = configured(); variable(env,"V2_TEST_AUTH_ENABLED",null);
        assertThat(env.getProperty("V2_TEST_AUTH_ENABLED")).isEqualTo("true");
        assertThat(V2LocalIdentitySource.load(env,Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()).enabled()).isFalse();
    }
    @ParameterizedTest @ValueSource(strings={"V2_TEST_USERNAME","V2_TEST_PASSWORD","V2_TEST_PERMISSIONS"})
    void missingIdentitySettingsFailClosedWithoutSecretInError(String key) {
        var env = configured(); variable(env,key,"");
        assertThatThrownBy(() -> V2LocalIdentitySource.load(env,Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining(secret);
    }
    @ParameterizedTest @ValueSource(strings={"0.0.0.0","::","localhost","192.0.2.1"})
    void nonLiteralLoopbackBindIsRefused(String address) {
        var env = configured().withProperty("server.address",address);
        assertThatThrownBy(() -> V2LocalIdentitySource.load(env,Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()))
                .isInstanceOf(IllegalStateException.class);
    }
    @Test void unknownPermissionsAndForwardedIdentityStrategyAreRefused() {
        var invalid = configured(); variable(invalid,"V2_TEST_PERMISSIONS","ADMIN");
        assertThatThrownBy(() -> V2LocalIdentitySource.load(invalid,Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()))
                .isInstanceOf(IllegalStateException.class);
        final var forwarded = configured().withProperty("server.forward-headers-strategy","framework");
        assertThatThrownBy(() -> V2LocalIdentitySource.load(forwarded,Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()))
                .isInstanceOf(IllegalStateException.class);
    }
    @Test void passwordIsEncodedAndPermissionsRemainExplicit() {
        var encoder = Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
        var identity = V2LocalIdentitySource.load(configured(),encoder);
        assertThat(identity.enabled()).isTrue();
        assertThat(encoder.matches(secret,identity.user().getPassword())).isTrue();
        assertThat(identity.user().getPassword()).isNotEqualTo(secret);
        assertThat(identity.user().getAuthorities()).extracting(Object::toString).containsExactlyInAnyOrder("ROLE_V2_READ","ROLE_V2_PREVIEW");
        assertThat(identity.toString()).doesNotContain(secret,identity.user().getPassword());
    }
    @Test void visitReadRoleIsAcceptedOnlyWhenExplicitlyRequestedAndDoesNotSupplyScope() {
        var env=configured();variable(env,"V2_TEST_PERMISSIONS","V2_READ,V2_VISIT_READ");
        var identity=V2LocalIdentitySource.load(env,Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8());
        assertThat(identity.user().getAuthorities()).extracting(Object::toString).containsExactlyInAnyOrder("ROLE_V2_READ","ROLE_V2_VISIT_READ");
        assertThat(new com.healthcheckassistant.v2.visit.DenyAllVisitScopeResolver().resolve(()->identity.user().getUsername())).isEmpty();
    }
    @Test void sessionManageIsOnlyGrantedWhenExplicitlyRequested() {
        var encoder=Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();var env=configured();
        variable(env,"V2_TEST_PERMISSIONS","V2_READ,V2_PREVIEW,V2_SESSION_MANAGE");
        assertThat(V2LocalIdentitySource.load(env,encoder).user().getAuthorities()).extracting(Object::toString)
                .contains("ROLE_V2_SESSION_MANAGE");
        variable(env,"V2_TEST_PERMISSIONS","V2_READ,V2_PREVIEW");
        assertThat(V2LocalIdentitySource.load(env,encoder).user().getAuthorities()).extracting(Object::toString)
                .doesNotContain("ROLE_V2_SESSION_MANAGE");
    }
    @Test void fileOrCommandLinePropertyCannotReplaceMissingEnvironmentPassword() {
        var env = configured();
        var variables = new HashMap<String,Object>();
        variables.put("V2_TEST_AUTH_ENABLED","true"); variables.put("V2_TEST_USERNAME","test-maintainer");
        variables.put("V2_TEST_PERMISSIONS","V2_READ,V2_PREVIEW");
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,variables));
        assertThatThrownBy(() -> V2LocalIdentitySource.load(env,Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8()))
                .isInstanceOf(IllegalStateException.class);
    }
}

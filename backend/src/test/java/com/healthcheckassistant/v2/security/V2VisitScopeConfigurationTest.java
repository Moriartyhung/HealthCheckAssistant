package com.healthcheckassistant.v2.security;

import com.healthcheckassistant.v2.visit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.core.env.*;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import java.nio.file.Path;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class V2VisitScopeConfigurationTest {
    Map<String,Object> variables;
    MockEnvironment env;
    V2LocalIdentitySource.Identity identity;
    InMemoryUserDetailsManager users;
    V2VisitScopeConfiguration configuration=new V2VisitScopeConfiguration();
    @BeforeEach void setup() {
        env=new MockEnvironment().withProperty("server.address","127.0.0.1");
        env.setActiveProfiles("v2-local-dev");
        variables=new HashMap<>();variables.put("V2_LOCAL_VISIT_SCOPE_ENABLED","true");
        variables.put("V2_LOCAL_VISIT_SCOPE_FILE",Path.of(System.getProperty("java.io.tmpdir"),"synthetic-grants.json").toAbsolutePath().toString());
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,variables));
        var user=User.withUsername("synthetic-reader").password("unused").roles("V2_READ","V2_VISIT_READ").build();
        identity=new V2LocalIdentitySource.Identity(true,user);users=new InMemoryUserDetailsManager(user);
    }
    VisitScopeResolver resolve() { return configuration.visitScopeResolver(env,identity,users); }
    @Test void onlyExplicitLocalModeInstallsSyntheticAdapter() {
        assertThat(resolve()).isInstanceOf(LocalVisitScopeResolver.class);
    }
    @Test void productionNoProfileAndMixedProfilesAlwaysDenyEvenWithOptIn() {
        env.setActiveProfiles("production"); assertThat(resolve()).isInstanceOf(DenyAllVisitScopeResolver.class);
        env.setActiveProfiles(); assertThat(resolve()).isInstanceOf(DenyAllVisitScopeResolver.class);
        env.setActiveProfiles("production","v2-local-dev");assertThat(resolve()).isInstanceOf(DenyAllVisitScopeResolver.class);
        env.setActiveProfiles("v2-local-dev","production");assertThat(resolve()).isInstanceOf(DenyAllVisitScopeResolver.class);
    }
    @Test void defaultAndDisabledModeDoNotReadAnyGrantFile() {
        variables.remove("V2_LOCAL_VISIT_SCOPE_ENABLED");assertThat(resolve()).isInstanceOf(DenyAllVisitScopeResolver.class);
        variables.put("V2_LOCAL_VISIT_SCOPE_ENABLED","false");assertThat(resolve()).isInstanceOf(DenyAllVisitScopeResolver.class);
    }
    @Test void applicationPropertiesCannotEnableOrSupplyFile() {
        variables.remove("V2_LOCAL_VISIT_SCOPE_ENABLED");
        env.withProperty("V2_LOCAL_VISIT_SCOPE_ENABLED","true");
        assertThat(resolve()).isInstanceOf(DenyAllVisitScopeResolver.class);
        variables.put("V2_LOCAL_VISIT_SCOPE_ENABLED","true");variables.remove("V2_LOCAL_VISIT_SCOPE_FILE");
        env.withProperty("V2_LOCAL_VISIT_SCOPE_FILE","untrusted.json");
        assertThatThrownBy(this::resolve).isInstanceOf(IllegalStateException.class).hasMessageNotContaining("untrusted.json");
    }
    @Test void localIdentityMustAlreadyBeEnabled() {
        identity=new V2LocalIdentitySource.Identity(false,null);
        assertThatThrownBy(this::resolve).isInstanceOf(IllegalStateException.class);
    }
    @ParameterizedTest @ValueSource(strings={"0.0.0.0","localhost","192.0.2.1","::"})
    void nonLiteralLoopbackIsRejected(String address) {
        env.withProperty("server.address",address);
        assertThatThrownBy(this::resolve).isInstanceOf(IllegalStateException.class);
    }
    @Test void forwardingAndMalformedFlagAreRejected() {
        env.withProperty("server.forward-headers-strategy","framework");
        assertThatThrownBy(this::resolve).isInstanceOf(IllegalStateException.class);
        env.withProperty("server.forward-headers-strategy","none");variables.put("V2_LOCAL_VISIT_SCOPE_ENABLED","TRUE");
        assertThatThrownBy(this::resolve).isInstanceOf(IllegalStateException.class);
    }
    @ParameterizedTest @ValueSource(strings={"","relative-grants.json","   "})
    void missingOrRelativePathFailsWithoutDisclosingConfiguration(String path) {
        variables.put("V2_LOCAL_VISIT_SCOPE_FILE",path);
        assertThatThrownBy(this::resolve).isInstanceOf(IllegalStateException.class)
            .hasMessage("Local synthetic visit scope requires explicit OS opt-in, local identity, loopback and an absolute grant-file path");
    }
}

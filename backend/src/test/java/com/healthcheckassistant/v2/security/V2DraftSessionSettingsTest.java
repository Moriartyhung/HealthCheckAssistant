package com.healthcheckassistant.v2.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import java.util.HashMap;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class V2DraftSessionSettingsTest {
    Map<String,Object> vars=new HashMap<>();
    MockEnvironment environment() {
        var env=new MockEnvironment().withProperty("server.address","127.0.0.1").withProperty("server.forward-headers-strategy","none");
        env.setActiveProfiles("v2-local-dev");
        env.getPropertySources().addFirst(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,vars));
        return env;
    }
    V2LocalIdentitySource.Identity identity=new V2LocalIdentitySource.Identity(true,null);
    @Test void missingFlagIsClosedAndPropertyCannotEnableWrites() {
        var env=environment().withProperty("V2_DRAFT_SESSION_WRITE_ENABLED","true");
        assertThat(V2DraftSessionSettings.load(env,identity).enabled()).isFalse();
    }
    @Test void explicitFlagAndOriginAreRequired() {
        vars.put("V2_DRAFT_SESSION_WRITE_ENABLED","true");
        assertThatThrownBy(()->V2DraftSessionSettings.load(environment(),identity)).isInstanceOf(IllegalStateException.class);
        vars.put("V2_DRAFT_SESSION_ALLOWED_ORIGINS","http://127.0.0.1:5173");
        assertThat(V2DraftSessionSettings.load(environment(),identity).allowedOrigins()).containsExactly("http://127.0.0.1:5173");
    }
    @ParameterizedTest @ValueSource(strings={"TRUE","1","","yes"})
    void ambiguousFlagsAreRefused(String flag) {
        vars.put("V2_DRAFT_SESSION_WRITE_ENABLED",flag);
        assertThatThrownBy(()->V2DraftSessionSettings.load(environment(),identity)).isInstanceOf(IllegalStateException.class);
    }
    @ParameterizedTest @ValueSource(strings={"*","null","http://localhost:9999","http://evil.localhost:5173","http://127.0.0.1:5173/",
            "http://127.0.0.1:5173,http://127.0.0.1:5173","http://user:secret@127.0.0.1:5173"})
    void invalidOrUnconfirmedOriginsFailClosedWithoutEcho(String origin) {
        vars.put("V2_DRAFT_SESSION_WRITE_ENABLED","true");vars.put("V2_DRAFT_SESSION_ALLOWED_ORIGINS",origin);
        assertThatThrownBy(()->V2DraftSessionSettings.load(environment(),identity)).isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(origin);
    }
    @Test void nonLocalProfileOrDisabledIdentityCannotEnableWrite() {
        vars.put("V2_DRAFT_SESSION_WRITE_ENABLED","true");vars.put("V2_DRAFT_SESSION_ALLOWED_ORIGINS","http://localhost:8080");
        var env=environment();env.setActiveProfiles("production");
        assertThatThrownBy(()->V2DraftSessionSettings.load(env,identity)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->V2DraftSessionSettings.load(environment(),new V2LocalIdentitySource.Identity(false,null))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->V2DraftSessionSettings.load(environment().withProperty("server.address","0.0.0.0"),identity)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->V2DraftSessionSettings.load(environment().withProperty("server.forward-headers-strategy","framework"),identity)).isInstanceOf(IllegalStateException.class);
    }
}

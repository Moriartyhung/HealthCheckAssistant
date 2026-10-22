package com.healthcheckassistant.v2.security;

import org.springframework.test.context.DynamicPropertyRegistry;
import java.security.SecureRandom;
import java.util.Base64;

/** Ephemeral fixture secrets, generated in memory and never copied into production settings or reports. */
public final class V2TestIdentity {
    public static final String USERNAME="local-readonly-test";
    public static final String PASSWORD;
    static {
        byte[] bytes=new byte[32]; new SecureRandom().nextBytes(bytes);
        PASSWORD=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private V2TestIdentity() {}
    public static void register(DynamicPropertyRegistry registry) {
        registry.add("server.address",()->"127.0.0.1");
    }
}

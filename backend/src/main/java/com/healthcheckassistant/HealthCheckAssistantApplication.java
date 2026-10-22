package com.healthcheckassistant;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import com.healthcheckassistant.v2.security.V2ReadonlyVerificationSecurityConfiguration;

@SpringBootApplication
@Import(V2ReadonlyVerificationSecurityConfiguration.class)
public class HealthCheckAssistantApplication {
    public static void main(String[] args) {
        SpringApplication.run(HealthCheckAssistantApplication.class, args);
    }
}

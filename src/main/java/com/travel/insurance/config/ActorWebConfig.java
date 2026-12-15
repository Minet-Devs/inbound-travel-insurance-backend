package com.travel.insurance.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.insurance.common.actor.ActorAuditInterceptor;
import com.travel.insurance.common.actor.ActorAuditRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class ActorWebConfig implements WebMvcConfigurer {

    // optional so web-layer test slices (no JPA) still start; the interceptor is then simply not registered
    private final ObjectProvider<ActorAuditRepository> actorAuditRepository;
    private final ObjectMapper objectMapper;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        ActorAuditRepository repository = actorAuditRepository.getIfAvailable();
        if (repository != null) {
            registry.addInterceptor(new ActorAuditInterceptor(repository, objectMapper)).addPathPatterns("/api/**");
        }
    }
}

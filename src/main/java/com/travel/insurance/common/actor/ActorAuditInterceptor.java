package com.travel.insurance.common.actor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.WebUtils;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.Set;

/**
 * Picks up the {@code actor} part of multipart writes and records every successful write that carried an actor
 * in {@code actor_audit}. Recording never fails the request. Registered by {@code ActorWebConfig} (not a component, so
 * web-layer test slices do not need the repository).
 */
@Slf4j
@RequiredArgsConstructor
public class ActorAuditInterceptor implements HandlerInterceptor {

    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH");
    private static final String PART = "actor";

    private final ActorAuditRepository actorAuditRepository;
    private final ObjectMapper objectMapper;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (WRITE_METHODS.contains(request.getMethod()) && request.getAttribute(Actor.REQUEST_ATTRIBUTE) == null) {
            readMultipartActor(request);
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        if (!(request.getAttribute(Actor.REQUEST_ATTRIBUTE) instanceof Actor actor)
                || response.getStatus() >= 400 || ex != null) {
            return;
        }
        try {
            ActorAudit audit = new ActorAudit();
            audit.setMethod(request.getMethod());
            audit.setPath(truncate(request.getRequestURI(), 500));
            Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            audit.setPathPattern(pattern != null ? truncate(pattern.toString(), 500) : null);
            audit.setStatus(response.getStatus());
            audit.setActorUsername(truncate(actor.username(), 255));
            audit.setActorProviderUserId(truncate(actor.providerUserId(), 255));
            audit.setActorInboundUserId(truncate(actor.inboundUserId(), 255));
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            audit.setTokenUser(authentication != null ? truncate(authentication.getName(), 255) : null);
            audit.setCreatedAt(Instant.now());
            actorAuditRepository.save(audit);
        } catch (RuntimeException e) {
            log.warn("Could not record the actor of {} {}: {}", request.getMethod(), request.getRequestURI(),
                    e.getMessage());
        }
    }

    private void readMultipartActor(HttpServletRequest request) {
        MultipartHttpServletRequest multipart = WebUtils.getNativeRequest(request, MultipartHttpServletRequest.class);
        if (multipart == null) {
            return;
        }
        try {
            String json = multipart.getParameter(PART);
            if (json == null) {
                MultipartFile file = multipart.getFile(PART);
                json = file != null ? new String(file.getBytes(), java.nio.charset.StandardCharsets.UTF_8) : null;
            }
            if (json != null) {
                ActorParser.fromNode(objectMapper.readTree(json))
                        .ifPresent(actor -> request.setAttribute(Actor.REQUEST_ATTRIBUTE, actor));
            }
        } catch (IOException | RuntimeException e) {
            log.debug("Could not read an actor from the multipart request: {}", e.getMessage());
        }
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}

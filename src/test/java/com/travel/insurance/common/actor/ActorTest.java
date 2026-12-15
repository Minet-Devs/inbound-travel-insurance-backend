package com.travel.insurance.common.actor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.insurance.common.domain.MinetCaptureType;
import com.travel.insurance.common.domain.SubmissionChannel;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ActorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ActorCaptureFilter filter = new ActorCaptureFilter(objectMapper);
    private final ActorAuditRepository repository = mock(ActorAuditRepository.class);
    private final ActorAuditInterceptor interceptor = new ActorAuditInterceptor(repository, objectMapper);

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private MockHttpServletRequest json(String method, String body) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/api/v1/claims");
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    /** Runs the filter and returns what the controller would read from the body. */
    private String run(MockHttpServletRequest request) throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) ->
                seen.set(new String(((HttpServletRequest) req).getInputStream().readAllBytes(), StandardCharsets.UTF_8)));
        return seen.get();
    }

    @Test
    void jsonActorIsCapturedAndTheBodyStaysReadable() throws Exception {
        String body = "{\"amount\":5,\"actor\":{\"username\":\"jdoe\",\"providerUserId\":\"p1\",\"inboundUserId\":\"i1\"}}";
        MockHttpServletRequest request = json("POST", body);

        assertThat(run(request)).isEqualTo(body);
        assertThat(request.getAttribute(Actor.REQUEST_ATTRIBUTE)).isEqualTo(new Actor("jdoe", "p1", "i1"));
    }

    @Test
    void anActorWithEmptyFieldsIsStillAnActor() throws Exception {
        MockHttpServletRequest request = json("PUT", "{\"actor\":{\"username\":\"\"}}");
        run(request);

        assertThat(request.getAttribute(Actor.REQUEST_ATTRIBUTE)).isEqualTo(new Actor("", "", ""));
    }

    @Test
    void noActorMissingNullOrNotAnObjectMeansNoActor() throws Exception {
        for (String body : new String[]{"{\"a\":1}", "{\"actor\":null}", "{\"actor\":\"x\"}", "", "not json", "[1]"}) {
            MockHttpServletRequest request = json("POST", body);
            run(request);
            assertThat(request.getAttribute(Actor.REQUEST_ATTRIBUTE)).as(body).isNull();
        }
    }

    @Test
    void getRequestsAreLeftAlone() throws Exception {
        MockHttpServletRequest request = json("GET", "{\"actor\":{}}");
        run(request);

        assertThat(request.getAttribute(Actor.REQUEST_ATTRIBUTE)).isNull();
    }

    @Test
    void successfulWriteWithAnActorIsAudited() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/claims/abc");
        request.setAttribute(Actor.REQUEST_ATTRIBUTE, new Actor("jdoe", "p1", "i1"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(201);

        interceptor.afterCompletion(request, response, new Object(), null);

        org.mockito.ArgumentCaptor<ActorAudit> captor = org.mockito.ArgumentCaptor.forClass(ActorAudit.class);
        verify(repository).save(captor.capture());
        ActorAudit audit = captor.getValue();
        assertThat(audit.getMethod()).isEqualTo("POST");
        assertThat(audit.getPath()).isEqualTo("/api/v1/claims/abc");
        assertThat(audit.getStatus()).isEqualTo(201);
        assertThat(audit.getActorUsername()).isEqualTo("jdoe");
        assertThat(audit.getActorProviderUserId()).isEqualTo("p1");
        assertThat(audit.getActorInboundUserId()).isEqualTo("i1");
        assertThat(audit.getCreatedAt()).isNotNull();
    }

    @Test
    void failedWritesAndWritesWithoutAnActorAreNotAudited() {
        MockHttpServletRequest withActor = new MockHttpServletRequest("POST", "/api/v1/claims");
        withActor.setAttribute(Actor.REQUEST_ATTRIBUTE, new Actor("a", "b", "c"));
        MockHttpServletResponse failed = new MockHttpServletResponse();
        failed.setStatus(409);
        interceptor.afterCompletion(withActor, failed, new Object(), null);

        interceptor.afterCompletion(new MockHttpServletRequest("POST", "/api/v1/claims"),
                new MockHttpServletResponse(), new Object(), null);

        verify(repository, never()).save(any());
    }

    @Test
    void anAuditFailureNeverFailsTheRequest() {
        when(repository.save(any())).thenThrow(new IllegalStateException("db down"));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/claims");
        request.setAttribute(Actor.REQUEST_ATTRIBUTE, new Actor("a", "b", "c"));

        interceptor.afterCompletion(request, new MockHttpServletResponse(), new Object(), null);
    }

    private static MockMultipartHttpServletRequest multipart() {
        MockMultipartHttpServletRequest request = new MockMultipartHttpServletRequest();
        request.setMethod("POST");
        request.setRequestURI("/api/v1/x/documents");
        return request;
    }

    @Test
    void multipartActorPartIsRead() {
        MockMultipartHttpServletRequest request = multipart();
        request.addFile(new org.springframework.mock.web.MockMultipartFile("actor", "blob", "application/json",
                "{\"username\":\"jdoe\",\"providerUserId\":\"p\",\"inboundUserId\":\"i\"}".getBytes(StandardCharsets.UTF_8)));

        interceptor.preHandle(request, new MockHttpServletResponse(), new Object());

        assertThat(request.getAttribute(Actor.REQUEST_ATTRIBUTE)).isEqualTo(new Actor("jdoe", "p", "i"));
    }

    @Test
    void multipartActorSentAsAPlainFieldIsRead() {
        MockMultipartHttpServletRequest request = multipart();
        request.addParameter("actor", "{\"username\":\"jdoe\"}");

        interceptor.preHandle(request, new MockHttpServletResponse(), new Object());

        assertThat(request.getAttribute(Actor.REQUEST_ATTRIBUTE)).isEqualTo(new Actor("jdoe", "", ""));
    }

    @Test
    void captureTypeIsDirectOnlyWhenTheRequestCarriedAnActor() {
        ActorContext context = new ActorContext();
        assertThat(context.captureType()).isEqualTo(MinetCaptureType.PROXY);

        MockHttpServletRequest request = new MockHttpServletRequest();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertThat(context.captureType()).isEqualTo(MinetCaptureType.PROXY);

        request.setAttribute(Actor.REQUEST_ATTRIBUTE, new Actor("", "", ""));
        assertThat(context.captureType()).isEqualTo(MinetCaptureType.DC);
    }

    @Test
    void channelNamesFollowTheCaptureType() {
        assertThat(MinetCaptureType.channel(MinetCaptureType.DC)).isEqualTo("DIRECT");
        assertThat(MinetCaptureType.channel(MinetCaptureType.PROXY)).isEqualTo("PROXY");
        assertThat(MinetCaptureType.channel(null)).isEqualTo("PROXY");
        assertThat(SubmissionChannel.valueOf("DIRECT")).isNotNull();
    }
}

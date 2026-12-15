package com.travel.insurance.common.actor;

import com.travel.insurance.common.domain.MinetCaptureType;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.Optional;

/** The {@link Actor} sent with the current request, if any. Empty outside a web request. */
@Component
public class ActorContext {

    public Optional<Actor> current() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return Optional.empty();
        }
        Object actor = attributes.getAttribute(Actor.REQUEST_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return actor instanceof Actor value ? Optional.of(value) : Optional.empty();
    }

    /**
     * How a record created by this request was captured: DC (direct) when the provider portal sent an actor,
     * otherwise PROXY. Decided by the presence of the actor, not by its fields.
     */
    public MinetCaptureType captureType() {
        return current().isPresent() ? MinetCaptureType.DC : MinetCaptureType.PROXY;
    }
}

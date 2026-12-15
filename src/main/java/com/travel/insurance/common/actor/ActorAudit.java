package com.travel.insurance.common.actor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

/** One successful write that carried an {@code actor}: who the portal says did it, and which token it ran under. */
@Entity
@Table(name = "actor_audit")
@Getter
@Setter
public class ActorAudit {

    @Id
    @UuidGenerator
    private UUID id;

    @Column(nullable = false, length = 10)
    private String method;

    /** The URI as called, e.g. {@code /api/v1/claims/2f1c...}. */
    @Column(nullable = false, length = 500)
    private String path;

    /** The controller mapping, e.g. {@code /api/v1/claims/{id}}; null when none matched. */
    @Column(length = 500)
    private String pathPattern;

    @Column(nullable = false)
    private int status;

    @Column(length = 255)
    private String actorUsername;

    @Column(length = 255)
    private String actorProviderUserId;

    @Column(length = 255)
    private String actorInboundUserId;

    /** The authenticated principal of the token (the shared service account). */
    @Column(length = 255)
    private String tokenUser;

    @Column(nullable = false)
    private Instant createdAt;
}

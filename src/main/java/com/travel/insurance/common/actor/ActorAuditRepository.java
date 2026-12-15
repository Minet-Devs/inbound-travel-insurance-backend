package com.travel.insurance.common.actor;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ActorAuditRepository extends JpaRepository<ActorAudit, UUID> {
}

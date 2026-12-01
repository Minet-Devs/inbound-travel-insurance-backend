package com.travel.insurance.otp;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;
import java.util.UUID;

public interface OtpRepository extends JpaRepository<Otp, UUID> {

    /** Every OTP including used/superseded (soft-deleted) ones; native, so it bypasses {@code @SQLRestriction}. */
    @Query(value = "select * from otps order by created_date desc, id desc",
            countQuery = "select count(*) from otps",
            nativeQuery = true)
    Page<Otp> findAllIncludingDeleted(Pageable pageable);

    Optional<Otp> findFirstByEmailAndServiceProviderIdOrderByCreatedDateDesc(String email, UUID serviceProviderId);
}

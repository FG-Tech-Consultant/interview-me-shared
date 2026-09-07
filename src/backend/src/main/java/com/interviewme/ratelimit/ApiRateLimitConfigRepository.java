package com.interviewme.ratelimit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ApiRateLimitConfigRepository
        extends JpaRepository<ApiRateLimitConfig, Long> {

    Optional<ApiRateLimitConfig> findByTenantId(Long tenantId);
}

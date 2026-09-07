package com.interviewme.byok.repository;

import com.interviewme.byok.model.UserLlmConfig;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserLlmConfigRepository extends JpaRepository<UserLlmConfig, Long> {

    Optional<UserLlmConfig> findByUserId(Long userId);

    void deleteByUserId(Long userId);

    Page<UserLlmConfig> findByTenantId(Long tenantId, Pageable pageable);
}

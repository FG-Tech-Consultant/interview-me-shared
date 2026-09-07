package com.interviewme.repository;

import com.interviewme.model.OAuth2ApiClient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OAuth2ApiClientRepository extends JpaRepository<OAuth2ApiClient, Long> {
    Optional<OAuth2ApiClient> findByClientId(String clientId);
    List<OAuth2ApiClient> findByTenantIdOrderByCreatedAtDesc(Long tenantId);
    Optional<OAuth2ApiClient> findByIdAndTenantId(Long id, Long tenantId);
}

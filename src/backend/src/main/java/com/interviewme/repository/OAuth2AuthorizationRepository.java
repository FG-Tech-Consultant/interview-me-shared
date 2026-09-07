package com.interviewme.repository;

import com.interviewme.model.OAuth2Authorization;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface OAuth2AuthorizationRepository extends JpaRepository<OAuth2Authorization, Long> {
    Optional<OAuth2Authorization> findByAuthorizationCode(String authorizationCode);
}

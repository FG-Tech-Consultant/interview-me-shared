package com.interviewme.moderation.profanity.repository;

import com.interviewme.moderation.profanity.model.ProfanityWhitelist;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Set;

public interface ProfanityWhitelistRepository extends JpaRepository<ProfanityWhitelist, Long> {

    @Query("select lower(p.term) from ProfanityWhitelist p")
    Set<String> findAllTerms();
}

package com.interviewme.repository;

import com.interviewme.model.Certification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CertificationRepository extends JpaRepository<Certification, Long> {

    @Query("SELECT c FROM Certification c WHERE c.profileId = :profileId AND c.deletedAt IS NULL ORDER BY c.issueDate DESC")
    List<Certification> findByProfileIdAndDeletedAtIsNull(@Param("profileId") Long profileId);

    @Query("SELECT c FROM Certification c WHERE c.profileId = :profileId AND c.visibility = :visibility AND c.deletedAt IS NULL ORDER BY c.issueDate DESC")
    List<Certification> findByProfileIdAndVisibilityAndDeletedAtIsNull(
        @Param("profileId") Long profileId,
        @Param("visibility") String visibility
    );

    Optional<Certification> findByIdAndDeletedAtIsNull(Long id);

    Optional<Certification> findByIdAndProfileIdAndDeletedAtIsNull(Long id, Long profileId);
}

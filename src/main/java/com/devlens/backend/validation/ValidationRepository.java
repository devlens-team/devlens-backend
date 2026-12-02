package com.devlens.backend.validation;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ValidationRepository extends JpaRepository<Validation, UUID> {

    @Query("""
            select v from Validation v
            join fetch v.patch p join fetch p.finding join fetch p.analysis
            where v.id = :id
            """)
    Optional<Validation> findWithPatch(@Param("id") UUID id);

    @Query("""
            select v from Validation v
            join fetch v.patch p join fetch p.finding join fetch p.analysis
            where p.id = :patchId
            order by v.createdAt desc
            """)
    List<Validation> findByPatch(@Param("patchId") UUID patchId, Pageable pageable);

    @Query("""
            select v from Validation v
            join fetch v.patch p join fetch p.finding join fetch p.analysis
            order by v.createdAt desc
            """)
    List<Validation> findRecent(Pageable pageable);

    List<Validation> findByStatus(ValidationStatus status);
}

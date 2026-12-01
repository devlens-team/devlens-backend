package com.devlens.backend.review.repository;

import com.devlens.backend.review.entity.Finding;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface FindingRepository extends JpaRepository<Finding, UUID> {

    @Query("select f from Finding f join fetch f.analysis where f.id = :id")
    Optional<Finding> findWithAnalysis(@Param("id") UUID id);
}

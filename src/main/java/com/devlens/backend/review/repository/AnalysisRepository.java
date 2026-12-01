package com.devlens.backend.review.repository;

import com.devlens.backend.review.entity.Analysis;
import com.devlens.backend.review.entity.AnalysisStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AnalysisRepository extends JpaRepository<Analysis, UUID> {

    boolean existsByRepoAndPrNumberAndHeadShaAndReviewUrlIsNotNull(String repo, int prNumber, String headSha);

    List<Analysis> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<Analysis> findByStatus(AnalysisStatus status);

    /** Verilen analizlerin tamami icin tek sorgu; analiz basina sorgu atilmaz. */
    @Query("""
            select f.analysis.id as analysisId, f.severity as severity, f.category as category,
                   count(f) as total
            from Finding f
            where f.analysis.id in :analysisIds
            group by f.analysis.id, f.severity, f.category
            """)
    List<FindingCount> countFindings(@Param("analysisIds") Collection<UUID> analysisIds);
}

package com.devlens.backend.review.repository;

import com.devlens.backend.review.dto.AnalysisSummary;
import com.devlens.backend.review.entity.Analysis;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface AnalysisRepository extends JpaRepository<Analysis, UUID> {

    boolean existsByRepoAndPrNumberAndHeadShaAndReviewUrlIsNotNull(String repo, int prNumber, String headSha);

    @Query("""
            select new com.devlens.backend.review.dto.AnalysisSummary(
                a.id, a.repo, a.prNumber, a.headSha, a.status, size(a.findings), a.createdAt)
            from Analysis a
            order by a.createdAt desc
            """)
    List<AnalysisSummary> findSummaries(Pageable pageable);
}

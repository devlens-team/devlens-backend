package com.devlens.backend.patch;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SuggestedPatchRepository extends JpaRepository<SuggestedPatch, UUID> {

    Optional<SuggestedPatch> findFirstByFindingIdOrderByCreatedAtDesc(UUID findingId);

    boolean existsByFindingIdAndStatus(UUID findingId, PatchStatus status);

    List<SuggestedPatch> findByStatus(PatchStatus status);

    @Query("""
            select p from SuggestedPatch p
            join fetch p.finding join fetch p.analysis
            order by p.createdAt desc
            """)
    List<SuggestedPatch> findRecent(Pageable pageable);

    /** Verilen repolardaki analizlerin commit'leri, en yeni once; PR basina ilki o PR'in son commit'idir. */
    @Query("""
            select a.repo as repo, a.prNumber as prNumber, a.headSha as headSha
            from Analysis a
            where a.repo in :repos
            order by a.createdAt desc
            """)
    List<PullRequestHead> findHeads(@Param("repos") Collection<String> repos);

    interface PullRequestHead {
        String getRepo();

        int getPrNumber();

        String getHeadSha();
    }
}

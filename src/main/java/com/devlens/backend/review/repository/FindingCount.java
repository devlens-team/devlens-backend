package com.devlens.backend.review.repository;

import java.util.UUID;

/** Bir analizde ayni severity ve kategorideki bulgularin sayisi. */
public interface FindingCount {

    UUID getAnalysisId();

    String getSeverity();

    String getCategory();

    long getTotal();
}

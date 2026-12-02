-- Onerilen bir duzeltmenin sandbox'ta test edilmesi. Ayni duzeltme icin birden cok kayit olabilir; en yenisi gecerlidir.
CREATE TABLE validations (
    id               uuid         PRIMARY KEY,
    patch_id         uuid         NOT NULL REFERENCES patches (id) ON DELETE CASCADE,
    -- Kodun indirildigi commit (duzeltmenin source_sha'si).
    source_sha       varchar(64)  NOT NULL,
    status           varchar(20)  NOT NULL,
    -- requirements.txt bulundu ve kuruldu mu.
    deps_installed   boolean      NOT NULL DEFAULT false,
    -- Duzeltme uygulanmis kodda tum testler.
    after_exit       integer,
    tests_passed     integer,
    tests_failed     integer,
    after_log        text,
    -- Duzeltmeyle gelen yeni test, duzeltilmemis kodda (hatayi yakaliyorsa basarisiz olur).
    before_exit      integer,
    before_log       text,
    error_code       varchar(40),
    error_message    text,
    duration_ms      integer,
    created_at       timestamptz  NOT NULL,
    finished_at      timestamptz,
    CONSTRAINT chk_validations_status CHECK (status IN ('RUNNING', 'PASSED', 'FAILED', 'NO_TESTS', 'ERROR'))
);

CREATE INDEX idx_validations_patch_id ON validations (patch_id, created_at DESC);
CREATE INDEX idx_validations_created_at ON validations (created_at DESC);

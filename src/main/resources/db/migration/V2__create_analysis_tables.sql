-- Bir PR'in belirli bir head_sha'si icin yapilan analiz.
CREATE TABLE analyses (
    id              uuid         PRIMARY KEY,
    repo            varchar(255) NOT NULL,
    pr_number       integer      NOT NULL,
    head_sha        varchar(64)  NOT NULL,
    status          varchar(20)  NOT NULL,
    provider        varchar(20)  NOT NULL,
    prompt_version  varchar(100) NOT NULL,
    model           text,
    input_tokens    integer,
    output_tokens   integer,
    latency_ms      integer,
    error_code      varchar(40),
    error_message   text,
    created_at      timestamptz  NOT NULL,
    CONSTRAINT chk_analyses_status CHECK (status IN ('COMPLETED', 'FAILED'))
);

CREATE INDEX idx_analyses_created_at ON analyses (created_at DESC);

CREATE TABLE findings (
    id           uuid             PRIMARY KEY,
    analysis_id  uuid             NOT NULL REFERENCES analyses (id) ON DELETE CASCADE,
    external_id  varchar(64)      NOT NULL,
    file_path    varchar(1024)    NOT NULL,
    line_start   integer          NOT NULL,
    line_end     integer          NOT NULL,
    category     varchar(40)      NOT NULL,
    severity     varchar(20)      NOT NULL,
    title        varchar(200)     NOT NULL,
    explanation  text             NOT NULL,
    evidence     text             NOT NULL,
    confidence   double precision NOT NULL,
    CONSTRAINT chk_findings_lines CHECK (line_start >= 1 AND line_end >= line_start),
    CONSTRAINT uq_findings_external_id UNIQUE (analysis_id, external_id)
);

CREATE TABLE analysis_skipped_files (
    analysis_id  uuid          NOT NULL REFERENCES analyses (id) ON DELETE CASCADE,
    path         varchar(1024) NOT NULL,
    reason       varchar(40)   NOT NULL
);

CREATE INDEX idx_analysis_skipped_files_analysis_id ON analysis_skipped_files (analysis_id);

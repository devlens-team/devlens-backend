-- Bir bulgu icin AI'in onerdigi duzeltme. Ayni bulgu icin birden cok kayit olabilir; en yenisi gecerlidir.
CREATE TABLE patches (
    id             uuid         PRIMARY KEY,
    finding_id     uuid         NOT NULL REFERENCES findings (id) ON DELETE CASCADE,
    analysis_id    uuid         NOT NULL REFERENCES analyses (id) ON DELETE CASCADE,
    -- Dosyalarin okundugu commit; PR basi degistiyse yama eskimistir.
    source_sha     varchar(64)  NOT NULL,
    status         varchar(20)  NOT NULL,
    reason         text,
    explanation    text,
    -- AI sozlesmesindeki edits ve new_files, JSON olarak.
    edits          text,
    new_files      text,
    model          text,
    input_tokens   integer,
    output_tokens  integer,
    latency_ms     integer,
    error_code     varchar(40),
    error_message  text,
    created_at     timestamptz  NOT NULL,
    CONSTRAINT chk_patches_status CHECK (status IN ('RUNNING', 'READY', 'NO_PATCH', 'FAILED'))
);

CREATE INDEX idx_patches_finding_id ON patches (finding_id, created_at DESC);
CREATE INDEX idx_patches_created_at ON patches (created_at DESC);

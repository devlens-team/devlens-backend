-- Arayuzden degistirilen uygulama ayarlari (ornegin analizde kullanilacak model).
CREATE TABLE app_settings (
    key         varchar(100) PRIMARY KEY,
    value       text,
    updated_by  varchar(100),
    updated_at  timestamptz NOT NULL
);

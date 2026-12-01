-- Analiz basladigi anda kaydedilir; sonuc gelene kadar durumu RUNNING'dir.
ALTER TABLE analyses DROP CONSTRAINT chk_analyses_status;
ALTER TABLE analyses ADD CONSTRAINT chk_analyses_status CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED'));

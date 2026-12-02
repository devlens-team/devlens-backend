-- Onaylanan duzeltme PR'a GitHub onerisi (suggestion) olarak yazilir; kim, ne zaman ve nereye kaydedilir.
ALTER TABLE patches
    ADD COLUMN approved_by varchar(100),
    ADD COLUMN approved_at timestamptz,
    ADD COLUMN review_url  text;

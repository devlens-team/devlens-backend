-- PR'a yazilan incelemenin adresi. Bos ise yorum yazilmamistir.
ALTER TABLE analyses ADD COLUMN review_url text;

CREATE INDEX idx_analyses_pull_request ON analyses (repo, pr_number, head_sha);

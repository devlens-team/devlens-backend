-- PR'in analiz anindaki basligi, yazari ve dali. Eski ve elle baslatilan analizlerde bostur.
ALTER TABLE analyses
    ADD COLUMN pr_title    text,
    ADD COLUMN pr_author   text,
    ADD COLUMN head_branch text;

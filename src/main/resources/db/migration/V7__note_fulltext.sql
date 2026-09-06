-- Keyword search previously relied on leading-wildcard LIKE over title/content_plain
-- (LONGTEXT), which cannot use an index. The ngram FULLTEXT index supports CJK and
-- latin keyword matching via natural-language MATCH ... AGAINST.
ALTER TABLE `note`
    ADD FULLTEXT INDEX `ft_note_title_content` (`title`, `content_plain`) WITH PARSER `ngram`;

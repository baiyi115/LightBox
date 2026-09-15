ALTER TABLE `ai_config`
  ADD COLUMN `embedding_model` VARCHAR(64) NOT NULL DEFAULT 'text-embedding-3-small',
  ADD COLUMN `vector_search_enabled` TINYINT(1) NOT NULL DEFAULT 1;

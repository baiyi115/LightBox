ALTER TABLE `ai_config`
  ADD COLUMN `embedding_base_url` VARCHAR(255) DEFAULT NULL,
  ADD COLUMN `embedding_api_key` VARCHAR(255) DEFAULT NULL;

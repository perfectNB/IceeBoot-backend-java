ALTER TABLE t_agent_knowledge ADD COLUMN source_kind VARCHAR(16) NOT NULL DEFAULT 'HTTP';

CREATE TABLE IF NOT EXISTS t_agent_knowledge_document (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    knowledge_id BIGINT NOT NULL,
    name VARCHAR(160) NOT NULL,
    content LONGTEXT NOT NULL,
    character_count INT NOT NULL,
    chunk_count INT NOT NULL,
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_knowledge_document_name(knowledge_id,name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS t_agent_knowledge_chunk (
    document_id BIGINT NOT NULL,
    chunk_index INT NOT NULL,
    content TEXT NOT NULL,
    PRIMARY KEY(document_id,chunk_index),
    CONSTRAINT fk_knowledge_chunk_document FOREIGN KEY(document_id)
        REFERENCES t_agent_knowledge_document(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

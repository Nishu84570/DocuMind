CREATE TABLE IF NOT EXISTS document_indexes (
    id BIGSERIAL PRIMARY KEY,
    owner_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(64) NOT NULL,
    schema_version INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    file_size_bytes BIGINT NOT NULL DEFAULT 0,
    total_pages INTEGER NOT NULL DEFAULT 0,
    processed_pages INTEGER NOT NULL DEFAULT 0,
    pages_with_text INTEGER NOT NULL DEFAULT 0,
    pages_without_text INTEGER NOT NULL DEFAULT 0,
    extracted_characters BIGINT NOT NULL DEFAULT 0,
    indexed_characters BIGINT NOT NULL DEFAULT 0,
    total_chunks BIGINT NOT NULL DEFAULT 0,
    preparation_time_ms BIGINT NOT NULL DEFAULT 0,
    error_message TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    UNIQUE (owner_key, document_id, schema_version)
);

CREATE TABLE IF NOT EXISTS document_chunks (
    id BIGSERIAL PRIMARY KEY,
    index_id BIGINT NOT NULL REFERENCES
        document_indexes(id) ON DELETE CASCADE,
    chunk_id VARCHAR(128) NOT NULL,
    chunk_index BIGINT NOT NULL,
    page_number INTEGER NOT NULL,
    page_chunk_index INTEGER NOT NULL,
    start_offset INTEGER NOT NULL,
    end_offset INTEGER NOT NULL,
    content TEXT NOT NULL,
    character_count INTEGER NOT NULL,
    schema_version INTEGER NOT NULL,

    search_vector TSVECTOR GENERATED ALWAYS AS (
        to_tsvector('simple'::regconfig, content)
    ) STORED,

    UNIQUE (index_id, chunk_index),
    UNIQUE (index_id, chunk_id)
);

CREATE INDEX IF NOT EXISTS idx_dm_chunks_search
    ON document_chunks USING GIN (search_vector);

CREATE INDEX IF NOT EXISTS idx_dm_chunks_page
    ON document_chunks (
        index_id,
        schema_version,
        page_number,
        chunk_index
    );

-- ==========================================
-- ADAPTIVE LEARNING QUIZZES
-- ==========================================

CREATE TABLE IF NOT EXISTS learning_quizzes (
    quiz_id UUID PRIMARY KEY,
    owner_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(64) NOT NULL,
    topic_key VARCHAR(150) NOT NULL,
    topic VARCHAR(150) NOT NULL,

    difficulty INTEGER NOT NULL
        CHECK (difficulty BETWEEN 1 AND 3),

    questions_json TEXT NOT NULL,
    result_json TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    submitted_at TIMESTAMPTZ
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_learning_active_quiz
    ON learning_quizzes (
        owner_key,
        document_id,
        topic_key
    )
    WHERE submitted_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_learning_quiz_history
    ON learning_quizzes (
        owner_key,
        document_id,
        created_at DESC
    );

-- ==========================================
-- ADAPTIVE LEARNING PROGRESS
-- ==========================================

CREATE TABLE IF NOT EXISTS learning_topic_progress (
    owner_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(64) NOT NULL,
    topic_key VARCHAR(150) NOT NULL,
    topic VARCHAR(150) NOT NULL,

    mastery INTEGER NOT NULL DEFAULT 0
        CHECK (mastery BETWEEN 0 AND 100),

    difficulty INTEGER NOT NULL DEFAULT 1
        CHECK (difficulty BETWEEN 1 AND 3),

    quizzes_completed INTEGER NOT NULL DEFAULT 0,
    correct_answers BIGINT NOT NULL DEFAULT 0,
    total_answers BIGINT NOT NULL DEFAULT 0,

    last_practiced_at TIMESTAMPTZ,
    next_review_at TIMESTAMPTZ,

    PRIMARY KEY (
        owner_key,
        document_id,
        topic_key
    )
);

CREATE INDEX IF NOT EXISTS idx_learning_review
    ON learning_topic_progress (
        owner_key,
        next_review_at
    );

-- ==========================================
-- AI SUPPORT DOCUMENT MEMORY
-- ==========================================

CREATE TABLE IF NOT EXISTS support_document_names (
    owner_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(64) NOT NULL,
    file_name VARCHAR(255) NOT NULL,

    PRIMARY KEY (
        owner_key,
        document_id
    )
);

-- ==========================================
-- AI SUPPORT PERSISTENT CHAT HISTORY
-- ==========================================

CREATE TABLE IF NOT EXISTS support_chat_turns (
    id BIGSERIAL PRIMARY KEY,

    owner_key VARCHAR(64) NOT NULL,
    document_id VARCHAR(64),

    question VARCHAR(4000) NOT NULL,
    answer TEXT NOT NULL,
    sources_json TEXT NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_support_chat_owner
    ON support_chat_turns (
        owner_key,
        id DESC
    );

-- Permanent AI Support conversations.

CREATE TABLE IF NOT EXISTS support_conversations (
    id UUID PRIMARY KEY,
    owner_key VARCHAR(64) NOT NULL,
    title VARCHAR(160) NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_support_conversation_owner
    ON support_conversations (owner_key, updated_at DESC);

ALTER TABLE support_chat_turns
    ADD COLUMN IF NOT EXISTS conversation_id UUID
    REFERENCES support_conversations(id) ON DELETE CASCADE;

-- Preserve the existing conversation of every user.

INSERT INTO support_conversations (
    id,
    owner_key,
    title,
    created_at,
    updated_at
)
SELECT
    md5(owner_key || ':legacy-support')::uuid,
    owner_key,
    'Previous conversation',
    MIN(created_at),
    MAX(created_at)
FROM support_chat_turns
WHERE conversation_id IS NULL
GROUP BY owner_key
ON CONFLICT (id) DO NOTHING;

UPDATE support_chat_turns
SET conversation_id =
    md5(owner_key || ':legacy-support')::uuid
WHERE conversation_id IS NULL;

ALTER TABLE support_chat_turns
    ALTER COLUMN conversation_id SET NOT NULL;

CREATE INDEX IF NOT EXISTS idx_support_conversation_turns
    ON support_chat_turns (
        owner_key,
        conversation_id,
        id DESC
    );


CREATE TABLE IF NOT EXISTS auth_remember_sessions (
    token_hash VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_auth_remember_expiry
    ON auth_remember_sessions(expires_at);

package documind.service;

import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import org.springframework.security.authentication
        .AnonymousAuthenticationToken;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context
        .SecurityContextHolder;

import org.springframework.stereotype.Service;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import java.sql.Timestamp;

import java.time.Instant;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class DocumentIndexService {

    /* ==========================================
       CONFIGURATION
       ========================================== */

    private static final int SCHEMA_VERSION =
            DocumentChunkingService.CHUNK_SCHEMA_VERSION;

    private static final int BATCH_SIZE = 100;

    private static final int MAX_CONCURRENT_INDEXING = 2;

    private static final int TRANSACTION_TIMEOUT_SECONDS =
            1800;

    private final Semaphore indexingSlots =
            new Semaphore(
                    MAX_CONCURRENT_INDEXING,
                    true
            );

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final JdbcTemplate jdbcTemplate;

    private final TransactionTemplate transactionTemplate;

    private final StoredPdfAccessService
            storedPdfAccessService;

    private final DocumentChunkingService
            documentChunkingService;

    /* ==========================================
       CONSTRUCTOR
       ========================================== */

    public DocumentIndexService(

            JdbcTemplate jdbcTemplate,

            PlatformTransactionManager transactionManager,

            StoredPdfAccessService storedPdfAccessService,

            DocumentChunkingService documentChunkingService

    ) {

        this.jdbcTemplate = jdbcTemplate;

        this.storedPdfAccessService =
                storedPdfAccessService;

        this.documentChunkingService =
                documentChunkingService;

        this.transactionTemplate =
                new TransactionTemplate(
                        transactionManager
                );

        this.transactionTemplate.setPropagationBehavior(

                TransactionDefinition
                        .PROPAGATION_REQUIRES_NEW
        );

        this.transactionTemplate.setTimeout(

                TRANSACTION_TIMEOUT_SECONDS
        );
    }

    /* ==========================================
       INDEX STATUS
       ========================================== */

    public enum IndexStatus {

        PENDING,

        INDEXING,

        READY,

        FAILED,

        CANCELLED
    }

    /* ==========================================
       DOCUMENT INDEX METADATA
       ========================================== */

    public record DocumentIndex(

            long indexId,

            String documentId,

            int schemaVersion,

            IndexStatus status,

            long fileSizeBytes,

            int totalPages,

            int processedPages,

            int pagesWithText,

            int pagesWithoutText,

            long extractedCharacters,

            long indexedCharacters,

            long totalChunks,

            long preparationTimeMs,

            Instant createdAt,

            Instant updatedAt,

            Instant completedAt

    ) {}

    /* ==========================================
       PREPARATION RESULT
       ========================================== */

    public record IndexPreparationResult(

            DocumentIndex index,

            boolean cacheHit,

            long requestTimeMs,

            String message

    ) {}

    /* ==========================================
       PROGRESS MODEL
       ========================================== */

    public record IndexingProgress(

            String documentId,

            String stage,

            int processedPages,

            int totalPages,

            long generatedChunks,

            long persistedChunks,

            double progressPercentage,

            long elapsedTimeMs

    ) {}

    @FunctionalInterface
    public interface ProgressListener {

        void onProgress(
                IndexingProgress progress
        );
    }

    /* ==========================================
       SQL: FIND OWNER-SCOPED INDEX
       ========================================== */

    private static final String FIND_INDEX_SQL = """
            SELECT
                id,
                document_id,
                schema_version,
                status,
                file_size_bytes,
                total_pages,
                processed_pages,
                pages_with_text,
                pages_without_text,
                extracted_characters,
                indexed_characters,
                total_chunks,
                preparation_time_ms,
                created_at,
                updated_at,
                completed_at
            FROM document_indexes
            WHERE owner_key = ?
              AND document_id = ?
              AND schema_version = ?
            """;

    /* ==========================================
       SQL: CREATE OR RESET INDEX
       ========================================== */

    private static final String UPSERT_INDEX_SQL = """
            INSERT INTO document_indexes (
                owner_key,
                document_id,
                schema_version,
                status,
                file_size_bytes
            )
            VALUES (?, ?, ?, 'INDEXING', ?)

            ON CONFLICT (
                owner_key,
                document_id,
                schema_version
            )

            DO UPDATE SET
                status = 'INDEXING',
                file_size_bytes = EXCLUDED.file_size_bytes,
                total_pages = 0,
                processed_pages = 0,
                pages_with_text = 0,
                pages_without_text = 0,
                extracted_characters = 0,
                indexed_characters = 0,
                total_chunks = 0,
                preparation_time_ms = 0,
                error_message = NULL,
                completed_at = NULL,
                updated_at = NOW()

            RETURNING id
            """;

    /* ==========================================
       SQL: INSERT DOCUMENT CHUNK
       ========================================== */

    private static final String INSERT_CHUNK_SQL = """
            INSERT INTO document_chunks (
                index_id,
                chunk_id,
                chunk_index,
                page_number,
                page_chunk_index,
                start_offset,
                end_offset,
                content,
                character_count,
                schema_version
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    /* ==========================================
       SQL: PUBLISH COMPLETED INDEX
       ========================================== */

    private static final String COMPLETE_INDEX_SQL = """
            UPDATE document_indexes
            SET
                status = 'READY',
                total_pages = ?,
                processed_pages = ?,
                pages_with_text = ?,
                pages_without_text = ?,
                extracted_characters = ?,
                indexed_characters = ?,
                total_chunks = ?,
                preparation_time_ms = ?,
                error_message = NULL,
                completed_at = NOW(),
                updated_at = NOW()
            WHERE id = ?
              AND owner_key = ?
              AND document_id = ?
              AND schema_version = ?
              AND status = 'INDEXING'
            """;

    /* ==========================================
       ROW MAPPER
       ========================================== */

    private static final RowMapper<DocumentIndex>
            INDEX_ROW_MAPPER = (rs, rowNumber) -> {

        Timestamp completedAt =
                rs.getTimestamp("completed_at");

        return new DocumentIndex(

                rs.getLong("id"),

                rs.getString("document_id"),

                rs.getInt("schema_version"),

                IndexStatus.valueOf(
                        rs.getString("status")
                ),

                rs.getLong("file_size_bytes"),

                rs.getInt("total_pages"),

                rs.getInt("processed_pages"),

                rs.getInt("pages_with_text"),

                rs.getInt("pages_without_text"),

                rs.getLong("extracted_characters"),

                rs.getLong("indexed_characters"),

                rs.getLong("total_chunks"),

                rs.getLong("preparation_time_ms"),

                rs.getTimestamp("created_at")
                        .toInstant(),

                rs.getTimestamp("updated_at")
                        .toInstant(),

                completedAt == null
                        ? null
                        : completedAt.toInstant()
        );
    };

    /* ==========================================
       PUBLIC: PREPARE DOCUMENT INDEX
       ========================================== */

    public IndexPreparationResult prepare(

            String documentId,

            ProgressListener progressListener

    ) throws IOException {

        long startedAt = System.nanoTime();

        String ownerKey =
                currentOwnerKey();

        /*
         * Always validate the original document.
         *
         * A cached database index must not bypass
         * document ownership validation.
         */

        Path documentPath =
                storedPdfAccessService.resolveDocument(
                        documentId
                );

        long fileSize =
                Files.size(documentPath);

        checkInterrupted();

        /* ======================================
           FAST PATH: PERSISTENT CACHE LOOKUP
           ====================================== */

        DocumentIndex cachedIndex =
                findIndex(
                        ownerKey,
                        documentId
                );

        if (isReusable(cachedIndex, fileSize)) {

            log.info(
                    "Persistent document index cache hit."
            );

            return cacheHitResult(
                    cachedIndex,
                    startedAt
            );
        }

        /* ======================================
           LIMIT CONCURRENT INDEXING
           ====================================== */

        boolean acquired = false;

        try {

            acquired = indexingSlots.tryAcquire(

                    5,

                    TimeUnit.SECONDS
            );

            if (!acquired) {

                throw new ResponseStatusException(

                        HttpStatus.TOO_MANY_REQUESTS,

                        "Document preparation is busy. "
                                + "Please try again."
                );
            }

            checkInterrupted();

            /*
             * All chunk inserts and final publication
             * belong to one database transaction.
             *
             * Any exception rolls back the complete
             * indexing operation.
             */

            IndexPreparationResult result =
                    transactionTemplate.execute(

                            transactionStatus -> {

                                try {

                                    return prepareInTransaction(

                                            ownerKey,

                                            documentId,

                                            fileSize,

                                            progressListener,

                                            startedAt
                                    );

                                } catch (IOException exception) {

                                    throw new UncheckedIOException(
                                            exception
                                    );
                                }
                            }
                    );

            return Objects.requireNonNull(

                    result,

                    "Document indexing returned no result."
            );

        } catch (UncheckedIOException exception) {

            log.warn(

                    "Document indexing failed: {}",

                    exception.getCause()
                            .getClass()
                            .getSimpleName()
            );

            throw exception.getCause();

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IOException(

                    "Document preparation interrupted.",

                    exception
            );

        } finally {

            if (acquired) {

                indexingSlots.release();
            }
        }
    }

    /* ==========================================
       PUBLIC: GET EXISTING READY INDEX
       ========================================== */

    public DocumentIndex getReadyIndex(

            String documentId

    ) throws IOException {

        String ownerKey =
                currentOwnerKey();

        Path documentPath =
                storedPdfAccessService.resolveDocument(
                        documentId
                );

        long fileSize =
                Files.size(documentPath);

        DocumentIndex index =
                findIndex(
                        ownerKey,
                        documentId
                );

        if (!isReusable(index, fileSize)) {

            throw new ResponseStatusException(

                    HttpStatus.CONFLICT,

                    "Document is not prepared. "
                            + "Prepare the document first."
            );
        }

        return index;
    }

    /* ==========================================
       PUBLIC: CHECK PREPARATION STATUS
       ========================================== */

    public boolean isReady(

            String documentId

    ) throws IOException {

        String ownerKey =
                currentOwnerKey();

        Path documentPath =
                storedPdfAccessService.resolveDocument(
                        documentId
                );

        return isReusable(

                findIndex(
                        ownerKey,
                        documentId
                ),

                Files.size(documentPath)
        );
    }

    /* ==========================================
       MAIN TRANSACTIONAL INDEXING
       ========================================== */

    private IndexPreparationResult prepareInTransaction(

            String ownerKey,

            String documentId,

            long fileSize,

            ProgressListener progressListener,

            long startedAt

    ) throws IOException {

        checkInterrupted();

        /* ======================================
           STEP 1: DATABASE-LEVEL LOCK

           The lock is automatically released
           when the transaction ends.
           ====================================== */

        acquireDocumentLock(

                ownerKey,

                documentId
        );

        /* ======================================
           STEP 2: DOUBLE-CHECK CACHE

           Another request may have completed
           preparation before this transaction.
           ====================================== */

        DocumentIndex existing =
                findIndex(

                        ownerKey,

                        documentId
                );

        if (isReusable(existing, fileSize)) {

            return cacheHitResult(

                    existing,

                    startedAt
            );
        }

        /* ======================================
           STEP 3: CREATE INDEX METADATA
           ====================================== */

        Long indexId =
                jdbcTemplate.queryForObject(

                        UPSERT_INDEX_SQL,

                        Long.class,

                        ownerKey,

                        documentId,

                        SCHEMA_VERSION,

                        fileSize
                );

        if (indexId == null || indexId <= 0) {

            throw new IllegalStateException(

                    "Unable to create document index."
            );
        }

        /* ======================================
           STEP 4: REMOVE OLD INCOMPLETE CHUNKS

           This deletion is also transactional.
           ====================================== */

        jdbcTemplate.update(

                """
                DELETE FROM document_chunks
                WHERE index_id = ?
                """,

                indexId
        );

        /* ======================================
           STEP 5: CREATE BATCH BUFFER
           ====================================== */

        ChunkBatchBuffer buffer =
                new ChunkBatchBuffer(

                        indexId,

                        documentId
                );

        log.info(

                "Persistent indexing started. "
                        + "Index ID: {}, Bytes: {}",

                indexId,

                fileSize
        );

        publishProgress(

                progressListener,

                documentId,

                "INDEXING",

                0,

                0,

                0,

                0,

                0,

                startedAt
        );

        /* ======================================
           STEP 6: STREAM DOCUMENT CHUNKS

           Only a bounded batch is maintained
           by the indexing service.
           ====================================== */

        DocumentChunkingService.ChunkingResult
                chunkingResult =

                documentChunkingService.chunkDocument(

                        documentId,

                        buffer::accept,

                        progress -> publishProgress(

                                progressListener,

                                documentId,

                                "INDEXING",

                                progress.processedPages(),

                                progress.totalPages(),

                                progress.generatedChunks(),

                                buffer.persistedChunks(),

                                progress.progressPercentage(),

                                startedAt
                        )
                );

        /* ======================================
           STEP 7: FLUSH FINAL BATCH
           ====================================== */

        checkInterrupted();

        buffer.flush();

        /* ======================================
           STEP 8: VALIDATE EXTRACTION RESULT
           ====================================== */

        if (

                !chunkingResult.hasSearchableText()

                        || chunkingResult.pagesWithText() <= 0

                        || chunkingResult.generatedChunks() <= 0

        ) {

            throw new ResponseStatusException(

                    HttpStatus.UNPROCESSABLE_ENTITY,

                    "No meaningful searchable text found. "
                            + "Scanned documents may require OCR."
            );
        }

        if (chunkingResult.fileSizeBytes() != fileSize) {

            throw new IOException(

                    "Document size changed during preparation."
            );
        }

        if (

                buffer.persistedChunks()

                        != chunkingResult.generatedChunks()

        ) {

            throw new IllegalStateException(

                    "Generated and persisted chunk counts "
                            + "do not match."
            );
        }

        /* ======================================
           STEP 9: VERIFY DATABASE CONTENT
           ====================================== */

        verifyPersistedChunks(

                indexId,

                chunkingResult.generatedChunks(),

                chunkingResult.indexedCharacters()
        );

        publishProgress(

                progressListener,

                documentId,

                "FINALIZING",

                chunkingResult.totalPages(),

                chunkingResult.totalPages(),

                chunkingResult.generatedChunks(),

                buffer.persistedChunks(),

                99.0,

                startedAt
        );

        checkInterrupted();

        /* ======================================
           STEP 10: MARK INDEX READY
           ====================================== */

        long duration =
                elapsedMillis(startedAt);

        int updated =
                jdbcTemplate.update(

                        COMPLETE_INDEX_SQL,

                        chunkingResult.totalPages(),

                        chunkingResult.totalPages(),

                        chunkingResult.pagesWithText(),

                        chunkingResult.pagesWithoutText(),

                        chunkingResult.extractedCharacters(),

                        chunkingResult.indexedCharacters(),

                        chunkingResult.generatedChunks(),

                        duration,

                        indexId,

                        ownerKey,

                        documentId,

                        SCHEMA_VERSION
                );

        if (updated != 1) {

            throw new IllegalStateException(

                    "Unable to finalize document index."
            );
        }

        /* ======================================
           STEP 11: READ FINAL METADATA
           ====================================== */

        DocumentIndex completedIndex =
                findIndex(

                        ownerKey,

                        documentId
                );

        if (!isReusable(completedIndex, fileSize)) {

            throw new IllegalStateException(

                    "Final document index validation failed."
            );
        }

        log.info(

                "Document index ready for commit. "
                        + "Index ID: {}, "
                        + "Pages: {}, "
                        + "Chunks: {}, "
                        + "Duration: {} ms",

                indexId,

                completedIndex.totalPages(),

                completedIndex.totalChunks(),

                duration
        );

        /*
         * The result is returned to the caller only
         * after TransactionTemplate commits.
         */

        return new IndexPreparationResult(

                completedIndex,

                false,

                elapsedMillis(startedAt),

                "Document prepared successfully."
        );
    }

    /* ==========================================
       POSTGRESQL TRANSACTION ADVISORY LOCK
       ========================================== */

    private void acquireDocumentLock(

            String ownerKey,

            String documentId

    ) {

        String lockKey =

                "documind:index:"

                        + ownerKey

                        + ":"

                        + documentId

                        + ":"

                        + SCHEMA_VERSION;

        Boolean acquired =
                jdbcTemplate.queryForObject(

                        """
                        SELECT pg_try_advisory_xact_lock(
                            hashtextextended(
                                CAST(? AS TEXT),
                                CAST(0 AS BIGINT)
                            )
                        )
                        """,

                        Boolean.class,

                        lockKey
                );

        if (!Boolean.TRUE.equals(acquired)) {

            throw new ResponseStatusException(

                    HttpStatus.CONFLICT,

                    "This document is already "
                            + "being prepared."
            );
        }
    }

    /* ==========================================
       DATABASE INDEX LOOKUP
       ========================================== */

    private DocumentIndex findIndex(

            String ownerKey,

            String documentId

    ) {

        List<DocumentIndex> indexes =
                jdbcTemplate.query(

                        FIND_INDEX_SQL,

                        INDEX_ROW_MAPPER,

                        ownerKey,

                        documentId,

                        SCHEMA_VERSION
                );

        if (indexes.isEmpty()) {

            return null;
        }

        if (indexes.size() != 1) {

            throw new IllegalStateException(

                    "Duplicate document indexes detected."
            );
        }

        return indexes.getFirst();
    }

    /* ==========================================
       CACHE VALIDATION
       ========================================== */

    private boolean isReusable(

            DocumentIndex index,

            long expectedFileSize

    ) {

        return index != null

                && index.status() == IndexStatus.READY

                && index.schemaVersion() == SCHEMA_VERSION

                && index.fileSizeBytes() == expectedFileSize

                && index.totalPages() > 0

                && index.processedPages()
                    == index.totalPages()

                && index.totalChunks() > 0

                && index.indexedCharacters() > 0

                && index.completedAt() != null;
    }

    /* ==========================================
       CACHE HIT RESPONSE
       ========================================== */

    private IndexPreparationResult cacheHitResult(

            DocumentIndex index,

            long startedAt

    ) {

        return new IndexPreparationResult(

                index,

                true,

                elapsedMillis(startedAt),

                "Existing prepared document reused."
        );
    }

    /* ==========================================
       VERIFY PERSISTED CHUNKS
       ========================================== */

    private void verifyPersistedChunks(

            long indexId,

            long expectedChunks,

            long expectedCharacters

    ) {

        jdbcTemplate.query(

                """
                SELECT
                    COUNT(*) AS chunk_count,
                    COALESCE(
                        SUM(character_count),
                        0
                    ) AS character_count
                FROM document_chunks
                WHERE index_id = ?
                """,

                rs -> {

                    if (!rs.next()) {

                        throw new IllegalStateException(

                                "Unable to verify document chunks."
                        );
                    }

                    long actualChunks =
                            rs.getLong("chunk_count");

                    long actualCharacters =
                            rs.getLong("character_count");

                    if (actualChunks != expectedChunks) {

                        throw new IllegalStateException(

                                "Persisted chunk count mismatch."
                        );
                    }

                    if (

                            actualCharacters
                                    != expectedCharacters

                    ) {

                        throw new IllegalStateException(

                                "Persisted character count mismatch."
                        );
                    }

                    return null;
                },

                indexId
        );
    }

    /* ==========================================
       BOUNDED BATCH INSERTION BUFFER
       ========================================== */

    private final class ChunkBatchBuffer {

        private final long indexId;

        private final String documentId;

        private final List<
                DocumentChunkingService.DocumentChunk
                > pendingChunks =

                new ArrayList<>(BATCH_SIZE);

        private long persistedChunks = 0;

        private ChunkBatchBuffer(

                long indexId,

                String documentId

        ) {

            this.indexId = indexId;

            this.documentId = documentId;
        }

        private void accept(

                DocumentChunkingService.DocumentChunk chunk

        ) throws IOException {

            checkInterrupted();

            validateChunk(chunk);

            pendingChunks.add(chunk);

            if (pendingChunks.size() >= BATCH_SIZE) {

                flush();
            }
        }

        /* ======================================
           CHUNK VALIDATION
           ====================================== */

        private void validateChunk(

                DocumentChunkingService.DocumentChunk chunk

        ) {

            if (chunk == null) {

                throw new IllegalArgumentException(

                        "Document chunk cannot be null."
                );
            }

            if (!documentId.equals(chunk.documentId())) {

                throw new IllegalStateException(

                        "Chunk document ID mismatch."
                );
            }

            if (chunk.schemaVersion() != SCHEMA_VERSION) {

                throw new IllegalStateException(

                        "Chunk schema version mismatch."
                );
            }

            if (

                    chunk.chunkId() == null

                            || !chunk.chunkId()
                            .matches("^[a-f0-9]{64}$")

            ) {

                throw new IllegalStateException(

                        "Invalid document chunk ID."
                );
            }

            if (

                    chunk.text() == null

                            || chunk.text().isBlank()

                            || chunk.characterCount()
                            != chunk.text().length()

                            || chunk.characterCount()
                            > DocumentChunkingService
                            .MAX_CHUNK_SIZE

            ) {

                throw new IllegalStateException(

                        "Invalid document chunk content."
                );
            }

            if (

                    chunk.chunkIndex()

                            != persistedChunks
                            + pendingChunks.size()

            ) {

                throw new IllegalStateException(

                        "Unexpected document chunk sequence."
                );
            }

            if (

                    chunk.pageNumber() <= 0

                            || chunk.pageChunkIndex() < 0

                            || chunk.startOffset() < 0

                            || chunk.endOffset()
                            <= chunk.startOffset()

                            || chunk.endOffset()
                            - chunk.startOffset()
                            != chunk.characterCount()

            ) {

                throw new IllegalStateException(

                        "Invalid document chunk position."
                );
            }
        }

        /* ======================================
           EXECUTE JDBC BATCH
           ====================================== */

        private void flush()
                throws IOException {

            checkInterrupted();

            if (pendingChunks.isEmpty()) {

                return;
            }

            int batchCount =
                    pendingChunks.size();

            jdbcTemplate.batchUpdate(

                    INSERT_CHUNK_SQL,

                    pendingChunks,

                    BATCH_SIZE,

                    (statement, chunk) -> {

                        statement.setLong(

                                1,

                                indexId
                        );

                        statement.setString(

                                2,

                                chunk.chunkId()
                        );

                        statement.setLong(

                                3,

                                chunk.chunkIndex()
                        );

                        statement.setInt(

                                4,

                                chunk.pageNumber()
                        );

                        statement.setInt(

                                5,

                                chunk.pageChunkIndex()
                        );

                        statement.setInt(

                                6,

                                chunk.startOffset()
                        );

                        statement.setInt(

                                7,

                                chunk.endOffset()
                        );

                        statement.setString(

                                8,

                                chunk.text()
                        );

                        statement.setInt(

                                9,

                                chunk.characterCount()
                        );

                        statement.setInt(

                                10,

                                chunk.schemaVersion()
                        );
                    }
            );

            persistedChunks += batchCount;

            pendingChunks.clear();

            checkInterrupted();
        }

        private long persistedChunks() {

            return persistedChunks;
        }
    }

    /* ==========================================
       AUTHENTICATED OWNER ISOLATION
       ========================================== */

    private String currentOwnerKey() {

        Authentication authentication =
                SecurityContextHolder
                        .getContext()
                        .getAuthentication();

        if (

                authentication == null

                        || !authentication.isAuthenticated()

                        || authentication
                        instanceof AnonymousAuthenticationToken

        ) {

            throw new ResponseStatusException(

                    HttpStatus.UNAUTHORIZED,

                    "Authentication is required."
            );
        }

        String owner =
                authentication.getName();

        if (owner == null || owner.isBlank()) {

            throw new ResponseStatusException(

                    HttpStatus.UNAUTHORIZED,

                    "Invalid authenticated user."
            );
        }

        return sha256(owner);
    }

    /* ==========================================
       OWNER HASHING
       ========================================== */

    private String sha256(

            String value

    ) {

        try {

            MessageDigest digest =
                    MessageDigest.getInstance(
                            "SHA-256"
                    );

            return HexFormat.of()
                    .formatHex(

                            digest.digest(

                                    value.getBytes(

                                            StandardCharsets.UTF_8
                                    )
                            )
                    );

        } catch (NoSuchAlgorithmException exception) {

            throw new IllegalStateException(

                    "SHA-256 is unavailable.",

                    exception
            );
        }
    }

    /* ==========================================
       PROGRESS REPORTING
       ========================================== */

    private void publishProgress(

            ProgressListener listener,

            String documentId,

            String stage,

            int processedPages,

            int totalPages,

            long generatedChunks,

            long persistedChunks,

            double percentage,

            long startedAt

    ) {

        if (listener == null) {

            return;
        }

        listener.onProgress(

                new IndexingProgress(

                        documentId,

                        stage,

                        processedPages,

                        totalPages,

                        generatedChunks,

                        persistedChunks,

                        Math.min(99.0, percentage),

                        elapsedMillis(startedAt)
                )
        );
    }

    /* ==========================================
       CANCELLATION CHECK
       ========================================== */

    private void checkInterrupted()
            throws IOException {

        if (

                Thread.currentThread()
                        .isInterrupted()

        ) {

            throw new IOException(

                    "Document indexing cancelled."
            );
        }
    }

    /* ==========================================
       PERFORMANCE UTILITY
       ========================================== */

    private long elapsedMillis(

            long startedAt

    ) {

        return TimeUnit.NANOSECONDS.toMillis(

                System.nanoTime() - startedAt
        );
    }
}
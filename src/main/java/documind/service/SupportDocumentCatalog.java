package documind.service;

import documind.config.PdfUploadLimits;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Stream;

@Service
public class SupportDocumentCatalog {

    public record DocumentInfo(
            String documentId,
            String fileName,
            long fileSizeBytes,
            int totalPages,
            boolean ready,
            String updatedAt
    ) {}

    private record IndexInfo(
            String name,
            long size,
            int pages,
            boolean ready
    ) {}

    private final JdbcTemplate jdbc;
    private final StoredPdfAccessService access;
    private final Path root;

    public SupportDocumentCatalog(
            JdbcTemplate jdbc,
            StoredPdfAccessService access,

            @Value("${documind.storage.root:./storage/documents}")
            String root
    ) {
        this.jdbc = jdbc;
        this.access = access;

        this.root = Path.of(root)
                .toAbsolutePath()
                .normalize();
    }

    // ==========================================
    // AUTHENTICATED USER
    // ==========================================

    public static String currentUser() {

        var auth = SecurityContextHolder
                .getContext()
                .getAuthentication();

        if (auth == null
                || !auth.isAuthenticated()
                || auth instanceof AnonymousAuthenticationToken
                || auth.getName() == null
                || auth.getName().isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required."
            );
        }

        return auth.getName();
    }

    public static String ownerKey() {

        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(
                                    currentUser().getBytes(
                                            StandardCharsets.UTF_8
                                    )
                            )
            );

        } catch (java.security.NoSuchAlgorithmException ex) {

            throw new IllegalStateException(ex);
        }
    }

    // ==========================================
    // ALL OWNED STORED PDF DOCUMENTS
    // ==========================================

    public List<DocumentInfo> documents()
            throws IOException {

        String owner = ownerKey();

        var metadata =
                new HashMap<String, IndexInfo>();

        jdbc.query("""
                SELECT d.document_id,
                       d.file_name,
                       i.file_size_bytes,
                       i.total_pages,
                       i.status
                FROM (
                    SELECT document_id, file_name
                    FROM support_document_names
                    WHERE owner_key = ?

                    UNION

                    SELECT document_id,
                           NULL AS file_name
                    FROM document_indexes
                    WHERE owner_key = ?
                      AND schema_version = ?
                      AND document_id NOT IN (
                          SELECT document_id
                          FROM support_document_names
                          WHERE owner_key = ?
                      )
                ) d

                LEFT JOIN document_indexes i
                  ON i.owner_key = ?
                 AND i.document_id = d.document_id
                 AND i.schema_version = ?
                """,

                rs -> {

                    metadata.put(
                            rs.getString("document_id"),

                            new IndexInfo(
                                    rs.getString("file_name"),
                                    rs.getLong("file_size_bytes"),
                                    rs.getInt("total_pages"),
                                    "READY".equals(
                                            rs.getString("status")
                                    )
                            )
                    );
                },

                owner,
                owner,
                DocumentChunkingService.CHUNK_SCHEMA_VERSION,
                owner,
                owner,
                DocumentChunkingService.CHUNK_SCHEMA_VERSION
        );

        Path folder = root.resolve(owner);

        if (!Files.isDirectory(
                folder,
                LinkOption.NOFOLLOW_LINKS
        )) {
            return List.of();
        }

        List<DocumentInfo> result =
                new ArrayList<>();

        try (Stream<Path> files = Files.list(folder)) {

            for (Path file :
                    (Iterable<Path>) files::iterator) {

                String name =
                        file.getFileName().toString();

                if (!name.matches("[a-f0-9]{64}\\.pdf")
                        || !Files.isRegularFile(
                                file,
                                LinkOption.NOFOLLOW_LINKS
                        )) {
                    continue;
                }

                try {

                    long size = Files.size(file);

                    if (size <= 0
                            || size > PdfUploadLimits.MAX_BYTES) {
                        continue;
                    }

                    String id =
                            name.substring(0, 64);

                    IndexInfo index =
                            metadata.get(id);

                    boolean ready =
                            index != null
                                    && index.ready()
                                    && index.size() == size;

                    String label =
                            index == null
                                    || index.name() == null
                                    ? "PDF " + id.substring(0, 12)
                                    : index.name();

                    result.add(
                            new DocumentInfo(
                                    id,
                                    label,
                                    size,
                                    ready ? index.pages() : 0,
                                    ready,
                                    Files.getLastModifiedTime(
                                            file,
                                            LinkOption.NOFOLLOW_LINKS
                                    ).toInstant().toString()
                            )
                    );

                } catch (NoSuchFileException ignored) {
                    // File was removed while listing.
                }
            }
        }

        result.sort(
                Comparator.comparing(
                        DocumentInfo::updatedAt
                ).reversed()
                        .thenComparing(
                                DocumentInfo::documentId
                        )
        );

        return List.copyOf(result);
    }

    // ==========================================
    // PERSIST ORIGINAL PDF FILENAME
    // ==========================================

    public void rememberName(
            String documentId,
            String fileName
    ) throws IOException {

        access.resolveDocument(documentId);

        if (fileName == null || fileName.isBlank()) {
            return;
        }

        String clean = fileName
                .replaceAll("[\\p{Cntrl}]", " ")
                .replace('\\', '/')
                .strip();

        clean = clean.substring(
                clean.lastIndexOf('/') + 1
        ).strip();

        if (clean.isBlank()) {
            return;
        }

        if (clean.length() > 255) {
            clean = clean.substring(0, 255);
        }

        jdbc.update("""
                INSERT INTO support_document_names (
                    owner_key,
                    document_id,
                    file_name
                )
                VALUES (?, ?, ?)

                ON CONFLICT (owner_key, document_id)
                DO UPDATE SET
                    file_name = EXCLUDED.file_name
                """,

                ownerKey(),
                documentId,
                clean
        );
    }

    // ==========================================
    // SEARCH ACROSS OWNED INDEXED PDFS
    // ==========================================

    @org.springframework.transaction.annotation.Transactional(
            rollbackFor = IOException.class
    )
    public void deleteDocument(String documentId) throws IOException {

        String owner = ownerKey();

        Path file = access.resolveDocument(documentId);

        String lockKey = "documind:index:"
                + owner + ":"
                + documentId + ":"
                + DocumentChunkingService.CHUNK_SCHEMA_VERSION;

        Boolean acquired = jdbc.queryForObject(
                """
                SELECT pg_try_advisory_xact_lock(
                    hashtextextended(CAST(? AS TEXT), CAST(0 AS BIGINT))
                )
                """,
                Boolean.class,
                lockKey
        );

        if (!Boolean.TRUE.equals(acquired)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Document is being prepared. Please try again."
            );
        }

        jdbc.update(
                """
                DELETE FROM document_indexes
                WHERE owner_key = ?
                  AND document_id = ?
                """,
                owner,
                documentId
        );

        jdbc.update(
                """
                DELETE FROM support_document_names
                WHERE owner_key = ?
                  AND document_id = ?
                """,
                owner,
                documentId
        );

        if (!Files.deleteIfExists(file)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Document not found."
            );
        }
    }

public List<String> search(String question) {

        Set<String> terms =
                new LinkedHashSet<>();

        Set<String> stop = Set.of(
                "the", "and", "what", "how",
                "you", "for", "with", "this",
                "that", "about", "tell", "please",
                "from", "can", "pdf", "document",
                "file", "explain", "summary",
                "kya", "hai", "aur", "isko",
                "mujhe"
        );

        var matcher = java.util.regex.Pattern
                .compile("[\\p{L}\\p{N}]{3,}")
                .matcher(
                        question.toLowerCase(Locale.ROOT)
                );

        while (matcher.find() && terms.size() < 16) {

            String word = matcher.group();

            if (word.length() <= 60
                    && !stop.contains(word)) {

                terms.add(word);
            }
        }

        if (terms.isEmpty()) {
            return List.of();
        }

        return jdbc.queryForList("""
                WITH q AS (
                    SELECT to_tsquery(
                        'simple', ?
                    ) AS query
                )

                SELECT i.document_id

                FROM document_chunks c

                JOIN document_indexes i
                    ON i.id = c.index_id

                CROSS JOIN q

                WHERE i.owner_key = ?
                  AND i.status = 'READY'
                  AND i.schema_version = ?
                  AND c.schema_version = i.schema_version
                  AND c.search_vector @@ q.query

                GROUP BY i.document_id

                ORDER BY
                    max(
                        ts_rank_cd(
                            c.search_vector,
                            q.query,
                            32
                        )
                    ) DESC,
                    i.document_id

                LIMIT 12
                """,

                String.class,
                String.join(" | ", terms),
                ownerKey(),
                DocumentChunkingService.CHUNK_SCHEMA_VERSION
        );
    }
}

package documind.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.FetchType;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "document_records")
@Getter
@Setter
public class DocumentRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // User ownership relationship
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private AppUser user;

    @Column(nullable = false, length = 40)
    private String operationType;

    @Column(length = 255)
    private String sourceName;

    private int pageCount;

    private long pdfSizeBytes;

    @Column(length = 80)
    private String modelUsed;

    @Column(columnDefinition = "TEXT")
    private String promptUsed;

    @Column(columnDefinition = "TEXT")
    private String analysisResult;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    public DocumentRecord() {
    }

    @Builder
    public DocumentRecord(Long id, AppUser user, String operationType, String sourceName,
                          int pageCount, long pdfSizeBytes, String modelUsed, String promptUsed,
                          String analysisResult, Instant createdAt) {
        this.id = id;
        this.user = user;
        this.operationType = operationType;
        this.sourceName = sourceName;
        this.pageCount = pageCount;
        this.pdfSizeBytes = pdfSizeBytes;
        this.modelUsed = modelUsed;
        this.promptUsed = promptUsed;
        this.analysisResult = analysisResult;
        this.createdAt = createdAt;
    }

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}

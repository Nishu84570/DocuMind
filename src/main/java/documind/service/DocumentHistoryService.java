package documind.service;

import documind.dto.DocumentHistoryResponse;
import documind.entity.AppUser;
import documind.entity.DocumentRecord;
import documind.repository.AppUserRepository;
import documind.repository.DocumentRecordRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DocumentHistoryService {

    private final DocumentRecordRepository repository;
    private final AppUserRepository userRepository;

    private AppUser currentUser() {

        Authentication authentication =
                SecurityContextHolder
                        .getContext()
                        .getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()) {

            throw new IllegalStateException(
                    "Authentication is required."
            );
        }

        return userRepository
                .findByEmailIgnoreCase(authentication.getName())
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Authenticated user not found."
                        )
                );
    }

    @Transactional
    public DocumentRecord saveRecord(
            String operationType,
            String sourceName,
            int pageCount,
            long pdfSizeBytes,
            String modelUsed,
            String promptUsed,
            String analysisResult) {

        AppUser user = currentUser();

        if (sourceName != null && sourceName.length() > 255) {
            sourceName = sourceName.substring(0, 255);
        }

        DocumentRecord record = DocumentRecord.builder()
                .user(user)
                .operationType(operationType)
                .sourceName(sourceName)
                .pageCount(pageCount)
                .pdfSizeBytes(pdfSizeBytes)
                .modelUsed(modelUsed)
                .promptUsed(promptUsed)
                .analysisResult(analysisResult)
                .build();

        return repository.save(record);
    }

    @Transactional(readOnly = true)
    public List<DocumentHistoryResponse> getAllHistory() {

        Long userId = currentUser().getId();

        return repository
                .findAllByUser_IdOrderByCreatedAtDesc(userId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public DocumentHistoryResponse getById(Long id) {

        return toResponse(findOwnedRecord(id));
    }

    @Transactional
    public void deleteById(Long id) {

        repository.delete(findOwnedRecord(id));
    }

    private DocumentRecord findOwnedRecord(Long id) {

        Long userId = currentUser().getId();

        return repository.findByIdAndUser_Id(id, userId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Document record not found."
                        )
                );
    }

    private DocumentHistoryResponse toResponse(
            DocumentRecord record) {

        return new DocumentHistoryResponse(
                record.getId(),
                record.getOperationType(),
                record.getSourceName(),
                record.getPageCount(),
                record.getPdfSizeBytes(),
                record.getModelUsed(),
                record.getPromptUsed(),
                record.getAnalysisResult(),
                record.getCreatedAt()
        );
    }
}
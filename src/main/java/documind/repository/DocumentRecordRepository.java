package documind.repository;

import documind.entity.DocumentRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DocumentRecordRepository
        extends JpaRepository<DocumentRecord, Long> {

    List<DocumentRecord> findAllByOrderByCreatedAtDesc();

    List<DocumentRecord>
        findAllByUser_IdOrderByCreatedAtDesc(Long userId);

    Optional<DocumentRecord> findByIdAndUser_Id(
            Long id,
            Long userId
    );

    boolean existsByIdAndUser_Id(
            Long id,
            Long userId
    );

    void deleteByIdAndUser_Id(
            Long id,
            Long userId
    );
}
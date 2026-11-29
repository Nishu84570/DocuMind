package documind.controller;

import documind.dto.DocumentHistoryResponse;
import documind.service.DocumentHistoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/pdf/history")
@RequiredArgsConstructor
public class DocumentHistoryController {

	private final DocumentHistoryService documentHistoryService;

	@GetMapping
	public ResponseEntity<List<DocumentHistoryResponse>> getHistory() {
		return ResponseEntity.ok(documentHistoryService.getAllHistory());
	}

	@GetMapping("/{id}")
	public ResponseEntity<DocumentHistoryResponse> getHistoryById(@PathVariable Long id) {
		return ResponseEntity.ok(documentHistoryService.getById(id));
	}

	@DeleteMapping("/{id}")
	public ResponseEntity<Void> deleteHistoryById(@PathVariable Long id) {
		documentHistoryService.deleteById(id);
		return ResponseEntity.noContent().build();
	}

}
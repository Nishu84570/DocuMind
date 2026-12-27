package documind.controller;

import documind.service.AiSupportService;
import documind.service.SupportDocumentCatalog;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/learning/support")
public class AiSupportController {

    private final AiSupportService support;

    private final SupportDocumentCatalog catalog;

    public AiSupportController(
            AiSupportService support,
            SupportDocumentCatalog catalog
    ) {
        this.support = support;
        this.catalog = catalog;
    }

    public record NameRequest(String fileName) {}

    @GetMapping("/documents")
    public ResponseEntity<
        List<SupportDocumentCatalog.DocumentInfo>
    > documents() throws IOException {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(catalog.documents());
    }

    @DeleteMapping("/documents/{documentId}")
    public ResponseEntity<Void> deleteDocument(
            @PathVariable("documentId") String documentId
    ) throws IOException {

        catalog.deleteDocument(documentId);

        return ResponseEntity.noContent().build();
    }

@PostMapping("/documents/{documentId}/name")
    public ResponseEntity<Void> rememberName(

            @PathVariable("documentId")
            String documentId,

            @RequestBody NameRequest request

    ) throws IOException {

        if (request == null) {
            return ResponseEntity.badRequest().build();
        }

        catalog.rememberName(
                documentId,
                request.fileName()
        );

        return ResponseEntity.noContent().build();
    }

    @GetMapping("/conversations")
    public ResponseEntity<
        List<AiSupportService.Conversation>
    > conversations() {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(support.conversations());
    }

    @PostMapping("/conversations")
    public ResponseEntity<
        AiSupportService.Conversation
    > createConversation() {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(support.createConversation());
    }

    @GetMapping("/conversations/{conversationId}/history")
    public ResponseEntity<
        List<AiSupportService.ChatTurn>
    > history(

            @PathVariable("conversationId")
            UUID conversationId,

            @RequestParam(
                name = "before",
                required = false
            )
            Long before

    ) {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(
                    support.history(
                        conversationId,
                        before
                    )
                );
    }

    @DeleteMapping("/conversations/{conversationId}")
    public ResponseEntity<Void> deleteConversation(

            @PathVariable("conversationId")
            UUID conversationId

    ) {

        support.deleteConversation(conversationId);

        return ResponseEntity.noContent().build();
    }

    @PostMapping("/chat")
    public ResponseEntity<
        AiSupportService.ChatTurn
    > chat(

            @RequestBody
            AiSupportService.ChatRequest request

    ) throws IOException {

        return ResponseEntity.ok()

                .cacheControl(CacheControl.noStore())

                .body(support.chat(request));
    }
}
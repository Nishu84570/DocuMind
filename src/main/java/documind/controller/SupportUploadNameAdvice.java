package documind.controller;

import documind.dto.UploadCompleteResponse;
import documind.service.SupportDocumentCatalog;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;

import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

@ControllerAdvice(
        assignableTypes = ChunkedUploadController.class
)
public class SupportUploadNameAdvice
        implements ResponseBodyAdvice<Object> {

    private static final Logger log =
            LoggerFactory.getLogger(
                    SupportUploadNameAdvice.class
            );

    private final SupportDocumentCatalog catalog;

    public SupportUploadNameAdvice(
            SupportDocumentCatalog catalog
    ) {
        this.catalog = catalog;
    }

    @Override
    public boolean supports(
            MethodParameter returnType,

            Class<? extends HttpMessageConverter<?>>
                    converterType
    ) {

        return true;
    }

    @Override
    public Object beforeBodyWrite(
            Object body,

            MethodParameter returnType,

            MediaType contentType,

            Class<? extends HttpMessageConverter<?>>
                    converterType,

            ServerHttpRequest request,

            ServerHttpResponse response
    ) {

        if (body instanceof UploadCompleteResponse upload
                && upload.integrityVerified()) {

            try {

                catalog.rememberName(
                        upload.documentId(),
                        upload.fileName()
                );

            } catch (Exception ex) {

                /*
                 * Filename metadata must never fail
                 * an otherwise successful upload.
                 */

                log.warn(
                        "Unable to save support document filename: {}",
                        ex.getClass().getSimpleName()
                );
            }
        }

        return body;
    }
}

package documind.config;

import documind.interceptor.AiRequestInterceptor;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class AiReliabilityConfig
        implements WebMvcConfigurer {

    private final AiRequestInterceptor
            aiRequestInterceptor;

    @Override
    public void addInterceptors(

            InterceptorRegistry registry

    ) {

        registry.addInterceptor(
                        aiRequestInterceptor
                )

                .addPathPatterns(

                        "/api/pdf/analyze",

                        "/api/pdf/analyze/stream",

                        "/api/pdf/convert-and-analyze",

                        "/api/pdf/prepare"
                );
    }
}

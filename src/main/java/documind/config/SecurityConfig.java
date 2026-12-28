package documind.config;

import documind.security.JwtAuthenticationFilter;

import jakarta.servlet.DispatcherType;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;

import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.nio.charset.StandardCharsets;
import java.util.List;

@Configuration
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    // ==========================================
    // SECURITY FILTER CHAIN
    // ==========================================

    @Bean
    public SecurityFilterChain securityFilterChain(

            HttpSecurity http,

            RequestAttributeSecurityContextRepository
                    securityContextRepository

    ) throws Exception {

        http

                .cors(cors -> cors.configurationSource(
                        corsConfigurationSource()
                ))

                .csrf(csrf -> csrf.disable())

                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                .requestCache(cache -> cache.disable())

                // Preserve authentication during
                // asynchronous servlet dispatch.

                .securityContext(context -> context
                        .securityContextRepository(
                                securityContextRepository
                        )
                        .requireExplicitSave(true)
                )

                // ==========================================
                // ERROR HANDLING
                // ==========================================

                .exceptionHandling(errors -> errors

                        .authenticationEntryPoint(
                                (request, response, exception) -> {

                                    if (response.isCommitted()) {
                                        return;
                                    }

                                    response.setStatus(401);

                                    response.setCharacterEncoding(
                                            StandardCharsets.UTF_8.name()
                                    );

                                    response.setContentType(
                                            MediaType.APPLICATION_JSON_VALUE
                                    );

                                    response.setHeader(
                                            "Cache-Control",
                                            "no-store"
                                    );

                                    response.getWriter().write("""
                                            {
                                              "error": "UNAUTHORIZED",
                                              "message": "Please sign in again."
                                            }
                                            """);
                                }
                        )

                        .accessDeniedHandler(
                                (request, response, exception) -> {

                                    if (response.isCommitted()) {
                                        return;
                                    }

                                    response.setStatus(403);

                                    response.setCharacterEncoding(
                                            StandardCharsets.UTF_8.name()
                                    );

                                    response.setContentType(
                                            MediaType.APPLICATION_JSON_VALUE
                                    );

                                    response.setHeader(
                                            "Cache-Control",
                                            "no-store"
                                    );

                                    response.getWriter().write("""
                                            {
                                              "error": "ACCESS_DENIED",
                                              "message": "You cannot access this resource."
                                            }
                                            """);
                                }
                        )
                )

                // ==========================================
                // AUTHORIZATION RULES
                // ==========================================

                .authorizeHttpRequests(auth -> auth

                        .dispatcherTypeMatchers(
                                DispatcherType.ERROR
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.OPTIONS,
                                "/**"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/health"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.HEAD,
                                "/api/health"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/auth/login",
                                "/api/auth/register", "/api/auth/refresh", "/api/auth/logout"
                        ).permitAll()

                        .requestMatchers(
                                "/api/auth/me",
                                "/api/pdf/**",
                                "/api/learning/**"
                        ).authenticated()

                        .anyRequest().authenticated()
                )

                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    // ==========================================
    // SECURITY CONTEXT REPOSITORY
    // ==========================================

    @Bean
    public static RequestAttributeSecurityContextRepository
    securityContextRepository() {

        return new RequestAttributeSecurityContextRepository();
    }

    // ==========================================
    // PASSWORD ENCODER
    // ==========================================

    @Bean
    public PasswordEncoder passwordEncoder() {

        return new BCryptPasswordEncoder();
    }

    // ==========================================
    // CORS CONFIGURATION
    // ==========================================

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {

        CorsConfiguration config = new CorsConfiguration();

        config.setAllowedOrigins(List.of(
                "http://localhost:5173",
                "http://127.0.0.1:5173"
        ));

        // Allow only the Railway-generated deployment origin.
        String railwayDomain = System.getenv("RAILWAY_PUBLIC_DOMAIN");

        if (railwayDomain != null
                && railwayDomain.matches("[a-zA-Z0-9-]+\\.up\\.railway\\.app")) {

            config.addAllowedOrigin("https://" + railwayDomain);
        }

        config.setAllowedMethods(List.of(

                "GET",

                "HEAD",

                "POST",

                "DELETE",

                "PUT",

                "OPTIONS"
        ));

        config.setAllowedHeaders(List.of("*"));

        config.setExposedHeaders(List.of(

                "Content-Disposition",

                "Content-Length",

                "Content-Range",

                "Accept-Ranges"
        ));

        config.setAllowCredentials(true);
        config.addAllowedHeader("X-DocuMind-Session");

        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        source.registerCorsConfiguration(
                "/**",
                config
        );

        return source;
    }
}
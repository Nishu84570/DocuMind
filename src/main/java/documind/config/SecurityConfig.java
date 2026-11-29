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

    /* ==========================================
       SECURITY FILTER CHAIN
       ========================================== */

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            RequestAttributeSecurityContextRepository
                    securityContextRepository
    ) throws Exception {

        http

                /* ==================================
                   CORS CONFIGURATION
                   ================================== */

                .cors(cors -> cors.configurationSource(
                        corsConfigurationSource()
                ))

                /* ==================================
                   STATELESS JWT SECURITY
                   ================================== */

                .csrf(csrf -> csrf.disable())

                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                .requestCache(cache -> cache.disable())

                /* ==================================
                   REQUEST-SCOPED SECURITY CONTEXT

                   Preserve authentication across
                   servlet asynchronous dispatches.

                   No HTTP session is created.
                   ================================== */

                .securityContext(context -> context

                        .securityContextRepository(
                                securityContextRepository
                        )

                        .requireExplicitSave(true)
                )

                /* ==================================
                   SECURITY ERROR HANDLING
                   ================================== */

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

                                    response.getWriter().write(
                                            """
                                            {
                                              "error":"UNAUTHORIZED",
                                              "message":"Please sign in again."
                                            }
                                            """
                                    );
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

                                    response.getWriter().write(
                                            """
                                            {
                                              "error":"ACCESS_DENIED",
                                              "message":"You cannot access this resource."
                                            }
                                            """
                                    );
                                }
                        )
                )

                /* ==================================
                   ENDPOINT AUTHORIZATION
                   ================================== */

                .authorizeHttpRequests(auth -> auth

                        /*
                         * Permit internal error dispatch.
                         *
                         * A direct HTTP request to /error
                         * is still subject to authentication.
                         */

                        .dispatcherTypeMatchers(
                                DispatcherType.ERROR
                        ).permitAll()

                        /*
                         * CORS preflight requests.
                         */

                        .requestMatchers(
                                HttpMethod.OPTIONS,
                                "/**"
                        ).permitAll()

                        /*
                         * Public authentication endpoints.
                         */

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/auth/login",
                                "/api/auth/register"
                        ).permitAll()

                        /*
                         * Protected application endpoints.
                         */

                        .requestMatchers(
                                "/api/auth/me",
                                "/api/pdf/**"
                        ).authenticated()

                        /*
                         * ASYNC dispatches remain protected.
                         * Authentication is restored from
                         * the request-scoped repository.
                         */

                        .anyRequest().authenticated()
                )

                /* ==================================
                   JWT AUTHENTICATION FILTER
                   ================================== */

                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    /* ==========================================
       REQUEST-SCOPED SECURITY REPOSITORY
       ========================================== */

    @Bean
    public static RequestAttributeSecurityContextRepository
            securityContextRepository() {

        return new RequestAttributeSecurityContextRepository();
    }

    /* ==========================================
       PASSWORD ENCODER
       ========================================== */

    @Bean
    public PasswordEncoder passwordEncoder() {

        return new BCryptPasswordEncoder();
    }

    /* ==========================================
       CORS CONFIGURATION
       ========================================== */

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {

        CorsConfiguration config =
                new CorsConfiguration();

        config.setAllowedOrigins(List.of(

                "http://localhost:5173",

                "http://127.0.0.1:5173"
        ));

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

        config.setAllowCredentials(false);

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
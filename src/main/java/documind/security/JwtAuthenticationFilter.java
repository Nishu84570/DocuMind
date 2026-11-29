package documind.security;

import documind.repository.AppUserRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import lombok.RequiredArgsConstructor;

import org.springframework.http.HttpHeaders;

import org.springframework.security.authentication
        .UsernamePasswordAuthenticationToken;

import org.springframework.security.core.authority
        .SimpleGrantedAuthority;

import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.security.web.authentication
        .WebAuthenticationDetailsSource;

import org.springframework.security.web.context
        .RequestAttributeSecurityContextRepository;

import org.springframework.stereotype.Component;

import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter
        extends OncePerRequestFilter {

    /* ==========================================
       DEPENDENCIES
       ========================================== */

    private final JwtService jwtService;

    private final AppUserRepository userRepository;

    private final RequestAttributeSecurityContextRepository
            securityContextRepository;

    /* ==========================================
       JWT AUTHENTICATION
       ========================================== */

    @Override
    protected void doFilterInternal(

            HttpServletRequest request,

            HttpServletResponse response,

            FilterChain filterChain

    ) throws ServletException, IOException {

        /* ======================================
           STEP 1: CHECK EXISTING AUTHENTICATION
           ====================================== */

        if (SecurityContextHolder.getContext()
                .getAuthentication() != null) {

            filterChain.doFilter(
                    request,
                    response
            );

            return;
        }

        /* ======================================
           STEP 2: EXTRACT AUTHORIZATION HEADER
           ====================================== */

        String authHeader =
                request.getHeader(
                        HttpHeaders.AUTHORIZATION
                );

        if (authHeader == null
                || !authHeader.startsWith("Bearer ")) {

            filterChain.doFilter(
                    request,
                    response
            );

            return;
        }

        /* ======================================
           STEP 3: EXTRACT JWT
           ====================================== */

        String token =
                authHeader.substring(7);

        if (token.isBlank()) {

            filterChain.doFilter(
                    request,
                    response
            );

            return;
        }

        /* ======================================
           STEP 4: VALIDATE JWT
           ====================================== */

        if (!jwtService.isTokenValid(token)) {

            filterChain.doFilter(
                    request,
                    response
            );

            return;
        }

        /* ======================================
           STEP 5: EXTRACT USER IDENTITY
           ====================================== */

        String email =
                jwtService.extractEmail(token);

        if (email == null || email.isBlank()) {

            filterChain.doFilter(
                    request,
                    response
            );

            return;
        }

        /* ======================================
           STEP 6: LOAD AUTHENTICATED USER
           ====================================== */

        userRepository.findByEmailIgnoreCase(email)

                .ifPresent(user -> {

                    /* ==========================
                       CREATE AUTHENTICATION
                       ========================== */

                    UsernamePasswordAuthenticationToken
                            authentication =

                            new UsernamePasswordAuthenticationToken(

                                    user.getEmail(),

                                    null,

                                    List.of(

                                            new SimpleGrantedAuthority(

                                                    "ROLE_"
                                                            + user.getRole()
                                            )
                                    )
                            );

                    authentication.setDetails(

                            new WebAuthenticationDetailsSource()

                                    .buildDetails(request)
                    );

                    /* ==========================
                       CREATE SECURITY CONTEXT
                       ========================== */

                    SecurityContext securityContext =

                            SecurityContextHolder
                                    .createEmptyContext();

                    securityContext.setAuthentication(
                            authentication
                    );

                    /* ==========================
                       SET CURRENT THREAD CONTEXT
                       ========================== */

                    SecurityContextHolder.setContext(
                            securityContext
                    );

                    /* ==========================
                       SAVE REQUEST-SCOPED CONTEXT

                       Critical for SSE asynchronous
                       servlet redispatch.

                       Does not create HTTP sessions.
                       ========================== */

                    securityContextRepository.saveContext(

                            securityContext,

                            request,

                            response
                    );
                });

        /* ======================================
           STEP 7: CONTINUE FILTER CHAIN
           ====================================== */

        filterChain.doFilter(
                request,
                response
        );
    }

    /* ==========================================
       ASYNCHRONOUS DISPATCH

       JWT validation is not repeated.

       Spring Security restores the authenticated
       context from the request attributes.
       ========================================== */

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {

        return true;
    }

    /* ==========================================
       ERROR DISPATCH
       ========================================== */

    @Override
    protected boolean shouldNotFilterErrorDispatch() {

        return true;
    }
}
# syntax=docker/dockerfile:1

# ==========================================
# STAGE 1 — BACKEND BUILD
# ==========================================

FROM maven:3.9-eclipse-temurin-21 AS backend-build

WORKDIR /build

COPY pom.xml ./

COPY src ./src

RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -DskipTests package && \
    jar="$(find target -maxdepth 1 -type f -name '*.jar' -print -quit)" && \
    test -n "$jar" && \
    bytes="$(stat -c %s "$jar")" && \
    echo "Application JAR: $bytes bytes" && \
    test "$bytes" -le 104857600 && \
    cp "$jar" /tmp/documind.jar

# ==========================================
# STAGE 2 — LIGHTWEIGHT BACKEND RUNTIME
# ==========================================

FROM eclipse-temurin:21-jre-alpine AS backend

RUN apk add --no-cache fontconfig font-dejavu && \
    addgroup -S documind && \
    adduser -S -G documind documind && \
    mkdir -p /app/storage/documents /app/storage/uploads && \
    chown -R documind:documind /app

WORKDIR /app

COPY --from=backend-build --chown=documind:documind \
    /tmp/documind.jar ./documind.jar

USER documind

ENV SERVER_PORT=8080

ENV DOCUMENT_STORAGE_ROOT=/app/storage/documents

ENV UPLOAD_STORAGE_ROOT=/app/storage/uploads

ENV JAVA_TOOL_OPTIONS="-Xms64m -Xmx384m -XX:+UseSerialGC -XX:MaxMetaspaceSize=192m -XX:ReservedCodeCacheSize=64m -XX:+ExitOnOutOfMemoryError -Djava.awt.headless=true"

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/documind.jar"]

# ==========================================
# STAGE 3 — FRONTEND PRODUCTION BUILD
# ==========================================

FROM node:24-alpine AS frontend-build

WORKDIR /build

COPY documind-frontend/package.json \
     documind-frontend/package-lock.json ./

RUN --mount=type=cache,target=/root/.npm npm ci

COPY documind-frontend/ ./

ENV VITE_API_BASE_URL=/api

RUN npm run build && \
    bytes="$(find dist -type f -exec wc -c {} \; | awk '{sum += $1} END {print sum + 0}')" && \
    echo "Frontend build: $bytes bytes" && \
    test "$bytes" -le 104857600

# ==========================================
# STAGE 4 — CADDY PRODUCTION GATEWAY
# ==========================================

FROM caddy:2-alpine AS web

COPY --from=frontend-build /build/dist /srv

COPY <<'CADDYFILE' /etc/caddy/Caddyfile
{$SITE_ADDRESS} {
    header {
        X-Content-Type-Options "nosniff"
        Referrer-Policy "strict-origin-when-cross-origin"
    }

    handle /api/* {
        reverse_proxy backend:8080
    }

    handle {
        root * /srv
        encode zstd gzip
        try_files {path} /index.html
        file_server
    }
}
CADDYFILE

EXPOSE 80 443
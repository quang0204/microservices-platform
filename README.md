# Microservices Platform

Hệ thống microservices viết bằng **Java 21** và **Spring Boot 4.1.1 / Spring Cloud 2025.1.2**, quản lý định danh (IAM/Keycloak) và xử lý nghiệp vụ sinh tài liệu (DOCX/PDF) theo kiến trúc multi-module Maven.

## Kiến trúc & Các Module

| Module | Vai trò | Port mặc định | Context Path |
| :--- | :--- | :---: | :--- |
| `common-core` | Thư viện dùng chung (JWT context, exception, response, auto-config) | — | — |
| `api-gateway` | Cổng vào hệ thống (routing, JWT auth, Redis rate limit, Resilience4j circuit breaker) | `8081` | `/` |
| `identity-service` | Quản lý định danh, user, phân quyền & tích hợp Keycloak | `8080` | `/identity` |
| `business-service` | Nghiệp vụ & sinh tài liệu (POI-TL DOCX, Gotenberg PDF, S3, Kafka Outbox) | `8082` | `/business` |

### Thư mục bổ trợ
- `keycloak/` — File `realm-export.json` tự động import khi chạy Keycloak.
- `ops/` — Script backup/restore MySQL & MinIO, cấu hình Prometheus/Grafana và smoke test.
- `perf/` — Kịch bản kiểm thử tải bằng k6 (`document-load-test.js`, `document-soak-test.js`).
- `.github/workflows/ci-cd.yml` — Pipeline CI/CD build, test và đóng gói Docker image.

## Công nghệ sử dụng

- **Backend:** Java 21, Spring Boot 4.1.1, Spring Cloud Gateway (WebFlux), Spring Security OAuth2 Resource Server
- **Auth:** Keycloak 26.1.0 (OIDC / JWT)
- **Database & Cache:** MySQL, Liquibase, Redis
- **Messaging & Storage:** Apache Kafka (Transactional Outbox), AWS S3 / MinIO
- **Document Engine:** POI-TL (DOCX), Gotenberg (PDF)
- **Observability:** OpenTelemetry, Jaeger, Prometheus, Grafana

## Yêu cầu môi trường (Local)

- JDK 21+
- Docker & Docker Compose
- MySQL, Redis, Kafka, Gotenberg (cài local hoặc chạy bằng Docker)

## Cấu hình biến môi trường

Mỗi service chạy độc lập dùng **1 file `.env` riêng** (không commit lên Git):

```powershell
Copy-Item api-gateway\.env.example api-gateway\.env
Copy-Item identity-service\.env.example identity-service\.env
Copy-Item business-service\.env.example business-service\.env
```

Điền đầy đủ giá trị thực (DB password, `GATEWAY_INTERNAL_SECRET`, Keycloak client secret, AWS S3, SMTP...) vào từng file `.env` trước khi chạy.

> `GATEWAY_INTERNAL_SECRET` cần đặt **giống nhau** giữa `api-gateway`, `identity-service` và `business-service`.

## Khởi chạy nhanh (Local)

### 1. Bật Keycloak & Jaeger (tùy chọn)
```powershell
docker compose -f docker-compose.keycloak.yml up -d
docker compose -f docker-compose.jaeger.yml up -d
```
- Keycloak: `http://localhost:8180`
- Jaeger UI: `http://localhost:16686`

### 2. Build toàn bộ project
```powershell
.\mvnw.cmd clean install -DskipTests
```

### 3. Chạy từng service
```powershell
# Identity Service (port 8080)
.\mvnw.cmd -pl identity-service spring-boot:run

# Business Service (port 8082)
.\mvnw.cmd -pl business-service spring-boot:run

# API Gateway (port 8081, profile dev để tự load api-gateway/.env)
.\mvnw.cmd -pl api-gateway spring-boot:run -Dspring-boot.run.profiles=dev
```

## Chạy bằng Docker Compose (Staging / Production)

Xem file `docker-compose.prod.yml` và truyền đầy đủ biến môi trường (tuyệt đối không hardcode secret):

```powershell
docker compose -f docker-compose.prod.yml up -d --build
```

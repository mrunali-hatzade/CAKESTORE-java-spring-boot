# CakeStore — Phase 2.9.4.1: Super Admin Defect Closure Report

**Date:** 2026-12-02  
**Branch:** `development`  
**Scope:** Closure of `DEF-294-01` (HTTP 405 handling) and `DEF-294-02` (Local PostgreSQL port `5432` conflict) from Phase 2.9.4  
**Final Verdict:** **PASS**

---

## 1. Changes Made

### 1.1 `DEF-294-01` — HTTP 405 Exception Handling
- Updated [GlobalExceptionHandler.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/main/java/com/cakeplatform/api/config/GlobalExceptionHandler.java) to add `@ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)`:
  - Returns `HttpStatus.METHOD_NOT_ALLOWED` (`405`).
  - Uses the existing consistent `Map<String, String>` error payload (`{"error": "Request method '<METHOD>' is not supported for this endpoint"}`).
  - Does not expose stack traces, class names, or internal exception details.
  - Preserves all existing exception mappings (`MethodArgumentNotValidException`, `IllegalArgumentException`, `DuplicateResourceException`, `DataIntegrityViolationException`, `ResourceNotFoundException`, `AccessDeniedException`, `NoResourceFoundException`, `MissingServletRequestParameterException`, `Exception`, etc.).
- Added [GlobalExceptionHandlerTest.java](file:///D:/PROJECTS/CAKE%20SAAs1/backend/src/test/java/com/cakeplatform/api/config/GlobalExceptionHandlerTest.java) using `MockMvcBuilders.standaloneSetup(new AdminSubscriptionPlanController(...))` with `GlobalExceptionHandler` and `MappingJackson2HttpMessageConverter`:
  - `unsupportedHttpMethod_returns405`: verifies `DELETE /api/admin/plans/2` returns `405 Method Not Allowed`, contains `"Request method 'DELETE' is not supported"`, and does not leak `HttpRequestMethodNotSupportedException` or `org.springframework`.
  - `illegalArgumentException_stillReturns400`: verifies `PUT /api/admin/plans/reorder` preserves `400 Bad Request` with `$.error`.

### 1.2 `DEF-294-02` — Local PostgreSQL Port `5432` Conflict Investigation
- Inspected local host listeners, Docker containers, and CakeStore configuration without stopping, deleting, or altering any container or database record.

---

## 2. Files Changed

| File | Change Type | Purpose |
|---|---|---|
| `backend/src/main/java/com/cakeplatform/api/config/GlobalExceptionHandler.java` | Modified | Added `HttpRequestMethodNotSupportedException` → `405 Method Not Allowed` handler |
| `backend/src/test/java/com/cakeplatform/api/config/GlobalExceptionHandlerTest.java` | Created | Focused MockMvc tests for HTTP `405` and preserved `400` mapping |
| `PHASE_2.9.4.1_ADMIN_DEFECT_CLOSURE_REPORT.md` | Created | Phase 2.9.4.1 closure report |

No frontend files were modified (`frontend_v2` untouched). No Flyway migrations or subscription plan records were modified.

---

## 3. Test Commands & Actual Results

Command executed from `backend/`:
```powershell
mvn -B -s 'C:\Program Files\Apache\Maven\apache-maven-3.9.16\conf\settings.xml' test '-Dtest=GlobalExceptionHandlerTest,AdminSubscriptionPlanControllerTest,AdminSubscriptionPlanRollbackIntegrationTest,Day3AdminGovernanceTest,StageBAdminOperationsTest,AdminSettingsSecurityE2ETest,Stage0SecurityRemediationTest,ActuatorSecurityHardeningTest'
```

| Test Class | Run | Failures | Errors | Skipped | Status |
|---|---:|---:|---:|---:|---|
| `GlobalExceptionHandlerTest` | 2 | 0 | 0 | 0 | **PASS** |
| `AdminSubscriptionPlanControllerTest` | 11 | 0 | 0 | 0 | **PASS** |
| `AdminSubscriptionPlanRollbackIntegrationTest` | 3 | 0 | 0 | 0 | **PASS** |
| `Day3AdminGovernanceTest` | 6 | 0 | 0 | 0 | **PASS** |
| `StageBAdminOperationsTest` | 16 | 0 | 0 | 0 | **PASS** |
| `Stage0SecurityRemediationTest` | 9 | 0 | 0 | 0 | **PASS** |
| `AdminSettingsSecurityE2ETest` | 18 | 0 | 0 | 0 | **PASS** |
| `ActuatorSecurityHardeningTest` | 11 | 0 | 0 | 0 | **PASS** |
| **Total** | **76** | **0** | **0** | **0** | **BUILD SUCCESS** |

---

## 4. Port `5432` Conflict Investigation (`DEF-294-02`)

### 4.1 Observed Listeners & Ownership
- **Windows Service `postgresql-x64-18` (PID `10092`, `postgres.exe`)**:
  - Hosts `cake_platform` (used by CakeStore local staging via `backend/src/main/resources/application.yml` and `backend/.env`: `jdbc:postgresql://localhost:5432/cake_platform`).
  - Listens on `0.0.0.0:5432` and `[::]:5432`.
- **Docker Container `hms-postgres` (PID `5016`, `com.docker.backend.exe`, image `postgres:15-alpine`)**:
  - Verified via `docker inspect hms-postgres`: belongs to an unrelated local project (`com.docker.compose.project: "hmssoftware"`, `D:\PROJECTS\hospital\hms software\docker-compose.yml`).
  - Binds host port `5432` (`5432/tcp -> 5432`) and contains `hms` and `postgres` databases (not `cake_platform`).
- **CakeStore `docker-compose.yml` (`cake-platform-db`, image `postgres:16-alpine`)**:
  - Already remapped to host port **`5434:5432`** (`D:\PROJECTS\CAKE SAAs1\docker-compose.yml`), so CakeStore's own Docker Compose setup does not collide with `5432`.

### 4.2 Why the Conflict Occurred
Because both Windows `postgresql-x64-18` and Docker's `hms-postgres` bind `0.0.0.0:5432`, running `docker exec hms-postgres psql ... -d cake_platform` or connecting from Docker-bridged clients targeting `hms-postgres` fails with `database "cake_platform" does not exist`, and host IPv4 socket precedence on `5432` is ambiguous whenever `hms-postgres` is running.

### 4.3 Safe Recommendation (No External Files Altered)
1. **Recommended (Non-disruptive to CakeStore):** Remap `hms-postgres` host port in `D:\PROJECTS\hospital\hms software\docker-compose.yml` from `"5432:5432"` to `"5435:5432"` (updating that project's local connection string if host tools connect to it), leaving `5432` exclusively for Windows `postgresql-x64-18` (`cake_platform`).
2. **Alternative (CakeStore-local only):** If `hmssoftware` requires host port `5432`, configure CakeStore's local `postgresql-x64-18` (or use `cake-platform-db` on port `5434` from `docker-compose.yml`) and update `DB_URL` in local `backend/.env` accordingly (`jdbc:postgresql://localhost:5434/cake_platform`).

No containers were stopped/deleted, and no external project files or CakeStore database records were altered.

---

## 5. Remaining Limitations

- Only the targeted 8-class backend regression suite (`76` tests) was executed in Phase 2.9.4.1; the full backend test suite was not re-run.
- `hms-postgres` remains running on `0.0.0.0:5432` because it belongs to the separate `hmssoftware` project and was intentionally left untouched per safety rules.

---

## 6. Final Verdict

**PASS** — `DEF-294-01` is fixed and verified (`76/76` backend tests passing, including `GlobalExceptionHandlerTest` `2/2` and `AdminSubscriptionPlanControllerTest` `11/11`), and `DEF-294-02` is fully investigated and documented with safe local remediation options.

# Online Learning Management System (LMS)

[![Java Backend CI](https://github.com/abhiii-codes/Online-Learning-Management-System/actions/workflows/ci.yml/badge.svg)](https://github.com/abhiii-codes/Online-Learning-Management-System/actions/workflows/ci.yml)

A full-stack academic Learning Management System built on a 4-tier Java web architecture (**Jakarta Servlets 6.0 -> Service Layer -> JDBC DAO -> MySQL / H2**) paired with a **React 18 + TypeScript** frontend compiled directly into `src/main/webapp`.

This repository targets 3rd-Semester CSE coursework focused on core OOP principles, direct SQL/JDBC persistence without an external ORM, connection pooling via HikariCP, transactional concurrency control, Servlet filter security, and automated JUnit 5 verification.

---

## Project Team & Review 2 Note

- **Abhinav Kumar Singh** — Project Leader (Review 1 & Review 2 implementation, backend concurrency, security fixes, test suite, CI pipeline, documentation)
- **Akash Yadav** — Team Member *(Unavailable during the Review 2 cycle; all Review 2 fixes, tests, CI workflows, README updates, and slides were completed solo by Abhinav Kumar Singh.)*

---

## Key Capabilities & Engineering Safeguards

- **Role-Based Portals (`STUDENT`, `INSTRUCTOR`, `ADMIN`)**: Abstract `User` domain hierarchy with polymorphic routing and strict server-side role enforcement in `AuthFilter`.
- **Transactional Seat Capacity & Rollbacks**: Course enrollment and quiz submissions run inside `TransactionManager.execute(...)` with atomic SQL updates and bounded retries (up to 3 retries / 4 total attempts with exponential backoff and jitter) for deadlocks (`1213` / `40001`) and pre-commit connection drops (`SQLState 08*`). Lock-wait timeouts (`1205`) and connection failures during `conn.commit()` fail fast without retrying to avoid long request stalls or duplicating ambiguous writes.
- **Fail-Closed Authentication**: `SecurityUtils` validates the session user against the database on every authenticated API request and fails closed with HTTP `503` (logging errors instead of falling back to stale session attributes) when the database is unavailable. The React frontend preserves signed-in state and renders a non-looping recovery banner on `503`.
- **Course Enrollment Enforcement on Lesson Progress**: `LessonServiceImpl.markLessonComplete` checks `EnrollmentDao.findByUserAndCourse()` so only `ACTIVE` or `COMPLETED` students in that course can mark/revisit lessons (blocking unenrolled or `DROPPED` students with HTTP `403`).
- **Environment Profile Isolation**: Demo login cards and quick role-switching endpoints are **disabled by default (`production` profile)**. They unlock only when explicitly enabled via the development profile.
- **Embedded H2 Fallback**: If MySQL is unreachable during local testing or CI runs, `DatabaseConfig` automatically falls back to an in-memory H2 database (`MODE=MySQL`) initialized from the SQL schema and demo seed script.

---

## Requirements

- **JDK 17+** (verified on Eclipse Temurin 17 in CI and JDK 26 targeting `-release 17` locally)
- **Maven 3.9+** (or the included Maven wrapper `./mvnw` / `.\mvnw.cmd`)
- **MySQL 8.0** *(optional for live DB persistence; omit to run automatically on embedded H2)*
- **Node.js 18+/20+ & npm** *(only required if modifying/rebuilding the React TypeScript code in `/frontend`; pre-built bundle assets are already checked into `src/main/webapp`)*

---

## Setup & Run Instructions

### 1. Clone the Repository

```bash
git clone https://github.com/abhiii-codes/Online-Learning-Management-System.git
cd Online-Learning-Management-System
```

### 2. Optional: Configure Live MySQL Database

If you want to connect to a local MySQL 8.0 instance instead of the automatic H2 fallback:

```sql
CREATE DATABASE IF NOT EXISTS lms_db;
```

Then run `database/schema.sql` and `database/seed.sql` (or let `DatabaseConfig` seed initial tables), and configure `src/main/resources/db.properties` or set environment variables:
- `DB_HOST` (default `localhost`)
- `DB_PORT` (default `3306`)
- `DB_NAME` (default `lms_db`)
- `DB_USER` (default `root`)
- `DB_PASSWORD` (reads `db.password` in `db.properties` if env var is unset)

### 3. Run the Application (Embedded Tomcat 10.1 on Port 8080)

Windows (`mvnw.cmd` or `start.bat`):
```powershell
.\mvnw.cmd clean exec:java
```

macOS / Linux:
```bash
./mvnw clean exec:java
```

Then open **http://localhost:8080** in your browser.

---

## Development Profile (`app.profile=dev`) & Demo Credentials

By default, the server starts in the **`production`** profile:
- `GET /api/auth/config` returns `{"devProfile": false, "profile": "production"}`.
- `POST /api/auth/demo-login` rejects requests with **HTTP 403 Forbidden**.
- The React login/landing page hides one-click demo persona cards and omits demo passwords from the compiled JS bundle.

To enable one-click persona switching **locally during development or viva demonstrations**, set `app.profile=dev` (or `APP_PROFILE=dev`):

Windows (PowerShell):
```powershell
.\mvnw.cmd exec:java '-Dapp.profile=dev'
```

macOS / Linux:
```bash
./mvnw exec:java -Dapp.profile=dev
```

> **Security Warning:** Do **not** combine `APP_PROFILE=dev` or `-Dapp.profile=dev` with public tunneling launchers such as `share-online.bat` (`localtunnel`), as doing so exposes demo login and role-switching on a public URL. Default launchers (`start.bat`, `start-lms.bat`, `share-online.bat`) intentionally leave `APP_PROFILE` unset (`production`).

Local demo/seed user emails (`database/seed.sql` / H2 seed):
- **Student:** `student@lms.edu` / `password123`
- **Instructor:** `instructor@lms.edu` / `password123`
- **Admin:** `admin@lms.edu` / `password123`

*(These seed credentials are strictly for local evaluation and development demos—never use them in a real deployment.)*

---

## Running Tests & Coverage

Execute the full JUnit 5 + Mockito automated suite with a plain `mvn test` (or `.\mvnw.cmd test`):

```bash
mvn test
```

> **Test Environment Scope (H2 vs. MySQL):** Both local `mvn test` (when no local MySQL instance is running) and the GitHub Actions workflow execute against the **embedded H2 in-memory database in MySQL compatibility mode (`MODE=MySQL`)**. Passing tests verify Java service logic, transactional rollback/retry behavior, Servlet filter enforcement, and SQL compatibility against H2—not live MySQL server engine behavior.

### Verified Test Suite Results (`54 / 54 Passing`)

| Test Class | Count | Covered Areas |
| :--- | :---: | :--- |
| `CoreJavaOopTest` | 8 | Abstract `User` inheritance hierarchy, encapsulation guards, `Standard` vs. `Weighted` grading strategies, `Comparable`, `LmsException` mapping |
| `JdbcDaoPersistenceTest` | 6 | Direct JDBC `PreparedStatement` queries, user/course CRUD, BCrypt password verification, unique constraint handling |
| `ServiceTransactionTest` | 23 | 20-thread seat capacity concurrency (`0` oversells, zero drift), `ACTIVE`/`COMPLETED` vs. `DROPPED`/unenrolled lesson completion (`403`/`404`/idempotency), deadlock & pre-commit connection retry (`08S01`/`1213`), fail-fast on lock-wait timeout (`1205`) & commit-phase drops, rollback preservation across retries |
| `ServletRequestHandlingTest` | 17 | `AuthFilter` RBAC & path-traversal decode defense, mocked DB outage fail-closed `503`, lesson complete `403` check, default vs. `dev` profile gating on `/api/auth/config` & `/api/auth/demo-login`, quiz DTO security |
| **Total** | **54** | **54 passed, 0 failed, 0 errors, 0 skipped** |

### JaCoCo Code Coverage

`mvn test` generates interactive HTML/CSV/XML coverage reports at `target/site/jacoco/index.html` (`92` analyzed backend classes):
- **Line Coverage:** `49.4%` (`2,031 / 4,113`)
- **Method Coverage:** `57.1%` (`485 / 850`)
- **Branch Coverage:** `30.8%` (`462 / 1,501`)
- **Instruction Coverage:** `45.3%` (`7,872 / 17,370`)

---

## Continuous Integration

The workflow in `.github/workflows/ci.yml` runs on every `push` and `pull_request`:
1. Checks out source with `actions/checkout@v5`.
2. Provisions Eclipse Temurin JDK 17 with `actions/setup-java@v5` and caches `~/.m2`.
3. Runs `mvn test` (executing all 54 tests in embedded H2 mode and collecting JaCoCo reports).
4. Uploads the JaCoCo coverage report artifact via `actions/upload-artifact@v6`.
5. Builds the deployable archive via `mvn package -DskipTests` (`target/online-lms.war`).

---

## Frontend Development (Optional Rebuild)

```bash
cd frontend
npm install
npm run build
```

Vite compiles TypeScript/React assets into `src/main/webapp/`, which embedded Tomcat serves statically at `http://localhost:8080`.

---

## Project Structure

```text
online-lms/
├── .github/workflows/
│   └── ci.yml                       # GitHub Actions CI build & test workflow
├── database/
│   ├── schema.sql                   # Relational schema (14 tables, FKs, constraints)
│   └── seed.sql                     # Initial seed data for local evaluation
├── docs/
│   ├── ARCHITECTURE.md              # Architecture notes
│   ├── Review1_Presentation.*       # Review 1 artifacts
│   └── Review2_Presentation.*       # Review 2 slides (PPTX & PDF, 16:9)
├── frontend/
│   ├── package.json                 # React 18.3, TypeScript 5.6, Vite, Tailwind
│   └── src/                         # Components, AuthContext, api service, config
├── src/
│   ├── main/java/com/lms/
│   │   ├── LmsApplicationLauncher.java  # Embedded Tomcat 10.1 entry point + filter registration
│   │   ├── config/                  # AppContext DI registry, DatabaseConfig (HikariCP + H2 fallback)
│   │   ├── dao/                     # 11 JDBC DAO interfaces & PreparedStatement implementations
│   │   ├── exception/               # LmsException hierarchy mapped cleanly to HTTP status codes
│   │   ├── filter/                  # EncodingFilter, CorsFilter, AuthFilter (fail-closed 503/401/403)
│   │   ├── model/                   # Domain entities & polymorphic User hierarchy
│   │   ├── service/                 # Business logic interfaces, implementations & GradingStrategy
│   │   ├── servlet/                 # 14 Jakarta Servlets + BaseServlet + AppContextListener
│   │   └── util/                    # TransactionManager, SecurityUtils, PasswordUtils, JsonUtils
│   ├── main/resources/              # db.properties & SQL initialization scripts
│   ├── main/webapp/                 # Compiled React static bundle & WEB-INF
│   └── test/java/com/lms/           # 4 JUnit 5 + Mockito test suites (54 tests total)
├── pom.xml                          # Maven dependencies, Tomcat Exec & JaCoCo 0.8.16 plugin
├── mvnw / mvnw.cmd                  # Maven Wrapper executables
└── start.bat / start-lms.bat / share-online.bat
```

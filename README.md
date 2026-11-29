# Online Learning Management System (LMS)

A Java web application built for a 3rd-semester Computer Science & Engineering project using **Jakarta Servlets 6.0**, **direct JDBC**, **HikariCP**, **MySQL 8.x** (with automatic embedded H2 fallback for local testing), and a **React 18 + TypeScript** frontend. The backend follows a layered `Servlet -> Service -> DAO -> Database` architecture without Spring Boot or ORM frameworks.

---

## 1. Project Overview

The platform supports three user roles—**Student**, **Instructor**, and **Administrator**—behind session-based authentication and role authorization filters:

* **Student Workflows:** Browse published courses, enroll with capacity checks, mark lessons complete (guarded by active enrollment verification), submit assignments, take 4-option MCQ quizzes with automated grading, and view course progress.
* **Instructor Workflows:** Create and publish courses, structure modules and lessons, create assignments, grade student submissions using interchangeable `GradingStrategy` implementations (`StandardGradingStrategy`, `WeightedGradingStrategy`), and author quizzes.
* **Administrator Workflows:** View platform statistics, create/manage user accounts, inspect audit logs, and manage runtime system settings.

### Engineering & Security Practices
* **Core Java OOP:** Abstract `User` base class extended by `StudentUser`, `InstructorUser`, and `AdminUser`; polymorphic role methods (`getRoleDashboardUrl()`, `hasAdministrativePrivileges()`); `GradingStrategy` interface; `LmsException` domain exception hierarchy mapped centrally in `BaseServlet`.
* **Direct JDBC Persistence:** 100% parameterized `PreparedStatement` queries, deterministic `try-with-resources` cleanup, and HikariCP connection pooling across 14 relational tables.
* **Fail-Closed Session Validation:** `SecurityUtils` re-validates active user state from the database on protected routes; if a database failure occurs, `AuthFilter` fails closed with `HTTP 503 Service Unavailable` and logs the error rather than trusting cached session state.
* **Bounded Transaction Retry & Rollback:** `TransactionManager` wraps multi-statement operations (`setAutoCommit(false)`, `commit()`, `rollback()`) and applies bounded exponential backoff retries (max 3 retries / 4 total attempts) on transient deadlock (`1213` / `40001`), lock wait timeout (`1205`), and JDBC connection errors (SQLState class `08`), rolling back partial SQL work cleanly between attempts.

---

## 2. Requirements

| Tool / Runtime | Required Version | Notes |
| :--- | :--- | :--- |
| **Java SE JDK** | **17 or higher** | Tested on JDK 17 (`maven.compiler.release=17`). |
| **Apache Maven** | **3.9+** | Optional if using the included Maven Wrapper (`./mvnw` or `mvnw.cmd`). |
| **MySQL Server** | **8.0+** | Optional for local evaluation; if unreachable, `DatabaseConfig` automatically falls back to embedded **H2** in MySQL compatibility mode. |
| **Node.js & npm** | **18+** | Required only if editing and rebuilding the React + TypeScript frontend in `frontend/`. |

---

## 3. Step-by-Step Setup & Run Instructions

### Step 1: Clone the Repository
```bash
git clone https://github.com/abhiii-codes/Online-Learning-Management-System.git
cd Online-Learning-Management-System
```

### Step 2: Configure the Database (Optional for MySQL)
By default, `src/main/resources/db.properties` targets `jdbc:mysql://localhost:3306/lms_db`. You can either:
* Configure `DB_URL`, `DB_USER`, and `DB_PASSWORD` environment variables (or update `src/main/resources/db.properties`) to connect to a local MySQL 8.0+ instance.
* Leave MySQL stopped to run against the zero-configuration **embedded H2 database** fallback (schema `/schema.sql` and development seed data `/seed.sql` load automatically in H2 mode).

### Step 3: Build the Frontend (Optional)
Compiled static frontend assets are already bundled in `src/main/webapp/`. To rebuild from source:
```bash
cd frontend
npm install
npm run build
cd ..
```
*(Outputs assets to `../src/main/webapp` as configured in `frontend/vite.config.ts`.)*

### Step 4: Start the Embedded Tomcat Server
Run with Maven (or `.\mvnw.cmd` on Windows / `./mvnw` on Linux/macOS):
```bash
mvn exec:java
```
On Windows, you can also run `start.bat`.

Once Tomcat 10.1 initializes on port `8080`, open your browser to:
* **Web Application:** `http://localhost:8080/`
* **Public Courses API:** `http://localhost:8080/api/courses`

---

## 4. Development Profile (`dev` Profile)

Demonstration persona cards, one-click role switching (`/api/auth/demo-login`), and demo account shortcuts are **disabled by default** and in `production` configuration (`GET /api/auth/config` returns `"devProfile": false`, and `/api/auth/demo-login` responds with `403 Forbidden`).

To enable demo credentials and quick role switching during local development or evaluation:

* **Via Maven system property:**
  ```bash
  mvn exec:java -Dapp.profile=dev
  ```
* **Via environment variable:**
  * **Windows (PowerShell):**
    ```powershell
    $env:APP_PROFILE="dev"
    .\mvnw.cmd exec:java
    ```
  * **Linux / macOS:**
    ```bash
    APP_PROFILE=dev ./mvnw exec:java
    ```

Seeded accounts loaded in H2 / explicit `DB_SEED_ENABLED=true` mode (default password `password123` for standard `/api/auth/login`):
* **Admin:** `admin@lms.edu` (Mukesh Kumar)
* **Instructor:** `aditya@lms.edu` (Prof. Aditya Awasthi)
* **Student:** `abhinav@student.lms.edu` (Abhinav Singh)

---

## 5. How to Run Tests

All automated JUnit 5 and Mockito tests run standalone against the embedded H2 database—no external MySQL server is required:

```bash
mvn test
```
Or using the Maven Wrapper:
```bash
# Windows
.\mvnw.cmd test

# Linux / macOS
./mvnw test
```

### Automated Test Suites (48 Tests Total)
* `CoreJavaOopTest` (8 tests): Inheritance hierarchy (`User` subclasses), encapsulation validation, polymorphic `GradingStrategy` implementations, `Comparable`, and `LmsException` behavior.
* `JdbcDaoPersistenceTest` (6 tests): `PreparedStatement` persistence, user/course CRUD, password hash verification, and unique constraint checks.
* `ServiceTransactionTest` (17 tests): ACID commit/rollback semantics, 20-thread concurrency capacity control (0 oversells), un-enrolled lesson completion rejection (`ForbiddenException`), and bounded retry handling with rollback guarantees on transient deadlock (`1213`) and connection (`08S01` / `08006`) errors.
* `ServletRequestHandlingTest` (17 tests): Servlet JSON dispatching, fail-closed `HTTP 503` session check on database outage, `403 Forbidden` guards on un-enrolled lesson completion and non-dev `/api/auth/demo-login`, environment profile `/api/auth/config` gating, and rate limiting.

### Code Coverage (JaCoCo)
Running `mvn test` automatically instruments bytecode via `jacoco-maven-plugin` (`0.8.16`) and generates an HTML/XML coverage report at `target/site/jacoco/index.html` (overall measured coverage across 92 backend classes: **48.8% line coverage**, **56.6% method coverage**).

---

## 6. Continuous Integration

A GitHub Actions workflow at `.github/workflows/ci.yml` automatically sets up JDK 17 (Temurin), runs `mvn test`, uploads the generated JaCoCo coverage report artifact (`jacoco-coverage-report`), and packages the deployable `.war` file (`mvn package -DskipTests`) on every push and pull request.

---

## 7. Project Structure

```text
online-lms/
|-- .github/
|   `-- workflows/ci.yml              # GitHub Actions backend CI (JDK 17, mvn test, package)
|-- pom.xml                           # Maven project descriptor (Jakarta Servlet 6, Tomcat 10.1, HikariCP)
|-- mvnw / mvnw.cmd                   # Maven Wrapper scripts
|-- start.bat                         # Windows launcher script
|-- database/
|   |-- schema.sql                    # 14 normalized tables, constraints, and indexes
|   `-- seed.sql                      # Development seed users, courses, lessons, quizzes
|-- docs/
|   |-- ARCHITECTURE.md               # Architecture documentation
|   |-- DATABASE_ERD.md               # Database schema and relationships
|   |-- SETUP_GUIDE.md                # Environment setup notes
|   |-- Review1_Presentation.*        # Review 1 slide deck
|   `-- Review2_Presentation.*        # Review 2 code quality & testing slide deck
|-- frontend/
|   |-- src/
|   |   |-- components/               # React components (Student, Instructor, Admin, AuthModal)
|   |   |-- context/                  # AuthContext (profile-aware session & auth state)
|   |   `-- services/api.ts           # Fetch API client for Servlet REST endpoints
|   |-- package.json                  # React 18.3, TypeScript 5.6, Vite 5.4, Tailwind 3.4
|   `-- vite.config.ts                # Builds static assets into ../src/main/webapp
`-- src/
    |-- main/
    |   |-- java/com/lms/
    |   |   |-- LmsApplicationLauncher.java  # Embedded Tomcat 10.1 entry point
    |   |   |-- config/               # AppContext, DatabaseConfig (HikariCP + H2 fallback)
    |   |   |-- dao/ & dao/impl/      # 11 DAO interfaces & JDBC PreparedStatement implementations
    |   |   |-- dto/                  # Data transfer objects & ApiResponse<T>
    |   |   |-- exception/            # LmsException hierarchy
    |   |   |-- filter/               # AuthFilter (fail-closed 503 + RBAC), CorsFilter, EncodingFilter
    |   |   |-- model/                # User hierarchy, Course, Module, Lesson, Quiz, etc.
    |   |   |-- service/ & service/impl/ # Business logic & GradingStrategy implementations
    |   |   |-- servlet/              # BaseServlet & 14 endpoint Jakarta Servlets
    |   |   `-- util/                 # SecurityUtils, TransactionManager, PasswordUtils, JsonUtils
    |   |-- resources/                # db.properties, schema.sql, seed.sql
    |   `-- webapp/                   # Compiled React static bundle served by Tomcat
    `-- test/java/com/lms/            # JUnit 5 & Mockito test suites (48 tests)
```

---

## 8. Team & Course Context

* **Team:** Abhinav Kumar Singh (Leader), Akash Yadav (Member)
* **Academic Context:** 3rd-Semester CSE Java Web Application Project (Review 2)

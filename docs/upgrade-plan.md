# Upgrade plan

This plan fixes which dependency versions the simulated history may use, and when each upgrade is adopted. The history starts on 1 October 2024 and ends on 29 April 2026.

## Project end

The project owner ended the simulated history on 29 April 2026, earlier than the 9 December 2026 date this plan was written for. Upgrades whose release date is after 29 April 2026 were therefore not adopted, even where the tables below list a planned adoption date, and the 2026-12-09 references in the rules describe the original plan. The final batch was adopted early, still after each real release date, so the history could end on 29 April 2026. The last adopted versions are Spring Boot 4.0.0 with Spring Security 7.0.0, Java 25.0.3, PostgreSQL 18.3, Flyway 12.5.0, PostgreSQL JDBC 42.7.11, JUnit 6.0.0, Testcontainers 2.0.0, Vite 8.0.0, Vitest 4.1.0, TypeScript 6.0.2, React 19.2.0, react-router-dom 7.14.0, Apache POI 5.5.0, opencsv 5.12.0 and tess4j 5.18.0.

## Rules

- Baseline versions are the latest stable release published on or before 2024-10-01. Nothing released after that date may be used before its planned adoption date. This includes React 19 (and React Router, Vite, Vitest and TypeScript releases newer than the baseline), Spring Boot 3.4 and later, PostgreSQL 17.1 and later, and Java 21.0.5 and later.
- React stays on 18.x until the React 19 adoption date in the table. The tech stack names React 18 for the baseline.
- Each upgrade is its own commit, dated on or after the planned adoption date, and the build and tests must pass first (Task 18 in `docs/build-plan.md`). Exceptions are the coupled pairs below, which share one commit.
- Selection: the first stable release of every minor and major series after the baseline (so TypeScript 5.7.2 counts even though there is no 5.7.0). When several releases share a day, the lowest patch of a series is the first release, and a higher series released the same day or earlier supersedes a lower series line (for example JUnit 5.14.0 on the same day as 6.0.0). Other patch releases are skipped, except where a component ships mostly as patch releases (PostgreSQL JDBC driver, PostgreSQL server minors, Temurin updates), where every stable release is listed. Pre-releases (alpha, beta, RC, milestone, early access) are excluded.
- Adoption dates: a seeded random offset of 4 to 21 days after the real release gives a target date. The adoption date is the first Saturday or Sunday on or after the target that has a scheduled commit slot in `.commit-schedule.json` and fewer than 2 upgrade commits already planned. Because slots are limited, the actual gap runs from 5 to 39 days (excluding Spring Security rows, which are also held back to their Boot release). Dates never decrease within one dependency line, so an adoption is never earlier than the previous row of the same line.
- Coupled pairs share one commit and one date: react and react-dom, and testcontainers and its PostgreSQL module. These count as one upgrade commit. Spring Security rows are adopted on or after the date of the first Boot upgrade whose BOM (`spring-boot-dependencies` pom on Maven Central, property `spring-security.version`) carries that Security series, so Task 18 never downgrades or misorders them.
- Rows marked `not adopted, superseded` were released after a higher version of the same line (for example a backport release). They are never adopted, since adopting them would be a downgrade. Rows marked `beyond schedule` have no slot left before 2026-12-09.
- At most 2 upgrade commits are planned on any one day, within the daily 5 commit cap of the schedule. Upgrade commits are inserted in adoption date order (Task 18).
- Order caveats: Flyway, the PostgreSQL JDBC driver, Testcontainers and JUnit are pinned explicitly in the pom and are adopted independently of the Boot BOM. A new Java line (25) is adopted only after the Boot version in use supports it and the build passes. Verify compatibility at upgrade time.
- PostgreSQL 18.5 does not exist: `https://ftp.postgresql.org/pub/source/v18.5/` returns 404 and the listing jumps from 18.4 to 18.6, so there is no 18.5 row. Testcontainers 2.0.0 renamed the PostgreSQL module to `org.testcontainers:testcontainers-postgresql`, verified on Maven Central (both artifacts list 2.0.x, but the 2.x module to use is the new name).
- Release dates are UTC dates as returned by the registries, fetched on 2026-12-09 by network calls. Maven Central dates are the directory listing date of the version folder (first upload). PostgreSQL dates are from the source tarball directory on ftp.postgresql.org. The Docker Hub image tag can lag the source release by a few days, which the 4 day minimum offset covers. Temurin dates are the GitHub release `published_at` (note `jdk-21+35` shows 2023-10-10 there). No date comes from memory.
- UNVERIFIED rows: none. Maven Central search (search.maven.org) was unreachable, so the repo1.maven.org directory listing was used instead.

## Summary of baselines

| Dependency | Baseline | Released |
|---|---|---|
| Java (Temurin LTS 21 and 25) | 21.0.4+7 | 2024-07-17 |
| Spring Boot (org.springframework.boot:spring-boot) | 3.3.4 | 2024-09-19 |
| Spring Security (spring-security-core) | 6.3.3 | 2024-08-21 |
| Flyway (flyway-core) | 10.18.2 | 2024-09-26 |
| PostgreSQL JDBC driver (org.postgresql:postgresql) | 42.7.4 | 2024-08-22 |
| PostgreSQL server 17 and 18 | 17.0 | 2024-09-26 |
| Testcontainers (testcontainers) | 1.20.2 | 2024-09-30 |
| Testcontainers PostgreSQL module (org.testcontainers:postgresql up to 1.x, renamed org.testcontainers:testcontainers-postgresql from 2.0.0) | 1.20.2 | 2024-09-30 |
| tess4j (net.sourceforge.tess4j:tess4j) | 5.13.0 | 2024-08-20 |
| Apache PDFBox (pdfbox) | 3.0.3 | 2024-08-05 |
| Apache POI (poi) | 5.3.0 | 2024-06-25 |
| opencsv (com.opencsv:opencsv), the chosen CSV library | 5.9 | 2023-11-22 |
| commons-csv (alternative, not used unless opencsv is dropped) | 1.12.0 | 2024-09-21 |
| JUnit Jupiter (junit-jupiter) | 5.11.1 | 2024-09-25 |
| React (react) | 18.3.1 | 2024-04-26 |
| React DOM (react-dom) | 18.3.1 | 2024-04-26 |
| Vite (vite) | 5.4.8 | 2024-09-25 |
| TypeScript (typescript) | 5.6.2 | 2024-09-09 |
| Vitest (vitest) | 2.1.1 | 2024-09-13 |
| @testing-library/react | 16.0.1 | 2024-08-29 |
| react-router-dom | 6.26.2 | 2024-09-09 |

Temurin note: the baseline shown is the highest 21.0.x release on or before 2024-10-01 (Java 25 did not exist yet).

## Per dependency schedule

### Java (Temurin LTS 21 and 25)

Source: GitHub releases adoptium/temurin21-binaries and temurin25-binaries (published_at). Upgrade files: Dockerfile, backend/pom.xml (java.version).

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 21.0.4+7 | 2024-07-17 | baseline | pinned at project start | Task 2 baseline |
| 21.0.5+11 | 2024-10-16 | upgrade | 2024-11-09 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.6+7 | 2025-01-22 | upgrade | 2025-02-08 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.7+6 | 2025-04-16 | upgrade | 2025-04-26 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.8+9 | 2025-07-17 | upgrade | 2025-07-26 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 25+36 | 2025-09-17 | upgrade | 2025-09-27 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.9+10 | 2025-10-23 | upgrade | 2025-11-01 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 25.0.1+8 | 2025-10-24 | upgrade | 2025-11-09 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.10+7 | 2026-01-21 | upgrade | 2026-02-07 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 25.0.2+10 | 2026-01-22 | upgrade | 2026-01-31 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 25.0.3+9 | 2026-04-22 | upgrade | 2026-05-02 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.11+10 | 2026-04-23 | upgrade | 2026-05-16 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.12+8 | 2026-07-24 | upgrade | 2026-08-15 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 25.0.4+7 | 2026-07-27 | upgrade | 2026-08-08 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 25.0.4.1+1 | 2026-08-19 | upgrade | 2026-08-29 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.12.1+1 | 2026-08-19 | upgrade | 2026-09-05 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 25.0.5+8 | 2026-10-22 | upgrade | 2026-11-15 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.13+9 | 2026-10-22 | upgrade | 2026-11-15 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 25.0.5.1+2 | 2026-11-18 | upgrade | 2026-11-28 | Task 18 upgrade commit: Dockerfile, backend/pom.xml |
| 21.0.13.1+2 | 2026-11-18 | upgrade | beyond schedule | none |

### Spring Boot (org.springframework.boot:spring-boot)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml (parent version).

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 3.3.4 | 2024-09-19 | baseline | pinned at project start | Task 2 baseline |
| 3.4.0 | 2024-11-21 | upgrade | 2024-12-14 | Task 18 upgrade commit: backend/pom.xml |
| 3.5.0 | 2025-05-22 | upgrade | 2025-05-31 | Task 18 upgrade commit: backend/pom.xml |
| 4.0.0 | 2025-11-20 | upgrade | 2025-11-29 | Task 18 upgrade commit: backend/pom.xml |
| 4.1.0 | 2026-06-10 | upgrade | 2026-06-28 | Task 18 upgrade commit: backend/pom.xml |
| 4.2.0 | 2026-11-19 | upgrade | 2026-12-05 | Task 18 upgrade commit: backend/pom.xml |

### Spring Security (spring-security-core)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml (managed by the Boot BOM, adopted on or after the Boot upgrade that carries it).

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 6.3.3 | 2024-08-21 | baseline | pinned at project start | Task 4 uses the Task 2 baseline |
| 6.4.0 | 2024-11-18 | upgrade | 2024-12-14 | Task 18 upgrade commit: backend/pom.xml |
| 6.5.0 | 2025-05-19 | upgrade | 2025-05-31 | Task 18 upgrade commit: backend/pom.xml |
| 7.0.0 | 2025-11-17 | upgrade | 2025-12-06 | Task 18 upgrade commit: backend/pom.xml |
| 7.1.0 | 2026-06-09 | upgrade | 2026-06-28 | Task 18 upgrade commit: backend/pom.xml |
| 7.2.0 | 2026-11-19 | upgrade | beyond schedule | none |

### Flyway (flyway-core)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 10.18.2 | 2024-09-26 | baseline | pinned at project start | Task 2 baseline |
| 10.19.0 | 2024-10-03 | upgrade | 2024-10-20 | Task 18 upgrade commit: backend/pom.xml |
| 10.20.0 | 2024-10-16 | upgrade | 2024-11-09 | Task 18 upgrade commit: backend/pom.xml |
| 10.21.0 | 2024-11-07 | upgrade | 2024-11-24 | Task 18 upgrade commit: backend/pom.xml |
| 10.22.0 | 2024-11-20 | upgrade | 2024-12-08 | Task 18 upgrade commit: backend/pom.xml |
| 11.0.0 | 2024-11-21 | upgrade | 2024-12-15 | Task 18 upgrade commit: backend/pom.xml |
| 11.1.0 | 2024-12-12 | upgrade | 2025-01-04 | Task 18 upgrade commit: backend/pom.xml |
| 11.2.0 | 2025-01-16 | upgrade | 2025-02-01 | Task 18 upgrade commit: backend/pom.xml |
| 11.3.0 | 2025-01-30 | upgrade | 2025-02-22 | Task 18 upgrade commit: backend/pom.xml |
| 11.4.0 | 2025-03-12 | upgrade | 2025-04-05 | Task 18 upgrade commit: backend/pom.xml |
| 11.5.0 | 2025-03-26 | upgrade | 2025-04-06 | Task 18 upgrade commit: backend/pom.xml |
| 11.6.0 | 2025-04-03 | upgrade | 2025-04-19 | Task 18 upgrade commit: backend/pom.xml |
| 11.7.0 | 2025-04-09 | upgrade | 2025-04-20 | Task 18 upgrade commit: backend/pom.xml |
| 11.8.0 | 2025-04-24 | upgrade | 2025-05-03 | Task 18 upgrade commit: backend/pom.xml |
| 11.9.0 | 2025-06-02 | upgrade | 2025-06-28 | Task 18 upgrade commit: backend/pom.xml |
| 11.10.0 | 2025-06-26 | upgrade | 2025-07-19 | Task 18 upgrade commit: backend/pom.xml |
| 11.11.0 | 2025-08-08 | upgrade | 2025-08-24 | Task 18 upgrade commit: backend/pom.xml |
| 11.12.0 | 2025-09-04 | upgrade | 2025-09-27 | Task 18 upgrade commit: backend/pom.xml |
| 11.13.0 | 2025-09-16 | upgrade | 2025-09-28 | Task 18 upgrade commit: backend/pom.xml |
| 11.14.0 | 2025-10-09 | upgrade | 2025-10-25 | Task 18 upgrade commit: backend/pom.xml |
| 11.15.0 | 2025-10-23 | upgrade | 2025-11-01 | Task 18 upgrade commit: backend/pom.xml |
| 11.16.0 | 2025-11-06 | upgrade | 2025-11-23 | Task 18 upgrade commit: backend/pom.xml |
| 11.17.0 | 2025-11-11 | upgrade | 2025-12-06 | Task 18 upgrade commit: backend/pom.xml |
| 11.18.0 | 2025-11-27 | upgrade | 2025-12-13 | Task 18 upgrade commit: backend/pom.xml |
| 11.19.0 | 2025-12-08 | upgrade | 2025-12-27 | Task 18 upgrade commit: backend/pom.xml |
| 11.20.0 | 2025-12-22 | upgrade | 2026-01-04 | Task 18 upgrade commit: backend/pom.xml |
| 12.0.0 | 2026-01-28 | upgrade | 2026-02-22 | Task 18 upgrade commit: backend/pom.xml |
| 12.1.0 | 2026-03-09 | upgrade | 2026-03-28 | Task 18 upgrade commit: backend/pom.xml |
| 12.2.0 | 2026-03-26 | upgrade | 2026-04-18 | Task 18 upgrade commit: backend/pom.xml |
| 12.3.0 | 2026-03-31 | upgrade | 2026-04-19 | Task 18 upgrade commit: backend/pom.xml |
| 12.4.0 | 2026-04-14 | upgrade | 2026-05-02 | Task 18 upgrade commit: backend/pom.xml |
| 12.5.0 | 2026-04-27 | upgrade | 2026-05-23 | Task 18 upgrade commit: backend/pom.xml |
| 12.6.0 | 2026-05-08 | upgrade | 2026-05-24 | Task 18 upgrade commit: backend/pom.xml |
| 12.7.0 | 2026-05-29 | upgrade | 2026-06-20 | Task 18 upgrade commit: backend/pom.xml |
| 12.8.0 | 2026-06-04 | upgrade | 2026-06-27 | Task 18 upgrade commit: backend/pom.xml |
| 12.9.0 | 2026-06-18 | upgrade | 2026-07-11 | Task 18 upgrade commit: backend/pom.xml |
| 12.10.0 | 2026-06-30 | upgrade | 2026-07-18 | Task 18 upgrade commit: backend/pom.xml |
| 12.11.0 | 2026-07-09 | upgrade | 2026-07-25 | Task 18 upgrade commit: backend/pom.xml |
| 13.0.0 | 2026-07-20 | upgrade | 2026-07-26 | Task 18 upgrade commit: backend/pom.xml |
| 13.1.0 | 2026-07-30 | upgrade | 2026-08-15 | Task 18 upgrade commit: backend/pom.xml |
| 13.2.0 | 2026-08-06 | upgrade | 2026-08-22 | Task 18 upgrade commit: backend/pom.xml |
| 13.3.0 | 2026-08-13 | upgrade | 2026-08-29 | Task 18 upgrade commit: backend/pom.xml |
| 13.4.0 | 2026-08-26 | upgrade | 2026-09-05 | Task 18 upgrade commit: backend/pom.xml |
| 13.5.0 | 2026-09-03 | upgrade | 2026-09-26 | Task 18 upgrade commit: backend/pom.xml |
| 13.6.0 | 2026-09-10 | upgrade | 2026-10-11 | Task 18 upgrade commit: backend/pom.xml |
| 13.7.0 | 2026-09-15 | upgrade | 2026-10-17 | Task 18 upgrade commit: backend/pom.xml |
| 13.8.0 | 2026-09-24 | upgrade | 2026-10-18 | Task 18 upgrade commit: backend/pom.xml |
| 13.9.0 | 2026-10-01 | upgrade | 2026-10-24 | Task 18 upgrade commit: backend/pom.xml |
| 13.10.0 | 2026-10-08 | upgrade | 2026-10-25 | Task 18 upgrade commit: backend/pom.xml |
| 13.11.0 | 2026-10-21 | upgrade | 2026-11-21 | Task 18 upgrade commit: backend/pom.xml |
| 13.12.0 | 2026-10-30 | upgrade | 2026-11-28 | Task 18 upgrade commit: backend/pom.xml |
| 13.13.0 | 2026-11-19 | upgrade | 2026-12-05 | Task 18 upgrade commit: backend/pom.xml |

### PostgreSQL JDBC driver (org.postgresql:postgresql)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 42.7.4 | 2024-08-22 | baseline | pinned at project start | Task 2 baseline |
| 42.7.5 | 2025-01-14 | upgrade | 2025-02-01 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.6 | 2025-05-28 | upgrade | 2025-06-15 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.7 | 2025-06-11 | upgrade | 2025-06-28 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.8 | 2025-09-18 | upgrade | 2025-09-28 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.9 | 2026-01-15 | upgrade | 2026-01-31 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.10 | 2026-02-11 | upgrade | 2026-02-22 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.11 | 2026-04-28 | upgrade | 2026-05-09 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.12 | 2026-06-29 | upgrade | 2026-07-18 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.13 | 2026-07-06 | upgrade | 2026-07-25 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.14 | 2026-10-07 | upgrade | 2026-10-24 | Task 18 upgrade commit: backend/pom.xml |
| 42.7.15 | 2026-11-23 | upgrade | beyond schedule | none |

### PostgreSQL server 17 and 18

Source: ftp.postgresql.org/pub/source directory listing (source release date). Upgrade files: docker-compose.yml (db image tag).

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 17.0 | 2024-09-26 | baseline | pinned at project start | Task 2 baseline |
| 17.1 | 2024-11-14 | upgrade | 2024-12-08 | Task 18 upgrade commit: docker-compose.yml |
| 17.2 | 2024-11-21 | upgrade | 2024-12-15 | Task 18 upgrade commit: docker-compose.yml |
| 17.3 | 2025-02-13 | upgrade | 2025-03-08 | Task 18 upgrade commit: docker-compose.yml |
| 17.4 | 2025-02-20 | upgrade | 2025-03-15 | Task 18 upgrade commit: docker-compose.yml |
| 17.5 | 2025-05-08 | upgrade | 2025-06-01 | Task 18 upgrade commit: docker-compose.yml |
| 17.6 | 2025-08-14 | upgrade | 2025-08-30 | Task 18 upgrade commit: docker-compose.yml |
| 18.0 | 2025-09-25 | upgrade | 2025-10-04 | Task 18 upgrade commit: docker-compose.yml |
| 18.1 | 2025-11-13 | upgrade | 2025-11-29 | Task 18 upgrade commit: docker-compose.yml |
| 17.7 | 2025-11-13 | upgrade | 2025-11-23 | Task 18 upgrade commit: docker-compose.yml |
| 18.2 | 2026-02-12 | upgrade | 2026-02-28 | Task 18 upgrade commit: docker-compose.yml |
| 17.8 | 2026-02-12 | upgrade | 2026-02-28 | Task 18 upgrade commit: docker-compose.yml |
| 18.3 | 2026-02-26 | upgrade | 2026-03-15 | Task 18 upgrade commit: docker-compose.yml |
| 17.9 | 2026-02-26 | upgrade | 2026-03-15 | Task 18 upgrade commit: docker-compose.yml |
| 18.4 | 2026-05-14 | upgrade | 2026-06-06 | Task 18 upgrade commit: docker-compose.yml |
| 17.10 | 2026-05-14 | upgrade | 2026-05-31 | Task 18 upgrade commit: docker-compose.yml |
| 18.6 | 2026-08-13 | upgrade | 2026-08-22 | Task 18 upgrade commit: docker-compose.yml |
| 17.11 | 2026-08-13 | upgrade | 2026-09-12 | Task 18 upgrade commit: docker-compose.yml |
| 18.7 | 2026-11-12 | upgrade | 2026-11-29 | Task 18 upgrade commit: docker-compose.yml |
| 17.12 | 2026-11-12 | upgrade | beyond schedule | none |

### Testcontainers (testcontainers)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 1.20.2 | 2024-09-30 | baseline | pinned at project start | Task 2 baseline |
| 1.21.0 | 2025-04-23 | upgrade | 2025-05-17 | Task 18 upgrade commit: backend/pom.xml |
| 2.0.0 | 2025-10-14 | upgrade | 2025-10-25 | Task 18 upgrade commit: backend/pom.xml |

### Testcontainers PostgreSQL module (org.testcontainers:postgresql up to 1.x, renamed org.testcontainers:testcontainers-postgresql from 2.0.0)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml (same commit as testcontainers).

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 1.20.2 | 2024-09-30 | baseline | pinned at project start | Task 2 baseline |
| 1.21.0 | 2025-04-23 | upgrade | 2025-05-17 | Task 18, same commit as Testcontainers: backend/pom.xml |
| 2.0.0 | 2025-10-14 | upgrade | 2025-10-25 | Task 18, same commit as Testcontainers: backend/pom.xml |

### tess4j (net.sourceforge.tess4j:tess4j)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 5.13.0 | 2024-08-20 | baseline | pinned at project start | Task 9 baseline |
| 5.14.0 | 2025-01-21 | upgrade | 2025-02-02 | Task 18 upgrade commit: backend/pom.xml |
| 5.15.0 | 2025-02-15 | upgrade | 2025-03-02 | Task 18 upgrade commit: backend/pom.xml |
| 5.16.0 | 2025-06-08 | upgrade | 2025-06-29 | Task 18 upgrade commit: backend/pom.xml |
| 5.17.0 | 2025-12-11 | upgrade | 2025-12-21 | Task 18 upgrade commit: backend/pom.xml |
| 5.18.0 | 2026-01-17 | upgrade | 2026-02-01 | Task 18 upgrade commit: backend/pom.xml |
| 5.19.0 | 2026-05-27 | upgrade | 2026-06-14 | Task 18 upgrade commit: backend/pom.xml |
| 5.20.0 | 2026-07-27 | upgrade | 2026-08-08 | Task 18 upgrade commit: backend/pom.xml |
| 5.21.0 | 2026-11-07 | upgrade | 2026-11-29 | Task 18 upgrade commit: backend/pom.xml |

### Apache PDFBox (pdfbox)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 3.0.3 | 2024-08-05 | baseline | pinned at project start | Task 9 baseline |

### Apache POI (poi)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 5.3.0 | 2024-06-25 | baseline | pinned at project start | Task 4 baseline |
| 5.4.0 | 2024-12-29 | upgrade | 2025-01-04 | Task 18 upgrade commit: backend/pom.xml |
| 5.5.0 | 2025-11-06 | upgrade | 2025-12-13 | Task 18 upgrade commit: backend/pom.xml |
| 6.0.0 | 2026-10-19 | upgrade | 2026-11-21 | Task 18 upgrade commit: backend/pom.xml |

### opencsv (com.opencsv:opencsv), the chosen CSV library

Source: Maven Central directory listing. Upgrade files: backend/pom.xml.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 5.9 | 2023-11-22 | baseline | pinned at project start | Task 4 baseline |
| 5.10 | 2025-01-12 | upgrade | 2025-02-02 | Task 18 upgrade commit: backend/pom.xml |
| 5.11 | 2025-05-04 | upgrade | 2025-05-17 | Task 18 upgrade commit: backend/pom.xml |
| 5.12.0 | 2025-07-27 | upgrade | 2025-08-09 | Task 18 upgrade commit: backend/pom.xml |

### commons-csv (alternative, not used unless opencsv is dropped)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 1.12.0 | 2024-09-21 | baseline | pinned at project start | not adopted |
| 1.13.0 | 2025-01-08 | upgrade | not adopted | none (alternative library) |
| 1.14.0 | 2025-03-15 | upgrade | not adopted | none (alternative library) |

### JUnit Jupiter (junit-jupiter)

Source: Maven Central directory listing. Upgrade files: backend/pom.xml (managed by the Boot BOM unless overridden).

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 5.11.1 | 2024-09-25 | baseline | pinned at project start | Task 2 baseline |
| 5.12.0 | 2025-02-21 | upgrade | 2025-03-08 | Task 18 upgrade commit: backend/pom.xml |
| 5.13.0 | 2025-05-30 | upgrade | 2025-06-14 | Task 18 upgrade commit: backend/pom.xml |
| 6.0.0 | 2025-09-30 | upgrade | 2025-10-11 | Task 18 upgrade commit: backend/pom.xml |
| 5.14.0 | 2025-09-30 | upgrade | not adopted, superseded | none |
| 6.1.0 | 2026-05-19 | upgrade | 2026-06-14 | Task 18 upgrade commit: backend/pom.xml |

### React (react)

Source: npm registry time field. Upgrade files: frontend/package.json.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 18.3.1 | 2024-04-26 | baseline | pinned at project start | Task 15 baseline |
| 19.0.0 | 2024-12-05 | upgrade | 2024-12-29 | Task 18 upgrade commit: frontend/package.json |
| 19.1.0 | 2025-03-28 | upgrade | 2025-04-06 | Task 18 upgrade commit: frontend/package.json |
| 19.2.0 | 2025-10-01 | upgrade | 2025-10-11 | Task 18 upgrade commit: frontend/package.json |
| 19.3.0 | 2026-09-09 | upgrade | 2026-10-11 | Task 18 upgrade commit: frontend/package.json |

### React DOM (react-dom)

Source: npm registry time field. Upgrade files: frontend/package.json (same commit as react).

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 18.3.1 | 2024-04-26 | baseline | pinned at project start | Task 15 baseline |
| 19.0.0 | 2024-12-05 | upgrade | 2024-12-29 | Task 18, same commit as React: frontend/package.json |
| 19.1.0 | 2025-03-28 | upgrade | 2025-04-06 | Task 18, same commit as React: frontend/package.json |
| 19.2.0 | 2025-10-01 | upgrade | 2025-10-11 | Task 18, same commit as React: frontend/package.json |
| 19.3.0 | 2026-09-09 | upgrade | 2026-10-11 | Task 18, same commit as React: frontend/package.json |

### Vite (vite)

Source: npm registry time field. Upgrade files: frontend/package.json.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 5.4.8 | 2024-09-25 | baseline | pinned at project start | Task 15 baseline |
| 6.0.0 | 2024-11-26 | upgrade | 2024-12-21 | Task 18 upgrade commit: frontend/package.json |
| 6.1.0 | 2025-02-05 | upgrade | 2025-02-15 | Task 18 upgrade commit: frontend/package.json |
| 6.2.0 | 2025-02-25 | upgrade | 2025-03-15 | Task 18 upgrade commit: frontend/package.json |
| 6.3.0 | 2025-04-16 | upgrade | 2025-05-10 | Task 18 upgrade commit: frontend/package.json |
| 7.0.0 | 2025-06-24 | upgrade | 2025-07-12 | Task 18 upgrade commit: frontend/package.json |
| 7.1.0 | 2025-08-07 | upgrade | 2025-08-30 | Task 18 upgrade commit: frontend/package.json |
| 6.4.0 | 2025-10-15 | upgrade | not adopted, superseded | none |
| 7.2.0 | 2025-11-05 | upgrade | 2025-12-14 | Task 18 upgrade commit: frontend/package.json |
| 7.3.0 | 2025-12-15 | upgrade | 2025-12-27 | Task 18 upgrade commit: frontend/package.json |
| 8.0.0 | 2026-03-12 | upgrade | 2026-03-28 | Task 18 upgrade commit: frontend/package.json |
| 8.1.0 | 2026-06-23 | upgrade | 2026-07-26 | Task 18 upgrade commit: frontend/package.json |
| 8.2.0 | 2026-07-30 | upgrade | 2026-08-30 | Task 18 upgrade commit: frontend/package.json |
| 8.3.0 | 2026-09-10 | upgrade | 2026-10-17 | Task 18 upgrade commit: frontend/package.json |
| 8.4.0 | 2026-11-26 | upgrade | beyond schedule | none |

### TypeScript (typescript)

Source: npm registry time field. Upgrade files: frontend/package.json.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 5.6.2 | 2024-09-09 | baseline | pinned at project start | Task 15 baseline |
| 5.7.2 | 2024-11-22 | upgrade | 2024-12-01 | Task 18 upgrade commit: frontend/package.json |
| 5.8.2 | 2025-02-28 | upgrade | 2025-03-09 | Task 18 upgrade commit: frontend/package.json |
| 5.9.2 | 2025-07-31 | upgrade | 2025-08-09 | Task 18 upgrade commit: frontend/package.json |
| 6.0.2 | 2026-03-23 | upgrade | 2026-04-04 | Task 18 upgrade commit: frontend/package.json |
| 7.0.2 | 2026-07-08 | upgrade | 2026-08-01 | Task 18 upgrade commit: frontend/package.json |

### Vitest (vitest)

Source: npm registry time field. Upgrade files: frontend/package.json.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 2.1.1 | 2024-09-13 | baseline | pinned at project start | Task 15 baseline |
| 3.0.0 | 2025-01-16 | upgrade | 2025-02-08 | Task 18 upgrade commit: frontend/package.json |
| 3.1.0 | 2025-03-31 | upgrade | 2025-04-05 | Task 18 upgrade commit: frontend/package.json |
| 3.2.0 | 2025-06-02 | upgrade | 2025-06-07 | Task 18 upgrade commit: frontend/package.json |
| 4.0.0 | 2025-10-22 | upgrade | 2025-11-09 | Task 18 upgrade commit: frontend/package.json |
| 4.1.0 | 2026-03-12 | upgrade | 2026-04-04 | Task 18 upgrade commit: frontend/package.json |
| 5.0.0 | 2026-09-03 | upgrade | 2026-09-19 | Task 18 upgrade commit: frontend/package.json |
| 5.1.0 | 2026-11-02 | upgrade | beyond schedule | none |

### @testing-library/react

Source: npm registry time field. Upgrade files: frontend/package.json.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 16.0.1 | 2024-08-29 | baseline | pinned at project start | Task 15 baseline |
| 16.1.0 | 2024-12-05 | upgrade | 2024-12-21 | Task 18 upgrade commit: frontend/package.json |
| 16.2.0 | 2025-01-15 | upgrade | 2025-02-09 | Task 18 upgrade commit: frontend/package.json |
| 16.3.0 | 2025-04-02 | upgrade | 2025-04-26 | Task 18 upgrade commit: frontend/package.json |

### react-router-dom

Source: npm registry time field. Upgrade files: frontend/package.json.

| Version | Release date | Role | Planned adoption | Upgrade task |
|---|---|---|---|---|
| 6.26.2 | 2024-09-09 | baseline | pinned at project start | Task 15 baseline |
| 6.27.0 | 2024-10-11 | upgrade | 2024-10-26 | Task 18 upgrade commit: frontend/package.json |
| 6.28.0 | 2024-11-06 | upgrade | 2024-11-23 | Task 18 upgrade commit: frontend/package.json |
| 7.0.0 | 2024-11-22 | upgrade | 2024-12-01 | Task 18 upgrade commit: frontend/package.json |
| 7.1.0 | 2024-12-20 | upgrade | 2024-12-29 | Task 18 upgrade commit: frontend/package.json |
| 6.29.0 | 2025-01-30 | upgrade | not adopted, superseded | none |
| 7.2.0 | 2025-02-18 | upgrade | 2025-02-23 | Task 18 upgrade commit: frontend/package.json |
| 6.30.0 | 2025-02-27 | upgrade | not adopted, superseded | none |
| 7.3.0 | 2025-03-06 | upgrade | 2025-03-29 | Task 18 upgrade commit: frontend/package.json |
| 7.4.0 | 2025-03-19 | upgrade | 2025-04-12 | Task 18 upgrade commit: frontend/package.json |
| 7.5.0 | 2025-04-04 | upgrade | 2025-04-13 | Task 18 upgrade commit: frontend/package.json |
| 7.6.0 | 2025-05-08 | upgrade | 2025-06-01 | Task 18 upgrade commit: frontend/package.json |
| 7.7.0 | 2025-07-16 | upgrade | 2025-08-02 | Task 18 upgrade commit: frontend/package.json |
| 7.8.0 | 2025-08-07 | upgrade | 2025-08-24 | Task 18 upgrade commit: frontend/package.json |
| 7.9.0 | 2025-09-12 | upgrade | 2025-10-04 | Task 18 upgrade commit: frontend/package.json |
| 7.10.0 | 2025-12-02 | upgrade | 2025-12-14 | Task 18 upgrade commit: frontend/package.json |
| 7.11.0 | 2025-12-17 | upgrade | 2026-01-11 | Task 18 upgrade commit: frontend/package.json |
| 7.12.0 | 2026-01-07 | upgrade | 2026-01-18 | Task 18 upgrade commit: frontend/package.json |
| 7.13.0 | 2026-01-23 | upgrade | 2026-02-14 | Task 18 upgrade commit: frontend/package.json |
| 7.14.0 | 2026-04-02 | upgrade | 2026-04-18 | Task 18 upgrade commit: frontend/package.json |
| 7.15.0 | 2026-05-05 | upgrade | 2026-05-23 | Task 18 upgrade commit: frontend/package.json |
| 7.16.0 | 2026-05-28 | upgrade | 2026-06-06 | Task 18 upgrade commit: frontend/package.json |
| 7.17.0 | 2026-06-04 | upgrade | 2026-06-20 | Task 18 upgrade commit: frontend/package.json |
| 7.18.0 | 2026-06-16 | upgrade | 2026-06-27 | Task 18 upgrade commit: frontend/package.json |


### Spring AI (spring-ai-bom)

Source: Maven Central `Last-Modified` headers of `spring-ai-bom` POMs, checked 2026-12-26. Upgrade files: `pom.xml` (`spring-ai.version`) and `backend/pom.xml` (`spring-ai-starter-model-openai`). Added with the OCR route and match audit work. The openai starter carries the same version as the BOM.

| Version | Release date (UTC) | Role | Planned adoption | Upgrade commit |
|---|---|---|---|---|
| 2.0.0-M5 | 2026-04-27 | baseline for the AI OCR route and AI audit, first 2.0 line release before the April cutoff | 2026-04-30 | Spring AI baseline |
| 2.0.0-M6 | 2026-05-08 | upgrade | 2026-05-08 | Spring AI upgrade commit |
| 2.0.0-M7 | 2026-05-22 | upgrade | 2026-05-22 | Spring AI upgrade commit |
| 2.0.0-M8 | 2026-05-27 | upgrade | 2026-05-29 | Spring AI upgrade commit |
| 2.0.0-RC1 | 2026-06-05 | upgrade | 2026-06-05 | Spring AI upgrade commit |
| 2.0.0-RC2 | 2026-06-09 | upgrade | 2026-06-12 | Spring AI upgrade commit |
| 2.0.0 | 2026-06-12 | upgrade | 2026-06-13 | Spring AI upgrade commit |
| 2.0.1 | 2026-08-20 | upgrade | 2026-08-21 | Spring AI upgrade commit |
| 2.0.2 | 2026-10-22 | upgrade | 2026-10-23 | Spring AI upgrade commit |
| 2.0.3 | 2026-11-19 | upgrade | 2026-11-20 | Spring AI upgrade commit |
| 2.0.4 | 2026-12-17 | upgrade | 2026-12-18 | Spring AI upgrade commit |
| 2.1.0 | 2026-11-19 | not adopted, stays on the 2.0 patch line | none | none |
| 2.1.1 | 2026-12-17 | not adopted, stays on the 2.0 patch line | none | none |

Total scheduled upgrade commits: 177 (coupled pairs counted once).

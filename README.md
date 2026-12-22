# Master data service

[![CI](https://github.com/m-weida/team-11-backend-stammdatenverwaltung/actions/workflows/ci.yml/badge.svg)](https://github.com/m-weida/team-11-backend-stammdatenverwaltung/actions/workflows/ci.yml)

A Spring Boot service that manages the students, employees, lecturers and student groups of a university. It was built as one part of a campus portal in a university course with around 100 students.

**Stack:** Java 21, Spring Boot 3.5, Spring Security with Keycloak (OAuth2/JWT), PostgreSQL, Flyway, MinIO, Docker, Kubernetes

Fork of [Agile-Software-Engineering-25/team-11-backend-stammdatenverwaltung](https://github.com/Agile-Software-Engineering-25/team-11-backend-stammdatenverwaltung).

## How it works

```mermaid
flowchart LR
  client[Other services and frontends] -->|JWT| api[REST API]
  api --> security{Role for this user type?}
  security -->|yes| services[Services]
  security -->|no| denied[403]
  services --> db[(PostgreSQL)]
  services --> minio[(MinIO: profile pictures)]
  services -->|create and look up users| keycloak[Keycloak]
  services -->|user deleted| broker[Message broker]
```

- Keycloak holds the login and name of a user, this service the rest. Both use the same ID.
- `Student` and `Employee` extend `Person`, and `Lecturer` extends `Employee`. Each type has its own table.
- Permissions depend on the type of the user. Changing a lecturer needs `Area-3.Team-11.Write.Lecturer`.

## Run it

You need Java 21. The development profile uses an in-memory database with sample data.

```bash
./mvnw spring-boot:run
```

The API documentation is at http://localhost:8080/swagger-ui.html.

To use PostgreSQL and the production profile, copy `.env.example` to `.env`, adjust the values and run `docker compose up --build`.

The endpoints need a token from a Keycloak server, with the roles in the `groups` claim. Set `KEYCLOAK_ISSUER_URI` and `KEYCLOAK_JWK_SET_URI` to use your own. Creating users also needs the user API of the course, which is not part of this repository.

## API

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/v1/users` | List users, optionally by `userType` |
| `GET` `PUT` `DELETE` | `/api/v1/users/{id}` | Read, change or delete a user |
| `POST` | `/api/v1/users/students`, `/employees`, `/lecturers` | Create a user |
| `GET` | `/api/v1/group`, `/api/v1/group/{name}` | List student groups or read one |
| `GET` `POST` `DELETE` | `/api/v1/profile-picture/{id}` | Read, set or delete a profile picture |

## Test it

```bash
./mvnw test
```

[CI](.github/workflows/ci.yml) also runs the database tests on PostgreSQL.

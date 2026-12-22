# Master data service

[![CI](https://github.com/m-weida/team-11-backend-stammdatenverwaltung/actions/workflows/ci.yml/badge.svg)](https://github.com/m-weida/team-11-backend-stammdatenverwaltung/actions/workflows/ci.yml)

A Spring Boot service that manages the master data of a university: students, employees, lecturers and student groups. It was one of many services in a university course with around 100 students, where each team built a part of a shared campus portal.

**Stack:** Java 21, Spring Boot 3.5, Spring Security with Keycloak (OAuth2/JWT), PostgreSQL, Flyway, MinIO, Docker, Kubernetes

## About this fork

This is my copy of [our team's repository](https://github.com/Agile-Software-Engineering-25/team-11-backend-stammdatenverwaltung). I was the main developer and wrote about three quarters of the code, in particular:

- the data model with joined-table inheritance and most of its Flyway migrations
- authentication with Keycloak tokens and permissions per user type
- profile pictures in MinIO, based on a teammate's first version
- the notification of other services when a user is deleted
- the Kubernetes deployment

My teammates built most of the Keycloak client, the student groups and the creation of users. The commit history shows who did what.

After the course, I went through the code again and fixed what I would do differently today:

- **Error responses:** my fallback exception handler had turned almost every error into a 500, including denied access and invalid input. Now a single handler gives every error the right status and the same structure, without internal details.
- **Permissions:** lecturers were guarded by the role for employees, because `Lecturer` extends `Employee` and was checked second. Profile pictures could be changed with the role for any user type.
- **Personal data:** the initial password of new accounts and rejected input ended up in the log.
- **Tests:** CI never ran them, so nobody noticed that one had started to fail. All tests now run on every change, including the 15 that had been disabled, and the database tests also run on PostgreSQL.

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

- **Users are stored in two places.** Keycloak holds the login and name, this service the rest. Both use the same ID. If Keycloak is not available, reading still works after a short timeout, just without the names.
- **One table per type.** `students` and `employees` extend `persons`, and `lecturers` extends `employees`. Constraints in the database protect the data in addition to the validation in the API.
- **Permissions depend on the user type.** Changing a lecturer or their picture needs `Area-3.Team-11.Write.Lecturer`. The check loads the user first, because the ID alone does not tell the type. Two administrative roles have access to everything.

## Run it

You need Java 21. The development profile uses an in-memory database with sample data and starts without any other service.

```bash
./mvnw spring-boot:run
```

- API documentation: http://localhost:8080/swagger-ui.html
- Health: http://localhost:8080/actuator/health

To run it with PostgreSQL and the production profile, copy `.env.example` to `.env`, adjust the values and start `docker compose up --build`.

The endpoints need a token from a Keycloak server, with the roles in the `groups` claim. Set `KEYCLOAK_ISSUER_URI` and `KEYCLOAK_JWK_SET_URI` to use your own, because the one from the course may no longer be available. Profile pictures also need a MinIO server.

## API

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/v1/users` | List users, optionally by `userType` |
| `GET` `PUT` `DELETE` | `/api/v1/users/{id}` | Read, change or delete a user |
| `POST` | `/api/v1/users/students`, `/employees`, `/lecturers` | Create a user |
| `GET` | `/api/v1/group`, `/api/v1/group/{name}` | List student groups or read one |
| `GET` `POST` `DELETE` | `/api/v1/profile-picture/{id}` | Read, set or delete a profile picture |

Errors have the same structure everywhere. Invalid input names the fields:

```json
{
  "status": 400,
  "error": "Bad Request",
  "message": "Validation failed",
  "errors": { "semester": "Semester must be positive" },
  "endpoint": "/api/v1/users/students",
  "method": "POST",
  "timestamp": 1798000000000
}
```

## Test it

```bash
./mvnw test
```

This also checks the code rules and formats the code. The tests use H2 in PostgreSQL mode. [CI](.github/workflows/ci.yml) runs the database tests on PostgreSQL 15 as well, with the production migrations.

## Known limits

- Creating a user needs the user API of the course, which belongs to another team and is not part of this repository.
- Creating a user in Keycloak and in the database is not one transaction. If the second step fails, the Keycloak account remains.
- Deleting a user removes only the data of this service. Other services have to react to the message, and a failed message is not sent again.
- The Kubernetes files in [`k8s/`](k8s) are written for the cluster of the course.

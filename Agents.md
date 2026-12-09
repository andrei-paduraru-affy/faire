# Affynity AI Agent Instructions

## Tech Stack
- Java 25
- Spring Boot
- PostgreSQL
- Docker Compose

## Architectural Rules
- Controllers only handle HTTP layer
- Business logic belongs in services
- DTOs for API contracts
- Use constructor injection
- Follow existing package structure

## Forbidden Changes
- Do not modify CI/CD files
- Do not modify deployment scripts
- Do not modify Docker infrastructure
- Do not modify nginx configs

## Coding Rules
- Keep changes minimal
- Follow existing naming conventions
- Avoid introducing new frameworks
- Prefer consistency over innovation

## Testing
- Add or update tests when appropriate

## Git Rules
- Never commit directly to main/develop
- Changes are reviewed through merge requests
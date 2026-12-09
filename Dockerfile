FROM docker:29-cli AS docker-cli

FROM node:22-bookworm-slim AS agent-cli

# Only the selected agent's CLI is installed. Switching FAIRE_AI_AGENT requires a rebuild.
ARG FAIRE_AI_AGENT

RUN case "${FAIRE_AI_AGENT}" in \
      codex) npm install -g @openai/codex ;; \
      claude) npm install -g @anthropic-ai/claude-code ;; \
      *) echo "FAIRE_AI_AGENT build argument must be codex or claude" >&2; exit 1 ;; \
    esac

FROM eclipse-temurin:25-jdk AS build

WORKDIR /workspace

COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -q -DskipTests dependency:go-offline

COPY src src
RUN ./mvnw -q -DskipTests package

FROM eclipse-temurin:25-jdk

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        bash \
        bubblewrap \
        ca-certificates \
        curl \
        git \
    && rm -rf /var/lib/apt/lists/*

COPY --from=agent-cli /usr/local/ /usr/local/
COPY --from=docker-cli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=docker-cli /usr/local/libexec/docker/cli-plugins /usr/local/libexec/docker/cli-plugins

WORKDIR /app

COPY --from=build /workspace/target/faire-*.jar /app/faire.jar
COPY docker-compose.yml /app/docker-compose.yml
COPY scripts/run-agent.sh /scripts/run-agent.sh

EXPOSE 8080

CMD ["java", "-jar", "/app/faire.jar"]

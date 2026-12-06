# syntax=docker/dockerfile:1

# Stage 1 : compilation avec Maven et Java 21
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build

# Copier d'abord le fichier Maven pour favoriser le cache
COPY pom.xml .
RUN mvn -B dependency:go-offline

# Copier les sources puis compiler le JAR
COPY src ./src
RUN mvn -B clean package -DskipTests

# Stage 2 : image d'exécution plus légère (Alpine réduit fortement la taille)
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

# Outil de healthcheck HTTP + utilisateur non privilégié
RUN apk add --no-cache curl \
    && addgroup -S -g 10001 appgroup \
    && adduser -S -u 10001 -G appgroup appuser

# Copier uniquement le JAR produit par le stage précédent
COPY --from=build --chown=10001:10001 \
    /build/target/*.jar /app/app.jar

USER 10001:10001
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]

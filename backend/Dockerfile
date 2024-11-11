# Build context is the repository root: docker build -f backend/Dockerfile .
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY plugin-api/pom.xml plugin-api/pom.xml
COPY backend/pom.xml backend/pom.xml
RUN mvn -q -B -pl backend -am dependency:go-offline
COPY plugin-api/src plugin-api/src
COPY backend/src backend/src
RUN mvn -q -B -pl backend -am -DskipTests package

FROM eclipse-temurin:21.0.5_11-jre
WORKDIR /app
COPY --from=build /src/backend/target/backend-*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]

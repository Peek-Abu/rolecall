# Build
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q dependency:go-offline
COPY src ./src
RUN mvn -q -DskipTests package

# Run
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/rolecall-*.jar app.jar
RUN useradd --system --no-create-home --uid 10001 rolecall \
    && chown -R rolecall:rolecall /app
USER rolecall
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]

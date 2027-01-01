FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:17-jre
RUN useradd --system --uid 10001 --home-dir /app relay
WORKDIR /app
COPY --from=build /app/target/event-relay-1.0.0.jar app.jar
USER relay
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

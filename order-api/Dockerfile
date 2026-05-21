# Etapa 1: build
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B dependency:go-offline -q
COPY src ./src
RUN mvn -B package -DskipTests -q

# Etapa 2: runtime
# Sin Java agent. La instrumentación viene del starter spring-boot-starter-opentelemetry.
FROM eclipse-temurin:25-jre
WORKDIR /app

COPY --from=build /app/target/order-api-0.0.1-SNAPSHOT.jar /app/app.jar

ENTRYPOINT ["java", "-jar", "/app/app.jar"]

# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-21-alpine AS build
WORKDIR /workspace
COPY pom.xml .
RUN mvn dependency:go-offline -B
COPY src src
RUN mvn -B clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN apk add --no-cache curl \
    && addgroup -S hotrocode && adduser -S hotrocode -G hotrocode
USER hotrocode
COPY --from=build /workspace/target/login-gateway-*.jar /app/app.jar
EXPOSE 4000
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
COPY itsmygo-common/pom.xml itsmygo-common/
COPY itsmygo-model/pom.xml itsmygo-model/
COPY itsmygo-foundation/pom.xml itsmygo-foundation/
COPY itsmygo-commerce/pom.xml itsmygo-commerce/
COPY itsmygo-marketing/pom.xml itsmygo-marketing/
COPY itsmygo-agent/pom.xml itsmygo-agent/
COPY itsmygo-platform/pom.xml itsmygo-platform/
COPY itsmygo-app/pom.xml itsmygo-app/
COPY itsmygo-common/src itsmygo-common/src
COPY itsmygo-model/src itsmygo-model/src
COPY itsmygo-foundation/src itsmygo-foundation/src
COPY itsmygo-commerce/src itsmygo-commerce/src
COPY itsmygo-marketing/src itsmygo-marketing/src
COPY itsmygo-agent/src itsmygo-agent/src
COPY itsmygo-platform/src itsmygo-platform/src
COPY itsmygo-app/src itsmygo-app/src
# 政策种子：Maven resources 会把它打进 jar 的 policies/ 目录
COPY docs/policies ./docs/policies
RUN mvn -q -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/itsmygo-app/target/*.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]

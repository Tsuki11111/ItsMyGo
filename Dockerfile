FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
COPY itsmygo-common/pom.xml itsmygo-common/
COPY itsmygo-model/pom.xml itsmygo-model/
COPY itsmygo-app/pom.xml itsmygo-app/
COPY itsmygo-common/src itsmygo-common/src
COPY itsmygo-model/src itsmygo-model/src
COPY itsmygo-app/src itsmygo-app/src
# 政策种子：Maven resources 会把它打进 jar 的 policies/ 目录
COPY docs/policies ./docs/policies
RUN mvn -q -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/itsmygo-app/target/*.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]

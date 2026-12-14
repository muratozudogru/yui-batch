FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src src
RUN mvn -Dmaven.test.skip=true package -q
FROM eclipse-temurin:21-jre
COPY --from=build /app/target/customer-import-0.1.0.jar /app.jar
ENTRYPOINT ["java","-jar","/app.jar"]

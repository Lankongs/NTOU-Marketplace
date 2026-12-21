FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY backend/pom.xml backend/
COPY backend/src/main backend/src/main
COPY frontend frontend
RUN mvn -B -f backend/pom.xml -Dmaven.test.skip=true package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/backend/target/*.jar app.jar
USER 10001
ENTRYPOINT ["java","-jar","app.jar","--server.address=0.0.0.0","--server.servlet.session.cookie.secure=true","--app.admin.user-deletion.enabled=false"]

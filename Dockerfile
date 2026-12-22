ARG JAR_SOURCE=build
FROM scratch AS verified
COPY verified-api.jar /workspace/build/libs/app.jar

FROM gradle:8.12.1-jdk21 AS build
WORKDIR /workspace
COPY --chown=gradle:gradle . .
RUN gradle --no-daemon bootJar

FROM ${JAR_SOURCE} AS artifact

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=artifact /workspace/build/libs/app.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","/app/app.jar"]

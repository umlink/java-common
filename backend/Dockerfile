# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /workspace
COPY . .
ARG APP_MODULE=platform-admin
ARG H5_MIDDLEWARE=false
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    case "$APP_MODULE" in platform-admin|platform-h5) ;; *) echo "Unknown application: $APP_MODULE" >&2; exit 1 ;; esac && \
    case "$APP_MODULE:$H5_MIDDLEWARE" in \
        platform-h5:true) output=target-middleware; set -- -Ph5-middleware ;; \
        *:false) output=target; set -- ;; \
        *) echo "Invalid H5_MIDDLEWARE for $APP_MODULE" >&2; exit 1 ;; \
    esac && \
    sh ./mvnw -B -ntp -pl "applications/$APP_MODULE" -am "$@" -DskipTests package && \
    cp "applications/$APP_MODULE/$output"/*.jar /application.jar

FROM eclipse-temurin:21-jre-noble
WORKDIR /app
COPY --from=build /application.jar app.jar
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s \
    CMD curl -fsS --max-time 4 http://127.0.0.1:8080/actuator/health/readiness > /dev/null || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

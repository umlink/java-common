# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /workspace
COPY . .
ARG APP_MODULE=platform-admin
ARG H5_MIDDLEWARE=false
ARG ADMIN_MYSQL_ONLY=false
RUN --mount=type=cache,target=/root/.m2,sharing=locked <<'BUILD'
set -eu
output=target
set --
case "$APP_MODULE:$ADMIN_MYSQL_ONLY:$H5_MIDDLEWARE" in
    platform-admin:false:false|platform-h5:false:false) ;;
    platform-admin:true:false) output=target-mysql; set -- -Dadmin.mysql-only ;;
    platform-h5:false:true) output=target-middleware; set -- -Ph5-middleware ;;
    platform-h5:false:*)
        # Canonical order matches the Maven output suffix, independent of input order.
        profiles=
        for client in mysql redis elasticsearch storage; do
            case ",$H5_MIDDLEWARE," in
                *",$client,"*) profiles="$profiles,h5-$client"; output="$output-$client" ;;
            esac
        done
        echo "$H5_MIDDLEWARE" | grep -Eq '^(mysql|redis|elasticsearch|storage)(,(mysql|redis|elasticsearch|storage))*$' || exit 1
        set -- "-P${profiles#,}"
        ;;
    *) echo "Invalid application or middleware selection" >&2; exit 1 ;;
esac
sh ./mvnw -B -ntp -pl "applications/$APP_MODULE" -am "$@" -DskipTests package
cp "applications/$APP_MODULE/$output"/*.jar /application.jar
BUILD

FROM eclipse-temurin:21-jre-noble
WORKDIR /app
COPY --from=build /application.jar app.jar
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s \
    CMD curl -fsS --max-time 4 http://127.0.0.1:8080/actuator/health/readiness > /dev/null || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

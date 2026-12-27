#!/bin/sh
# Verify the packaged image against a fresh MySQL schema without publishing any ports.
set -eu
image=${1:?Usage: sh module_profiles_smoke.sh APP_IMAGE}
keys=$(mktemp -d)
db=
app=
cleanup() {
    if [ -n "$app" ]; then docker rm -f "$app" >/dev/null; fi
    if [ -n "$db" ]; then docker rm -fv "$db" >/dev/null; fi
    rm -f "$keys/private.pem" "$keys/public.pem"
    rmdir "$keys"
}
trap cleanup EXIT
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$keys/private.pem" 2>/dev/null
openssl pkey -in "$keys/private.pem" -pubout -out "$keys/public.pem"
# The application container runs as UID 10001. Mount the generated files individually.
chmod 444 "$keys/private.pem" "$keys/public.pem"
MYSQL_ROOT_PASSWORD=$(openssl rand -hex 24)
export MYSQL_ROOT_PASSWORD
db=$(docker run -d -e MYSQL_ROOT_PASSWORD mysql:8.4)
sql() {
    docker exec "$db" sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -h127.0.0.1 -uroot -BN "$@"' sh "$@"
}
wait_for() {
    for attempt in $(seq 1 90); do
        if "$@" >/dev/null 2>&1; then return 0; fi
        sleep 1
    done
    echo "Timed out waiting for $1" >&2
    return 1
}
wait_for sql -e 'select 1'
sql -e 'create database agent_first_test; create database user_first_test; create database legacy_test'
export SPRING_DATASOURCE_USERNAME=root SPRING_DATASOURCE_PASSWORD="$MYSQL_ROOT_PASSWORD"

boot() {
    schema=$1
    profiles=$2
    expected=$3
    shift 3
    if [ -n "$app" ]; then docker rm -f "$app" >/dev/null; app=; fi
    app=$(docker run -d --network "container:$db" \
        -v "$keys/private.pem:/keys/private.pem:ro" -v "$keys/public.pem:/keys/public.pem:ro" \
        -e SPRING_DATASOURCE_USERNAME -e SPRING_DATASOURCE_PASSWORD \
        -e "SPRING_DATASOURCE_URL=jdbc:mysql://127.0.0.1:3306/$schema" -e "SPRING_PROFILES_ACTIVE=$profiles" \
        -e SPRING_DATA_REDIS_HOST=127.0.0.1 -e SPRING_DATA_REDIS_PORT=1 \
        -e CHAT_REDIS_NAMESPACE=profile.test -e CHAT_MODEL=fixture -e CHAT_MODEL_URL=http://127.0.0.1:1/model \
        -e CHAT_JWT_ISSUER=https://chat.test -e CHAT_JWT_AUDIENCE=chat -e CHAT_JWT_JWK_SET_URI=https://chat.test/keys \
        -e AGENT_JWT_ISSUER=https://admin.test -e AGENT_JWT_AUDIENCE=admin -e AGENT_JWT_JWK_SET_URI=https://admin.test/keys \
        -e H5_JWT_PRIVATE_KEY=file:/keys/private.pem -e H5_JWT_PUBLIC_KEY=file:/keys/public.pem \
        "$image" "$@")
    wait_for docker exec "$app" curl -fsS http://127.0.0.1:8080/actuator/health/liveness || {
        docker logs --tail 30 "$app" >&2
        return 1
    }
    versions=$(sql "$schema" -e "select group_concat(version order by installed_rank) from flyway_schema_history where success")
    echo "$schema [$profiles] installed versions $versions"
    [ "$versions" = "$expected" ]
}

chat_tail='4,5,6,7,8,9,10,11'
boot agent_first_test agent 1
sql agent_first_test -e "insert into agent values ('fixture','issuer','subject','key','name','name')"
boot agent_first_test agent,chat "1,2,$chat_tail"
docker exec "$app" curl -fsS -o /dev/null http://127.0.0.1:8080/actuator/health/readiness
boot agent_first_test chat,agent "1,2,$chat_tail"
docker exec "$app" curl -fsS -o /dev/null http://127.0.0.1:8080/actuator/health/readiness
[ "$(sql agent_first_test -e "select display_name from agent where id='fixture'")" = name ]

boot user_first_test h5-auth 3
boot user_first_test chat,h5-auth "3,2,$chat_tail"
boot user_first_test agent,chat,h5-auth "3,2,$chat_tail,1"

# Upgrade a database produced by the old deployment which loaded the entire migration tree.
boot legacy_test agent 1,2,3,4,5,6 --spring.flyway.locations=classpath:db/migration --spring.flyway.target=6
sql legacy_test -e "insert into chat_session (id, owner_id, title, created_at, updated_at)
    values ('fixture', 'fixture', 'original', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))"
history='select version, script, checksum from flyway_schema_history order by installed_rank'
sql legacy_test -e "insert into chat_message (id, session_id, message_seq, role, body, created_at, attachment_ids)
    values ('fixture', 'fixture', 1, 'user', '', UTC_TIMESTAMP(3), '00000000-0000-4000-8000-000000000001')"
before=$(sql legacy_test -e "$history limit 6")
boot legacy_test chat "1,2,3,$chat_tail"
[ "$(sql legacy_test -e "$history limit 6")" = "$before" ]
[ "$(sql legacy_test -e "select attachment_ids from chat_message where id='fixture'")" = 00000000-0000-4000-8000-000000000001 ]
[ "$(sql legacy_test -e "select title from chat_session where id='fixture' and deleted_at is null")" = original ]

#!/usr/bin/env bash
# Deploys target/assetops.war to the official Apache Tomcat 10.1 image as an *external* servlet
# container (not the embedded one), with the JNDI datasource from deploy/tomcat/assetops.xml.example,
# against MySQL 8.4, then runs scripts/smoke-test.sh against http://localhost:18081/assetops.
# Used by CI and runnable locally (needs Docker and a built WAR: ./mvnw package -DskipTests).
set -euo pipefail

cd "$(dirname "$0")/.."
TOMCAT_IMAGE="${TOMCAT_IMAGE:-tomcat:10.1-jdk21-temurin-noble}"
PORT="${PORT:-18081}"
NET=assetops-tomcat-check
WORK="$(pwd)/target/tomcat-check"
DB_PASSWORD="db-$(date +%s)-$RANDOM"
export DEMO_USER_PASSWORD="demo-$(date +%s)-$RANDOM"

cleanup() {
    if [ "${KEEP:-false}" != "true" ]; then
        docker rm -f assetops-check-tomcat assetops-check-db >/dev/null 2>&1 || true
        docker network rm "$NET" >/dev/null 2>&1 || true
    fi
}
trap cleanup EXIT
cleanup

[ -f target/assetops.war ] || { echo "target/assetops.war missing: run ./mvnw package -DskipTests"; exit 1; }
rm -rf "$WORK" && mkdir -p "$WORK/lib"

# The container owns the connection pool, so the driver goes into Tomcat's lib directory.
./mvnw -B -q dependency:copy-dependencies -DincludeArtifactIds=mysql-connector-j -DoutputDirectory="$WORK/lib"
sed -e "s/CHANGE-ME-HOST/assetops-check-db/" -e "s/CHANGE-ME-DB-PASSWORD/$DB_PASSWORD/" \
    -e "s/CHANGE-ME-DEMO-PASSWORD/$DEMO_USER_PASSWORD/" deploy/tomcat/assetops.xml.example > "$WORK/assetops.xml"

docker network create "$NET" >/dev/null
docker run -d --name assetops-check-db --network "$NET" \
    -e MYSQL_ROOT_PASSWORD="root-$DB_PASSWORD" -e MYSQL_DATABASE=assetops \
    -e MYSQL_USER=assetops -e MYSQL_PASSWORD="$DB_PASSWORD" mysql:8.4 >/dev/null
echo "Waiting for MySQL..."
for _ in $(seq 1 60); do
    docker exec assetops-check-db mysql -uassetops -p"$DB_PASSWORD" -e 'SELECT 1' assetops >/dev/null 2>&1 && break
    sleep 2
done

# MSYS_NO_PATHCONV stops Git Bash on Windows from rewriting the container paths.
MSYS_NO_PATHCONV=1 docker run -d --name assetops-check-tomcat --network "$NET" -p "127.0.0.1:$PORT:8080" \
    -v "$(pwd)/target/assetops.war:/usr/local/tomcat/webapps/assetops.war:ro" \
    -v "$WORK/assetops.xml:/usr/local/tomcat/conf/Catalina/localhost/assetops.xml:ro" \
    -v "$WORK/lib/$(ls "$WORK/lib")":/usr/local/tomcat/lib/mysql-connector-j.jar:ro \
    "$TOMCAT_IMAGE" >/dev/null
echo "Waiting for the application in $TOMCAT_IMAGE..."
for _ in $(seq 1 90); do
    curl -sf "http://localhost:$PORT/assetops/actuator/health" >/dev/null 2>&1 && break
    sleep 2
done
docker logs assetops-check-tomcat 2>&1 | grep -E "Server version name|JVM Version|Successfully applied|Started AssetOpsApplication|SEVERE" || true

status=0
scripts/smoke-test.sh "http://localhost:$PORT/assetops" || status=$?
if [ "$status" -ne 0 ]; then
    echo "---- Tomcat log (tail) ----"
    docker logs assetops-check-tomcat 2>&1 | tail -80
fi
exit "$status"

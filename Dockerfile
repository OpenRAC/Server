# The hub, API and game server in one image: built with the JDK, run on the JRE alone.
#   docker build -t openrac-server .
# Keep each service's data volume for its TLS and signing keys.
#   docker run --rm -v openrac-modsets:/app/data -p 7770:7770/tcp -p 7770:7770/udp -p 7771:7771/tcp openrac-server
#   docker run --rm -v openrac-hub:/app/data -p 7177:7177/tcp openrac-server hub.jar
# Settings: .env.defaults is built in; mount a .env at /app/.env, pass -e KEY=value or --key value.

FROM eclipse-temurin:25-jdk AS build
WORKDIR /src

# The wrapper and build scripts first, so a source change keeps Gradle's download cached.
COPY gradlew settings.gradle.kts ./
COPY gradle gradle
COPY build-logic build-logic
COPY services/common/build.gradle.kts services/common/
COPY services/hub/build.gradle.kts services/hub/
COPY services/server/build.gradle.kts services/server/
COPY services/api/build.gradle.kts services/api/
RUN ./gradlew --no-daemon --quiet help

COPY .env.defaults .
COPY services services
RUN ./gradlew --no-daemon --quiet :hub:buildHubJar :server:buildServerJar :api:buildApiJar

FROM eclipse-temurin:25-jre
WORKDIR /app

# The services listen on unprivileged ports and write only the data folder.
RUN useradd --system --no-create-home openrac && mkdir -p data/tls/hub/public && chown -R openrac data

COPY --from=build /src/services/hub/build/libs/openrac-hub-1.0.0.jar hub.jar
COPY --from=build /src/services/server/build/libs/openrac-server-1.0.0.jar server.jar
COPY --from=build /src/services/api/build/libs/openrac-api-1.0.0.jar api.jar
COPY .env.defaults .
COPY scripts/admin.sh scripts/run_tool.sh scripts/

USER openrac
EXPOSE 7177/tcp 7180/tcp 7770/tcp 7770/udp 7771/tcp

# ZGC keeps pauses under a millisecond. Compact headers shrink every object.
ENTRYPOINT ["java", "-XX:+UseZGC", "-XX:+UseCompactObjectHeaders", "-jar"]
CMD ["server.jar"]

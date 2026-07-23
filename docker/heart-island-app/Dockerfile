ARG JAVA_BUILD_IMAGE=m.daocloud.io/docker.io/library/eclipse-temurin:21-jdk-jammy
ARG JAVA_RUNTIME_IMAGE=m.daocloud.io/docker.io/library/eclipse-temurin:21-jre-jammy

FROM ${JAVA_BUILD_IMAGE} AS build

WORKDIR /workspace
COPY .mvn .mvn
COPY mvnw mvnw.cmd pom.xml ./
COPY backend backend

# Keep the Maven repository in a BuildKit cache so repeat builds do not redownload
# the dependency graph while preserving a clean, network-reproducible image build.
RUN --mount=type=cache,target=/root/.m2 \
    chmod +x mvnw \
    && ./mvnw -pl backend/heart-island-app -am -DskipTests package

FROM ${JAVA_RUNTIME_IMAGE}

RUN groupadd --system heartisland \
    && useradd --system --gid heartisland --home-dir /app --create-home heartisland

WORKDIR /app
COPY --from=build /workspace/backend/heart-island-app/target/heart-island-app-0.1.0-SNAPSHOT.jar app.jar
COPY docker/heart-island-app/entrypoint.sh /usr/local/bin/heart-island-entrypoint

RUN chmod 0555 /usr/local/bin/heart-island-entrypoint

EXPOSE 8080

ENTRYPOINT ["/usr/local/bin/heart-island-entrypoint"]

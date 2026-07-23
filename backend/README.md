# Heart Island Backend

The backend is a Java 21 modular monolith. Run all commands from the repository root.

```powershell
$env:JAVA_HOME='C:\Users\MSIK\.jdks\ms-21.0.7'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd clean verify
.\mvnw.cmd -pl backend/heart-island-app spring-boot:run
```

On Windows with Docker Desktop 4.55 or newer, use the active Linux engine pipe when running Testcontainers:

```powershell
$env:DOCKER_HOST='npipe:////./pipe/dockerDesktopLinuxEngine'
$env:DOCKER_API_VERSION='1.44'
.\mvnw.cmd clean verify
```

The readiness endpoint is `http://localhost:8080/api/actuator/health/readiness` and the aggregate health endpoint is `http://localhost:8080/api/actuator/health`.

Copy values from `.env.example` into the process environment. Do not commit `.env` or real secrets.

For local Docker-backed infrastructure after I-01B:

```powershell
docker compose up -d mysql redis nginx
docker compose --profile migrate up --abort-on-container-exit db-migrate

$env:SPRING_DATASOURCE_URL='jdbc:mysql://localhost:3306/heart_island?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8&connectionTimeZone=UTC'
$env:SPRING_DATASOURCE_USERNAME='heart_island_app'
$env:SPRING_DATASOURCE_PASSWORD='heart_island_app_dev_pw'
$env:SPRING_FLYWAY_ENABLED='false'
.\mvnw.cmd -pl backend/heart-island-app spring-boot:run
```

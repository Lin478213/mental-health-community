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

For the complete local Docker deployment, copy `.env.example` to `.env` and run:

```powershell
docker compose up --build -d
Invoke-WebRequest http://localhost:8080/api/actuator/health
```

`db-migrate` runs the complete Flyway set before `heart-island-app` starts. The Nginx gateway is the only exposed application entry point; MySQL and Redis ports are present for local diagnostics only.

# Heart Island Backend

The backend is a Java 21 modular monolith. Run all commands from the repository root.

```powershell
$env:JAVA_HOME='C:\Users\MSIK\.jdks\ms-21.0.7'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd clean verify
.\mvnw.cmd -pl backend/heart-island-app spring-boot:run
```

The readiness endpoint is `http://localhost:8080/api/actuator/health/readiness` and the aggregate health endpoint is `http://localhost:8080/api/actuator/health`.

Copy values from `.env.example` into the process environment. Do not commit `.env` or real secrets.

# Local development

Run all repository commands from the repository root. Read the README first.

## Toolchain

`./mvnw --version` must report Java 21. On macOS, use
`export JAVA_HOME="$(/usr/libexec/java_home -v 21)"`. Maven Enforcer intentionally
rejects Java 17, 25, and other major versions. Dependency downloads require internet
on the first run; subsequent builds can reuse the Maven cache.

## Docker / Colima

Testcontainers needs a running, reachable Docker daemon. `docker version` must
show both client and server. On macOS with an existing Colima installation:

```bash
colima start
export DOCKER_HOST="$(docker context inspect colima --format '{{.Endpoints.docker.Host}}')"
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
./mvnw verify
```

These environment variables apply to that shell only. Ryuk cleanup remains
enabled. Tests fail when Docker is unavailable; there is no in-memory database
fallback or silent test skip.

If Docker reports a missing `docker-credential-desktop` after moving to Colima,
repair your Docker credential-helper configuration. For public images only, an
isolated configuration avoids changing your existing settings:

```bash
mkdir -p .build/docker
printf '{}\n' > .build/docker/config.json
export DOCKER_CONFIG="$PWD/.build/docker"
export DOCKER_HOST="unix://$HOME/.colima/default/docker.sock"
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
```

This isolated config has no private-registry credentials. Do not copy or print
credentials into logs. If your Colima profile is not `default`, use its actual
socket path. Do not set a fake Docker API version unless a diagnosed client
compatibility issue requires it.

If Homebrew provides `docker-compose` but `docker compose` is unavailable, use
the standalone `docker-compose` command with the same arguments, or expose the
installed plugin in the isolated configuration:

```bash
mkdir -p "$DOCKER_CONFIG/cli-plugins"
ln -s "$(command -v docker-compose)" "$DOCKER_CONFIG/cli-plugins/docker-compose"
```

This leaves existing Docker Desktop configuration untouched.

## Database lifecycle

Compose mounts `postgres/init-databases.sh` into the PostgreSQL initialization
directory. PostgreSQL executes it only on an empty data volume. The script creates
two databases, two migration owners, and two runtime roles. It revokes public
database access and public schema access before either application starts.

Flyway runs migrations through the migration owner. V1 creates the owned schema;
Account V2 creates identity and pending account metadata tables. Ledger V2 creates
financial posting tables and a simulated clearing account, but no customer accounts
or money. Future migrations must explicitly grant
required table privileges. Never grant
runtime access to Flyway history or schema ownership.

The local profile supplies host, database, and role defaults. Passwords always
come from the environment. When using a different PostgreSQL port, update
`POSTGRES_PORT` in `.env` before starting Compose and both applications.

Changing `.env` passwords does not update roles in an existing data volume.
Rotate passwords through an explicit administrative operation and update the
application configuration together. Do not delete volumes as a routine fix.
`docker compose ... down` retains data; adding `--volumes` destroys it and requires
an intentional user decision. Do not edit an already applied Flyway migration;
add a new migration instead.

## Health and logs

`/actuator/health/liveness` reports application liveness without database coupling.
`/actuator/health/readiness` includes database availability. Health details are
hidden. Account registration, login, and refresh are public POST routes. Account
metadata routes require a bearer token; other routes, including sensitive Actuator
paths, remain closed. Rerun `scripts/setup-local-env.sh` after an older Phase 1
setup to add the local RSA keypair without changing database passwords.

Logs are JSON ECS on stdout. Ctrl-C triggers graceful HTTP shutdown. The pool has
a bounded connection acquisition timeout; later service calls will receive their
own request timeouts and retry policies when implemented.

## Tests and evidence

`./mvnw test` runs security slice tests without Docker. `./mvnw verify` additionally
starts isolated Testcontainers databases, runs the real initialization script and
Flyway migrations, boots HTTP servers on random ports, and verifies database
permissions and health. Tests use random disposable passwords. Compose data is
not touched by the integration suite.

Reports are in each module's `target/surefire-reports` and
`target/failsafe-reports`. Inspect failures rather than using skip flags to report
a successful phase. `verify` also creates independently executable Boot jars.

If a startup fails, check required environment variables, database reachability,
credential rotation, and Flyway output. Never solve migration errors by enabling
Hibernate schema updates or `flyway.clean` in the application.

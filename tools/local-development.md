# Local development with Docker Compose

Spec 001 ("Local development") and ADR 0030 decision 6: SPieGeL runs locally with one
command, against a Jena Fuseki triple store filled with an invented test dataset.

- `compose.yaml` at the repository root — picked up automatically by Spring Boot's
  `spring-boot-docker-compose` (default `spring.docker.compose.file`). It starts:
  - `fuseki` — public Jena Fuseki image on port 3030, admin password is the local
    placeholder `local-dev-only` (override with the `FUSEKI_ADMIN_PASSWORD` env var);
  - `load-dataset` — one-shot job that creates the `test` dataset and loads
    `spiegel-bootstrap/src/main/resources/dataset/test-data.ttl` into the named graph
    `<https://data.omgeving.vlaanderen.be/graph/test>` via Fuseki's GSP endpoint.
- All data in the dataset is invented; there are no real credentials, internal host
  names or personal data in the Compose file.

## Run

From the repository root:

```bash
mvn -pl spiegel-bootstrap spring-boot:run -Dspring-boot.run.profiles=dev
```

The `dev` profile (`application-dev.yml`) points the SPARQL data source at
`http://localhost:3030/test/sparql`. The default profile in `application.yml` keeps the
production-looking URL. Automated tests skip Compose
(`spring.docker.compose.skip.in-tests=true`), so `mvn verify` works without Docker.

Then try, for example:

```bash
curl -H 'Accept: text/turtle' http://localhost:8080/doc/organisatie/42
```

## Manual use (without Spring Boot)

```bash
docker compose up fuseki load-dataset
# SPARQL endpoint: http://localhost:3030/test/sparql
# GSP endpoint:     http://localhost:3030/test
```
